package com.personal.recfps.overlay

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

class ShizukuFpsSource(
    private val targetPackageProvider: () -> String?
) : FpsSource {

    private var lastFrameCount: Long? = null
    private var lastReadTimeMs: Long = 0L
    private var lastFps: Int = 0

    fun isShizukuReady(): Boolean {
        return try {
            Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    override fun readFps(): Int {
        if (!isShizukuReady()) return lastFps

        val now = System.currentTimeMillis()
        val elapsedMs = now - lastReadTimeMs
        if (elapsedMs < 350L && lastFps > 0) {
            return lastFps
        }

        val targetPkg = targetPackageProvider() ?: return lastFps

        return try {
            val layerName = findLayerName(targetPkg) ?: return lastFps
            val currentCount = readFrameCountFromSurfaceFlinger(layerName) ?: return lastFps

            val prevCount = lastFrameCount
            if (prevCount != null && elapsedMs > 0L && currentCount >= prevCount) {
                val deltaFrames = currentCount - prevCount
                val computedFps = ((deltaFrames * 1000.0) / elapsedMs).toInt()
                if (computedFps in 1..240) {
                    lastFps = computedFps
                }
            }

            lastFrameCount = currentCount
            lastReadTimeMs = now
            lastFps
        } catch (_: Throwable) {
            lastFps
        }
    }

    private fun findLayerName(packageName: String): String? {
        val output = runShellCommand("dumpsys SurfaceFlinger --list") ?: return null
        return output.lineSequence()
            .map { it.trim() }
            .firstOrNull { line ->
                line.contains(packageName) &&
                    (line.contains("SurfaceView") || line.contains("BLAST") || line.contains("BufferQueue"))
            } ?: output.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.contains(packageName) }
    }

    private fun readFrameCountFromSurfaceFlinger(layerName: String): Long? {
        val output = runShellCommand("dumpsys SurfaceFlinger --latency \"$layerName\"") ?: return null
        var validLines = 0L
        output.lineSequence().drop(1).forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size >= 3) {
                val acquireTime = parts[1].toLongOrNull() ?: 0L
                if (acquireTime != Long.MAX_VALUE && acquireTime > 0L) {
                    validLines++
                }
            }
        }
        return if (validLines > 0L) validLines else null
    }

    private fun runShellCommand(command: String): String? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val sb = StringBuilder()
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                sb.append(line).append('\n')
            }
            reader.close()
            process.waitFor()
            sb.toString()
        } catch (_: Throwable) {
            null
        }
    }
}
