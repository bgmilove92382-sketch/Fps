package com.personal.recfps.overlay

import android.content.pm.PackageManager
import android.os.SystemClock
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class ShizukuFpsSource(
    private val targetPackageProvider: () -> String?
) : FpsSource {

    private val executor = Executors.newSingleThreadExecutor()

    @Volatile private var lastFps: Int = 0
    @Volatile private var busy = false
    private var lastRunMs = 0L
    private var cachedLayer: String? = null
    private var cachedLayerPkg: String? = null
    private var permissionRequested = false

    fun isShizukuReady(): Boolean {
        return try {
            if (!Shizuku.pingBinder()) {
                false
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                true
            } else {
                if (!permissionRequested) {
                    permissionRequested = true
                    Shizuku.requestPermission(1001)
                }
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    override fun readFps(): Int {
        if (isShizukuReady()) {
            val now = SystemClock.elapsedRealtime()
            if (!busy && now - lastRunMs >= 500L) {
                busy = true
                lastRunMs = now
                executor.execute {
                    try {
                        val pkg = targetPackageProvider()
                        if (!pkg.isNullOrBlank()) {
                            val fps = sampleFpsViaShizuku(pkg)
                            if (fps != null && fps in 1..240) {
                                lastFps = fps
                            }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        busy = false
                    }
                }
            }
        }
        return lastFps
    }

    private fun sampleFpsViaShizuku(pkg: String): Int? {
        if (cachedLayer == null || cachedLayerPkg != pkg) {
            val listOut = runShizukuShell("dumpsys SurfaceFlinger --list") ?: return null
            cachedLayer = listOut.lineSequence()
                .map { it.trim() }
                .firstOrNull { line ->
                    line.contains(pkg) &&
                        (line.contains("SurfaceView") || line.contains("BLAST") || line.contains("BufferQueue"))
                } ?: listOut.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.contains(pkg) }
            cachedLayerPkg = pkg
        }
        val layer = cachedLayer ?: return null
        val latOut = runShizukuShell("dumpsys SurfaceFlinger --latency \"$layer\"") ?: return null
        return computeFpsFromLatency(latOut)
    }

    private fun computeFpsFromLatency(raw: String): Int? {
        val timestampsNs = mutableListOf<Long>()
        raw.lineSequence().drop(1).forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size >= 2) {
                val frameReady = parts[1].toLongOrNull() ?: 0L
                if (frameReady > 0L && frameReady != Long.MAX_VALUE) {
                    timestampsNs.add(frameReady)
                }
            }
        }
        if (timestampsNs.size < 2) return null
        val first = timestampsNs.first()
        val last = timestampsNs.last()
        val spanNs = last - first
        if (spanNs <= 0L) return null
        val fps = ((timestampsNs.size - 1) * 1_000_000_000.0) / spanNs.toDouble()
        return fps.roundToInt()
    }

    private fun runShizukuShell(command: String): String? {
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as? Process
                ?: return null
            val reader = BufferedReader(InputStreamReader(proc.inputStream))
            val sb = StringBuilder()
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                sb.append(line).append('\n')
            }
            reader.close()
            proc.waitFor()
            sb.toString()
        } catch (_: Throwable) {
            null
        }
    }

    override fun close() {
        executor.shutdownNow()
    }
}
