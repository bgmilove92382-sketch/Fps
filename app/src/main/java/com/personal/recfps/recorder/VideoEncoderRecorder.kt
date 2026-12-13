package com.personal.recfps.recorder

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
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
    private var encodeThread: HandlerThread? = null
    private var encodeHandler: Handler? = null

    fun start() {
        if (isRecording.getAndSet(true)) return

        encodeThread = HandlerThread("VideoEncodeThread").apply { start() }
        encodeHandler = Handler(encodeThread!!.looper)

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

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        val surface = codec.createInputSurface()
        codec.start()

        val mp4Muxer = MediaMuxer(
            outputFile.absolutePath,
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        )

        val vDisplay = mediaProjection.createVirtualDisplay(
            "RecFpsDisplay",
            config.width,
            config.height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            encodeHandler
        )

        encoder = codec
        inputSurface = surface
        muxer = mp4Muxer
        virtualDisplay = vDisplay

        encodeHandler?.post { drainEncoder(endOfStream = false) }
    }

    private fun drainEncoder(endOfStream: Boolean) {
        val codec = encoder ?: return
        val mp4Muxer = muxer ?: return

        if (endOfStream) {
            codec.signalEndOfInputStream()
        }

        val bufferInfo = MediaCodec.BufferInfo()
        while (true) {
            val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream && isRecording.get()) {
                        encodeHandler?.postDelayed({ drainEncoder(false) }, 5L)
                    }
                    return
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (muxerStarted) {
                        throw IllegalStateException("Muxer format changed after start")
                    }
                    val newFormat = codec.outputFormat
                    videoTrackIndex = mp4Muxer.addTrack(newFormat)
                    mp4Muxer.start()
                    muxerStarted = true
                }
                outIndex >= 0 -> {
                    val encodedData = codec.getOutputBuffer(outIndex) ?: run {
                        codec.releaseOutputBuffer(outIndex, false)
                        continue
                    }

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        bufferInfo.size = 0
                    }

                    if (bufferInfo.size > 0 && muxerStarted) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        mp4Muxer.writeSampleData(videoTrackIndex, encodedData, bufferInfo)
                    }

                    codec.releaseOutputBuffer(outIndex, false)

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        return
                    }
                }
            }
        }
    }

    fun stop() {
        if (!isRecording.getAndSet(false)) return

        encodeHandler?.post {
            try {
                drainEncoder(endOfStream = true)
            } catch (_: Exception) {
            } finally {
                releaseAll()
            }
        }
        encodeThread?.quitSafely()
        encodeThread = null
        encodeHandler = null
    }

    private fun releaseAll() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null

        try { inputSurface?.release() } catch (_: Exception) {}
        inputSurface = null

        try {
            encoder?.stop()
            encoder?.release()
        } catch (_: Exception) {}
        encoder = null

        try {
            if (muxerStarted) {
                muxer?.stop()
            }
            muxer?.release()
        } catch (_: Exception) {}
        muxer = null
        muxerStarted = false
        videoTrackIndex = -1
    }
}
