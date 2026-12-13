package com.personal.recfps.recorder

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.view.Surface
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class VideoEncoderRecorder(
    private val mediaProjection: MediaProjection,
    private val config: RecorderConfig,
    private val outputFile: File,
    private val densityDpi: Int
) {
    private var encoder: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var muxer: MediaMuxer? = null
    private var videoTrackIndex: Int = -1
    private var muxerStarted = false

    private val isRecording = AtomicBoolean(false)
    private var encodeThread: Thread? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            isRecording.set(false)
        }
    }

    fun start() {
        if (isRecording.getAndSet(true)) return
        try {
            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                config.width,
                config.height
            ).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, config.videoBitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, config.fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
            }

            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            encoder = codec
            inputSurface = surface

            muxer = MediaMuxer(
                outputFile.absolutePath,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )

            mediaProjection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

            virtualDisplay = mediaProjection.createVirtualDisplay(
                "RecFpsDisplay",
                config.width,
                config.height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null
            )

            encodeThread = Thread({ encodeLoop() }, "VideoEncodeThread").also { it.start() }
        } catch (e: Exception) {
            isRecording.set(false)
            releaseAll()
            throw e
        }
    }

    private fun encodeLoop() {
        try {
            while (isRecording.get()) {
                if (drain(endOfStream = false)) break
            }
            try { virtualDisplay?.release() } catch (_: Exception) {}
            virtualDisplay = null
            try { encoder?.signalEndOfInputStream() } catch (_: Exception) {}
            drain(endOfStream = true)
        } catch (_: Exception) {
        } finally {
            releaseAll()
        }
    }

    private fun drain(endOfStream: Boolean): Boolean {
        val codec = encoder ?: return true
        val mp4Muxer = muxer ?: return true
        val info = MediaCodec.BufferInfo()
        var idleRetries = 0

        while (true) {
            val outIndex = codec.dequeueOutputBuffer(info, 10_000L)
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) return false
                idleRetries++
                if (idleRetries > 300) return true
            } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (muxerStarted) throw IllegalStateException("Muxer format changed after start")
                videoTrackIndex = mp4Muxer.addTrack(codec.outputFormat)
                mp4Muxer.start()
                muxerStarted = true
            } else if (outIndex >= 0) {
                idleRetries = 0
                val data = codec.getOutputBuffer(outIndex)
                if (data != null) {
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        info.size = 0
                    }
                    if (info.size > 0 && muxerStarted) {
                        data.position(info.offset)
                        data.limit(info.offset + info.size)
                        mp4Muxer.writeSampleData(videoTrackIndex, data, info)
                    }
                }
                codec.releaseOutputBuffer(outIndex, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    return true
                }
            }
        }
    }

    fun stop() {
        isRecording.set(false)
        val t = encodeThread
        encodeThread = null
        try {
            t?.join(8000L)
        } catch (_: InterruptedException) {
        }
    }

    private fun releaseAll() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null

        try { inputSurface?.release() } catch (_: Exception) {}
        inputSurface = null

        try {
            encoder?.stop()
        } catch (_: Exception) {}
        try {
            encoder?.release()
        } catch (_: Exception) {}
        encoder = null

        try {
            if (muxerStarted) muxer?.stop()
        } catch (_: Exception) {}
        try {
            muxer?.release()
        } catch (_: Exception) {}
        muxer = null
        muxerStarted = false
        videoTrackIndex = -1

        try { mediaProjection.unregisterCallback(projectionCallback) } catch (_: Exception) {}
        try { mediaProjection.stop() } catch (_: Exception) {}
    }
}
