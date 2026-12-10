package com.localmind.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

data class DeviceInfo(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val cpuCores: Int,
    val performanceCores: Int,
    val primaryAbi: String,
) {
    /** Rough ceiling for a comfortable model file size on this device. */
    val comfortableModelBytes: Long get() = (totalRamBytes * 0.45).toLong()
}

enum class ModelFit { GOOD, TIGHT, TOO_LARGE }

/**
 * Picks sensible defaults per device. llama.cpp is memory-bandwidth bound and
 * synchronises all threads every layer, so running on slow "efficiency" cores
 * usually makes things slower; we use only the faster clusters.
 */
class DeviceProfiler(private val context: Context) {
    private val totalRam: Long by lazy { memoryInfo().totalMem }

    fun snapshot(): DeviceInfo {
        val mi = memoryInfo()
        val cores = Runtime.getRuntime().availableProcessors()
        return DeviceInfo(
            totalRamBytes = mi.totalMem,
            availableRamBytes = mi.availMem,
            cpuCores = cores,
            performanceCores = performanceCoreCount(cores),
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
        )
    }

    fun recommendedThreads(): Int =
        performanceCoreCount(Runtime.getRuntime().availableProcessors()).coerceIn(1, 8)

    fun recommendedContextSize(): Int {
        val gb = totalRam / GB.toDouble()
        return when {
            gb < 4.5 -> 1024
            gb < 7.0 -> 2048
            gb < 11.0 -> 4096
            else -> 8192
        }
    }

    /**
     * Weights are mmapped, so the whole file effectively has to fit in RAM for
     * acceptable speed. The KV cache grows with context; the estimate below is
     * calibrated on modern GQA models (Llama 3, Qwen 2.5, Gemma 2/3).
     */
    fun assessModel(sizeBytes: Long, contextSize: Int): ModelFit {
        val scale = (sizeBytes.toDouble() / (4.0 * GB)).coerceIn(0.25, 4.0)
        val kvBytes = (contextSize * 128.0 * 1024 * scale).toLong()
        val need = sizeBytes + kvBytes + 400L * 1024 * 1024
        return when {
            need <= totalRam * 0.50 -> ModelFit.GOOD
            need <= totalRam * 0.70 -> ModelFit.TIGHT
            else -> ModelFit.TOO_LARGE
        }
    }

    private fun memoryInfo(): ActivityManager.MemoryInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    }

    /** Counts cores outside the slowest cluster (e.g. 1+3+4 -> 4, 2+6 -> 2, 4+4 -> 4). */
    private fun performanceCoreCount(cores: Int): Int {
        val freqs = (0 until cores).mapNotNull { i ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrNull()
        }
        if (freqs.isEmpty()) return (cores / 2).coerceAtLeast(1)
        val slowest = freqs.min()
        val fast = freqs.count { it > slowest }
        return if (fast == 0) cores.coerceAtMost(4) else fast
    }

    private companion object {
        const val GB = 1024L * 1024L * 1024L
    }
}
