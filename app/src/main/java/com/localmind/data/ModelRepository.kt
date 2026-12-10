package com.localmind.data

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class NotGgufException(name: String) : IOException(
    "\"$name\" isn't a GGUF model. LocalMind runs GGUF files only. Convert other formats " +
        "with llama.cpp's convert_hf_to_gguf.py (see Models > Compatibility).",
)

/**
 * Models live in app-private storage (/data/data/com.localmind/files/models).
 * Files chosen through the Storage Access Framework arrive as content:// URIs,
 * which llama.cpp can't memory-map, so they're copied in once and then mmapped
 * from a real path on every load.
 */
class ModelRepository(private val context: Context) {
    private val modelsDir = File(context.filesDir, "models").apply { mkdirs() }

    suspend fun listModels(): List<LocalModel> = withContext(Dispatchers.IO) {
        modelsDir.listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }
            ?.map { LocalModel(it.nameWithoutExtension, it.absolutePath, it.length()) }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
    }

    suspend fun importFromUri(uri: Uri, onProgress: (Float) -> Unit): LocalModel = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var displayName = "model.gguf"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0 && !c.isNull(ni)) displayName = c.getString(ni)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        if (size > 0) ensureSpace(size)

        val input = resolver.openInputStream(uri) ?: throw IOException("Couldn't open $displayName")
        input.use { writeModel(it, displayName, size, onProgress) }
    }

    /** Downloads a GGUF from a direct HTTPS link (e.g. a Hugging Face ".../resolve/main/x.gguf" URL). */
    suspend fun download(urlString: String, onProgress: (Float) -> Unit): LocalModel = withContext(Dispatchers.IO) {
        val url = URL(urlString.trim())
        if (url.protocol != "https") throw IOException("Only https:// links are supported.")
        val fileName = url.path.substringAfterLast('/').ifBlank { "model.gguf" }

        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 30_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "LocalMind-Android/1.0")
        }
        try {
            conn.connect()
            if (conn.responseCode !in 200..299) {
                throw IOException("Download failed: HTTP ${conn.responseCode}")
            }
            val length = conn.contentLengthLong
            if (length > 0) ensureSpace(length)
            conn.inputStream.use { writeModel(it, fileName, length, onProgress) }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun delete(model: LocalModel): Boolean = withContext(Dispatchers.IO) {
        File(model.path).delete()
    }

    private suspend fun writeModel(
        input: InputStream,
        sourceName: String,
        expectedSize: Long,
        onProgress: (Float) -> Unit,
    ): LocalModel {
        val target = uniqueTarget(sanitize(sourceName))
        val tmp = File(modelsDir, target.name + ".part")
        try {
            // Validate the GGUF magic before writing gigabytes of the wrong thing.
            val magic = ByteArray(4)
            var read = 0
            while (read < 4) {
                val n = input.read(magic, read, 4 - read)
                if (n < 0) break
                read += n
            }
            if (read < 4 || !(magic[0] == 'G'.code.toByte() && magic[1] == 'G'.code.toByte() &&
                    magic[2] == 'U'.code.toByte() && magic[3] == 'F'.code.toByte())
            ) {
                throw NotGgufException(sourceName)
            }

            tmp.outputStream().buffered(1 shl 20).use { out ->
                out.write(magic)
                var copied = 4L
                var lastReported = -1
                val buffer = ByteArray(1 shl 20)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    copied += n
                    if (expectedSize > 0) {
                        val pct = (copied * 100 / expectedSize).toInt()
                        if (pct != lastReported) {
                            lastReported = pct
                            onProgress((copied.toFloat() / expectedSize).coerceIn(0f, 1f))
                        }
                    } else if (lastReported != -2) {
                        lastReported = -2
                        onProgress(-1f)
                    }
                }
            }
            if (!tmp.renameTo(target)) throw IOException("Couldn't save the model file.")
            return LocalModel(target.nameWithoutExtension, target.absolutePath, target.length())
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private fun ensureSpace(bytes: Long) {
        val free = StatFs(modelsDir.path).availableBytes
        if (free < bytes + SPACE_MARGIN) {
            throw IOException(
                "Not enough storage: need ${bytes / MB} MB, ${free / MB} MB free.",
            )
        }
    }

    private fun sanitize(name: String): String {
        val base = name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.').ifBlank { "model" }
        // Ollama blobs ("sha256-…") have no extension but are often plain GGUF.
        return if (base.endsWith(".gguf", ignoreCase = true)) base else "$base.gguf"
    }

    private fun uniqueTarget(fileName: String): File {
        var candidate = File(modelsDir, fileName)
        var i = 2
        val stem = fileName.removeSuffix(".gguf").removeSuffix(".GGUF")
        while (candidate.exists()) {
            candidate = File(modelsDir, "$stem-$i.gguf")
            i++
        }
        return candidate
    }

    private companion object {
        const val MB = 1024L * 1024L
        const val SPACE_MARGIN = 200L * MB
    }
}
