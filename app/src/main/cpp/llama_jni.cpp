// JNI bridge between Kotlin (com.localmind.llm.LlamaNative) and llama.cpp.
//
// Design notes
//  * One Session = one loaded model + one inference context (single sequence).
//  * All calls arrive from ONE Kotlin thread (LlamaEngine's dispatcher), so the
//    session needs no locking. Only g_stop is touched from other threads.
//  * KV-cache reuse: we remember the tokens currently in the KV cache. On each
//    turn the full chat is re-templated and tokenised, the longest common prefix
//    with the cache is kept and only the new suffix is evaluated. Continuing a
//    conversation therefore costs only the new message, not the whole history.
//  * Text goes back to Kotlin as raw UTF-8 byte[] (never NewStringUTF, which
//    expects "modified UTF-8" and breaks on emoji), and only once a UTF-8
//    sequence is complete, so multi-byte characters split across tokens are safe.

#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "LocalMindNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr jint ERR_NO_SESSION = -1;
constexpr jint ERR_TEMPLATE = -2;
constexpr jint ERR_TOKENIZE = -3;
constexpr jint ERR_PROMPT_TOO_LONG = -4;
constexpr jint ERR_DECODE = -5;

struct Session {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    std::vector<llama_token> cached;   // tokens currently stored in KV cache (seq 0)
    std::string tmpl;                  // chat template embedded in the GGUF ("" = default)
    int n_ctx = 0;
    int n_batch = 512;
};

std::atomic<bool> g_stop{false};

void log_callback(ggml_log_level level, const char *text, void *) {
    int prio = ANDROID_LOG_DEBUG;
    if (level == GGML_LOG_LEVEL_ERROR) prio = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) prio = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_INFO) prio = ANDROID_LOG_INFO;
    __android_log_write(prio, "llama.cpp", text);
}

// Lets llama_decode() bail out mid-batch when the user presses Stop.
bool abort_callback(void *) { return g_stop.load(); }

Session *as_session(jlong handle) { return reinterpret_cast<Session *>(handle); }

std::string jbytes_to_string(JNIEnv *env, jbyteArray arr) {
    const jsize len = env->GetArrayLength(arr);
    std::string out(static_cast<size_t>(len), '\0');
    if (len > 0) env->GetByteArrayRegion(arr, 0, len, reinterpret_cast<jbyte *>(out.data()));
    return out;
}

std::string jstring_to_string(JNIEnv *env, jstring s) {
    const char *chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text) {
    const int n = -llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), nullptr, 0,
                                  /*add_special*/ true, /*parse_special*/ true);
    if (n <= 0) return {};
    std::vector<llama_token> tokens(n);
    if (llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), tokens.data(), n, true, true) < 0) {
        return {};
    }
    return tokens;
}

// Formats messages [first, end) plus a leading system message (if any) with the
// model's own chat template. Falls back to ChatML when the template is unknown.
bool format_chat(Session *s, const std::vector<std::string> &roles,
                 const std::vector<std::string> &contents, size_t first, std::string &out) {
    std::vector<llama_chat_message> msgs;
    size_t total = 0;
    const bool has_system = !roles.empty() && roles[0] == "system";
    if (has_system) {
        msgs.push_back({roles[0].c_str(), contents[0].c_str()});
        total += contents[0].size();
    }
    for (size_t i = first; i < roles.size(); ++i) {
        msgs.push_back({roles[i].c_str(), contents[i].c_str()});
        total += contents[i].size();
    }

    const char *tmpl = s->tmpl.empty() ? nullptr : s->tmpl.c_str();
    std::vector<char> buf(total * 2 + 4096);
    int32_t n = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true,
                                          buf.data(), (int32_t) buf.size());
    if (n < 0) {
        LOGI("Chat template not recognised, falling back to ChatML");
        s->tmpl = "chatml";
        tmpl = s->tmpl.c_str();
        n = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true,
                                      buf.data(), (int32_t) buf.size());
        if (n < 0) return false;
    }
    if (n > (int32_t) buf.size()) {
        buf.resize((size_t) n + 1);
        n = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true,
                                      buf.data(), (int32_t) buf.size());
        if (n < 0) return false;
    }
    out.assign(buf.data(), (size_t) n);
    return true;
}

// Drops any KV entries past what `cached` says is valid (used after a failed/aborted decode).
void rollback_to_cache(Session *s) {
    llama_memory_t mem = llama_get_memory(s->ctx);
    if (!llama_memory_seq_rm(mem, 0, (llama_pos) s->cached.size(), -1)) {
        llama_memory_clear(mem, true);
        s->cached.clear();
    }
}

