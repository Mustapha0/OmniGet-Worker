# LocalMind: an offline ChatGPT-style app for Android

LocalMind chats with GGUF language models running entirely on the phone through
llama.cpp. After a model is on the device, no network connection is used.

## Build

Requirements: Android Studio Ladybug (2024.2) or newer, JDK 17, Android SDK 35,
NDK 27.2.12479018 and CMake 3.22.1 (install the last two from SDK Manager > SDK Tools),
plus `git` on your PATH and internet access for the first build.

1. Open the `LocalMind` folder in Android Studio and let Gradle sync.
   If it asks about the Gradle wrapper, accept. From a terminal you can instead run
   `gradle wrapper --gradle-version 8.11.1` once, then use `./gradlew`.
2. The first build downloads llama.cpp (tag set in `app/src/main/cpp/CMakeLists.txt`)
   and compiles it. This takes several minutes.
3. Build an APK: `./gradlew assembleRelease`
   Output: `app/build/outputs/apk/release/app-release.apk` (signed with the debug key,
   so it installs directly: `adb install app/build/outputs/apk/release/app-release.apk`).

Offline build: `git clone https://github.com/ggml-org/llama.cpp app/src/main/cpp/llama.cpp`
and CMake uses that copy instead of downloading.

If you change the llama.cpp tag and the build fails in `llama_jni.cpp`, a C API
function was renamed upstream; compare against `include/llama.h` of that tag.

## Architecture

```
Compose UI (ChatScreen, ModelSheet)
        │  StateFlow<ChatUiState>
ChatViewModel ──── ChatStore (JSON per conversation, app-private)
        │      ├── ModelRepository (SAF import, HTTPS download, GGUF validation)
        │      ├── SettingsStore (SharedPreferences)
        │      └── DeviceProfiler (RAM, big-core detection, fit estimates)
LlamaEngine  (single-thread dispatcher, Flow<String> token stream)
        │  JNI
liblocalmind.so (llama_jni.cpp) ── llama.cpp / ggml (static, CPU, NEON + dotprod)
```

Key decisions: every native call runs on one dedicated thread, so no locking is needed;
tokens stream back as UTF-8 byte arrays and only on complete characters; the KV cache is
reused across turns by prefix matching, so each reply costs only the new message; Stop sets
an atomic flag that also aborts prompt processing mid-batch.

## Model loading

1. Import: SAF returns a `content://` URI. The first 4 bytes are checked for the `GGUF`
   magic, then the file is copied into `files/models/` (llama.cpp needs a real path to mmap).
2. Load: `llama_model_load_from_file` with `use_mmap=true`, so weights are paged in from
   flash on demand and are not counted against the Java heap. Then a context is created
   with the chosen context size (clamped to the model's training context) and thread count.
3. Chat: the conversation is formatted with the chat template embedded in the GGUF
   (`llama_chat_apply_template`), falling back to ChatML, tokenised, and the oldest turns are
   dropped if it would overflow the context.

## Hardware guidance

| Phone RAM | Practical model size (Q4_K_M) | Examples |
|---|---|---|
| 4 GB | 0.5–1.5B params (≤1 GB file) | Qwen2.5 0.5B/1.5B, Gemma 3 1B |
| 6 GB | up to 3B (≤2 GB) | Llama 3.2 3B, Qwen2.5 3B, Phi-3.5 mini |
| 8 GB | up to 4B, small 7B (≤4 GB) | Gemma 3 4B, Qwen2.5 7B Q3/Q4 |
| 12 GB+ | 7–8B (≤5 GB) | Llama 3.1 8B, Qwen2.5 7B |

Rough speeds on a 2023 flagship (Snapdragon 8 Gen 2): ~20–30 tokens/s for 1.5B,
~10–15 for 3B, ~5–8 for 7–8B. Mid-range phones are 2–4x slower.

## Limitations

- CPU only. Vulkan/OpenCL GPU backends in llama.cpp exist but are inconsistent across
  Adreno/Mali drivers and often slower than CPU on phones; not enabled here.
- arm64 is built with ARMv8.2 dotprod/fp16 instructions. Phones with only Cortex-A53/A73
  cores (pre-2018) need `GGML_CPU_ARM_ARCH` changed to `armv8-a` in CMakeLists.txt.
- Generation stops if Android kills the app in the background; keep it in the foreground
  for long answers.
- New model architectures need a newer llama.cpp tag.
- Ollama model folders can't be opened directly; see below.

## Ollama and other formats

Ollama stores each model as a manifest plus content-addressed blobs
(`~/.ollama/models/blobs/sha256-…`). The largest blob is usually a plain GGUF file:
copy it to the phone and import it (LocalMind validates the GGUF header and adds the
`.gguf` extension). The Ollama `Modelfile` template and parameters are not carried over;
LocalMind uses the template embedded in the GGUF itself. Downloading the same model as a
`.gguf` from Hugging Face is usually simpler.

Hugging Face safetensors models must be converted on a computer:

```
git clone https://github.com/ggml-org/llama.cpp && cd llama.cpp
pip install -r requirements.txt
python convert_hf_to_gguf.py /path/to/hf-model --outfile model-f16.gguf --outtype f16
cmake -B build && cmake --build build --target llama-quantize -j
./build/bin/llama-quantize model-f16.gguf model-Q4_K_M.gguf Q4_K_M
```

## Privacy

The only network code is `ModelRepository.download`, used when you paste a model link.
Prompts and replies stay in app-private storage (`files/conversations/`), with backups
disabled in the manifest.