int decode_tokens(Session *s, const llama_token *tokens, size_t count) {
    for (size_t i = 0; i < count; i += (size_t) s->n_batch) {
        const int n = (int) std::min<size_t>((size_t) s->n_batch, count - i);
        llama_batch batch = llama_batch_get_one(const_cast<llama_token *>(tokens + i), n);
        const int ret = llama_decode(s->ctx, batch);
        if (ret != 0) {
            rollback_to_cache(s);
            return ret;
        }
        s->cached.insert(s->cached.end(), tokens + i, tokens + i + n);
    }
    return 0;
}

// Length of the longest prefix of `s` that ends on a complete UTF-8 character.
size_t utf8_complete_prefix(const std::string &s) {
    const size_t len = s.size();
    for (size_t back = 1; back <= 4 && back <= len; ++back) {
        const auto c = (unsigned char) s[len - back];
        if ((c & 0xC0) == 0x80) continue;          // continuation byte, keep looking
        size_t need = 1;
        if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        return back >= need ? len : len - back;
    }
    return len;
}

// Returns false when Kotlin asked to stop (or threw).
bool emit(JNIEnv *env, jobject callback, jmethodID on_token, const std::string &bytes) {
    if (bytes.empty()) return true;
    jbyteArray arr = env->NewByteArray((jsize) bytes.size());
    if (!arr) return false;
    env->SetByteArrayRegion(arr, 0, (jsize) bytes.size(), reinterpret_cast<const jbyte *>(bytes.data()));
    const jboolean keep_going = env->CallBooleanMethod(callback, on_token, arr);
    env->DeleteLocalRef(arr);
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        return false;
    }
    return keep_going == JNI_TRUE;
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_localmind_llm_LlamaNative_nativeInit(JNIEnv *, jobject) {
    llama_log_set(log_callback, nullptr);
    llama_backend_init();
    LOGI("llama.cpp backend ready: %s", llama_print_system_info());
}

JNIEXPORT jlong JNICALL
Java_com_localmind_llm_LlamaNative_nativeLoad(JNIEnv *env, jobject, jstring jpath,
                                              jint n_ctx, jint n_threads) {
    const std::string path = jstring_to_string(env, jpath);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;   // CPU inference (see README: GPU backends on Android)
    mparams.use_mmap = true;    // weights are paged in from flash, not copied to the heap
    mparams.use_mlock = false;

    llama_model *model = llama_model_load_from_file(path.c_str(), mparams);
    if (!model) {
        LOGE("Failed to load model: %s", path.c_str());
        return 0;
    }

    int ctx_size = std::max(512, (int) n_ctx);
    const int train_ctx = llama_model_n_ctx_train(model);
    if (train_ctx > 0 && ctx_size > train_ctx) ctx_size = train_ctx;
    const int threads = std::max(1, (int) n_threads);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) ctx_size;
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    cparams.no_perf = true;
    cparams.abort_callback = abort_callback;
    cparams.abort_callback_data = nullptr;

    llama_context *ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        LOGE("Failed to create context (n_ctx=%d). Probably out of memory.", ctx_size);
        llama_model_free(model);
        return 0;
    }

    auto *s = new Session();
    s->model = model;
    s->ctx = ctx;
    s->vocab = llama_model_get_vocab(model);
    s->n_ctx = (int) llama_n_ctx(ctx);
    s->n_batch = std::min<int>(512, s->n_ctx);
    const char *tmpl = llama_model_chat_template(model, nullptr);
    s->tmpl = tmpl ? tmpl : "";

    LOGI("Model loaded: ctx=%d threads=%d template=%s", s->n_ctx, threads,
         s->tmpl.empty() ? "(none, using ChatML)" : "(embedded)");
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT void JNICALL
Java_com_localmind_llm_LlamaNative_nativeFree(JNIEnv *, jobject, jlong handle) {
    Session *s = as_session(handle);
    if (!s) return;
    if (s->ctx) llama_free(s->ctx);
    if (s->model) llama_model_free(s->model);
    delete s;
    LOGI("Model unloaded");
}

JNIEXPORT jstring JNICALL
Java_com_localmind_llm_LlamaNative_nativeModelDescription(JNIEnv *env, jobject, jlong handle) {
    Session *s = as_session(handle);
    if (!s) return env->NewStringUTF("");
    char buf[256] = {0};
    llama_model_desc(s->model, buf, sizeof(buf));
    return env->NewStringUTF(buf);
}

JNIEXPORT jint JNICALL
Java_com_localmind_llm_LlamaNative_nativeContextSize(JNIEnv *, jobject, jlong handle) {
    Session *s = as_session(handle);
    return s ? s->n_ctx : 0;
}

JNIEXPORT jstring JNICALL
Java_com_localmind_llm_LlamaNative_nativeSystemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

JNIEXPORT void JNICALL
Java_com_localmind_llm_LlamaNative_nativeStop(JNIEnv *, jobject) {
    g_stop.store(true);
}

JNIEXPORT void JNICALL
Java_com_localmind_llm_LlamaNative_nativeClearCache(JNIEnv *, jobject, jlong handle) {
    Session *s = as_session(handle);
    if (!s) return;
    llama_memory_clear(llama_get_memory(s->ctx), true);
    s->cached.clear();
}

// Returns the number of generated tokens (>= 0) or a negative ERR_* code.
JNIEXPORT jint JNICALL
Java_com_localmind_llm_LlamaNative_nativeGenerate(JNIEnv *env, jobject, jlong handle,
                                                  jobjectArray jroles, jobjectArray jcontents,
                                                  jint max_tokens, jfloat temperature,
                                                  jfloat top_p, jfloat min_p,
                                                  jfloat repeat_penalty, jobject callback) {
    Session *s = as_session(handle);
    if (!s) return ERR_NO_SESSION;
    g_stop.store(false);

    jclass cb_class = env->FindClass("com/localmind/llm/LlamaNative$TokenCallback");
    jmethodID on_token = env->GetMethodID(cb_class, "onToken", "([B)Z");
    if (!on_token) return ERR_NO_SESSION;

    // ---- 1. Collect the conversation -------------------------------------------
    const jsize count = env->GetArrayLength(jroles);
    std::vector<std::string> roles, contents;
    roles.reserve(count);
    contents.reserve(count);
    for (jsize i = 0; i < count; ++i) {
        auto jr = (jstring) env->GetObjectArrayElement(jroles, i);
        auto jc = (jbyteArray) env->GetObjectArrayElement(jcontents, i);
        roles.push_back(jstring_to_string(env, jr));
        contents.push_back(jbytes_to_string(env, jc));
        env->DeleteLocalRef(jr);
        env->DeleteLocalRef(jc);
    }
    if (roles.empty()) return ERR_TEMPLATE;

    // ---- 2. Template + tokenize, dropping the oldest turns if over budget -------
    const bool has_system = roles[0] == "system";
    size_t first = has_system ? 1 : 0;
    const int reserve = std::max(64, std::min((int) max_tokens, s->n_ctx / 4));
    std::vector<llama_token> tokens;
    while (true) {
        std::string prompt;
        if (!format_chat(s, roles, contents, first, prompt)) return ERR_TEMPLATE;
        tokens = tokenize(s->vocab, prompt);
        if (tokens.empty()) return ERR_TOKENIZE;
        if ((int) tokens.size() + reserve <= s->n_ctx) break;
        if (first + 1 >= roles.size()) return ERR_PROMPT_TOO_LONG;   // last message alone is too big
        ++first;
        while (first + 1 < roles.size() && roles[first] == "assistant") ++first;  // start on a user turn
    }

    // ---- 3. Reuse the KV cache for the shared prefix ----------------------------
    size_t common = 0;
    while (common < s->cached.size() && common < tokens.size() && s->cached[common] == tokens[common]) {
        ++common;
    }
    if (common == tokens.size()) --common;   // always re-evaluate >= 1 token to get fresh logits
    if (common < s->cached.size()) {
        llama_memory_t mem = llama_get_memory(s->ctx);
        if (!llama_memory_seq_rm(mem, 0, (llama_pos) common, -1)) {
            llama_memory_clear(mem, true);   // e.g. recurrent models can't trim partially
            common = 0;
        }
        s->cached.resize(common);
    }

    // ---- 4. Evaluate the new part of the prompt --------------------------------
    if (decode_tokens(s, tokens.data() + common, tokens.size() - common) != 0) {
        return g_stop.load() ? 0 : ERR_DECODE;
    }
    if (g_stop.load()) return 0;

    // ---- 5. Sampling chain -------------------------------------------------------
    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, repeat_penalty, 0.0f, 0.0f));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(min_p, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    // ---- 6. Token loop -----------------------------------------------------------
    const int budget = std::min((int) max_tokens, s->n_ctx - (int) s->cached.size() - 1);
    int generated = 0;
    std::string pending;
    char piece[256];

    while (generated < budget && !g_stop.load()) {
        llama_token id = llama_sampler_sample(smpl, s->ctx, -1);   // also "accepts" the token
        if (llama_vocab_is_eog(s->vocab, id)) break;

        const int n = llama_token_to_piece(s->vocab, id, piece, sizeof(piece), 0, /*special*/ false);
        if (n > 0) pending.append(piece, (size_t) n);

        const size_t ready = utf8_complete_prefix(pending);
        if (ready > 0) {
            if (!emit(env, callback, on_token, pending.substr(0, ready))) g_stop.store(true);
            pending.erase(0, ready);
        }

        if (decode_tokens(s, &id, 1) != 0) break;
        ++generated;
    }
    if (!pending.empty()) emit(env, callback, on_token, pending);

    llama_sampler_free(smpl);
    return generated;
}

}  // extern "C"
