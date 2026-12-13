package com.personal.recfps.recorder

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import com.personal.recfps.overlay.FloatingFpsOverlay
import com.personal.recfps.overlay.FpsSource
import com.personal.recfps.overlay.ShizukuFpsSource
import com.personal.recfps.overlay.SimulatedFpsSource
import com.personal.recfps.storage.StorageOutputHelper
import java.io.File

class RecFpsForegroundService : Service() {

    companion object {
        const val ACTION_START_ALL = "com.personal.recfps.START_ALL"
        const val ACTION_STOP_ALL = "com.personal.recfps.STOP_ALL"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_STORAGE = "storage_location"
        const val EXTRA_SD_URI = "sd_tree_uri"
        const val EXTRA_FPS_MODE = "fps_mode"
        const val EXTRA_MIN_FPS = "min_fps"
        const val EXTRA_MAX_FPS = "max_fps"
        const val EXTRA_TARGET_PKG = "target_pkg"

        private const val CHANNEL_ID = "recfps_channel"
        private const val NOTIF_ID = 1001
    }

    private lateinit var storageHelper: StorageOutputHelper
    private var recorder: VideoEncoderRecorder? = null
    private var tempVideoFile: File? = null
    private var currentConfig = RecorderConfig()
    private var fpsOverlay: FloatingFpsOverlay? = null
    private var targetPackage: String? = null

    override fun onCreate() {
        super.onCreate()
        storageHelper = StorageOutputHelper(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_ALL -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                val storageName = intent.getStringExtra(EXTRA_STORAGE) ?: StorageLocation.SD_CARD.name
                val storageLoc = try {
                    StorageLocation.valueOf(storageName)
                } catch (_: Exception) {
                    StorageLocation.SD_CARD
                }
                val sdUri = intent.getStringExtra(EXTRA_SD_URI)
                val fpsMode = intent.getStringExtra(EXTRA_FPS_MODE) ?: "SIMULATED"
                val minFps = intent.getIntExtra(EXTRA_MIN_FPS, 60)
                val maxFps = intent.getIntExtra(EXTRA_MAX_FPS, 90)
                targetPackage = intent.getStringExtra(EXTRA_TARGET_PKG)

                currentConfig = RecorderConfig(
                    storageLocation = storageLoc,
                    sdTreeUriString = sdUri
                )

                startAsMediaProjectionService()
                startFpsOverlay(fpsMode, minFps, maxFps)

                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    startScreenRecording(resultCode, resultData)
                }
            }
            ACTION_STOP_ALL -> {
                stopAllAndCleanup()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsMediaProjectionService() {
        val notif = buildNotification("RecFPS running...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NOTIF_ID, notif, fgType)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startFpsOverlay(mode: String, minFps: Int, maxFps: Int) {
        val source: FpsSource = if (mode == "SHIZUKU") {
            ShizukuFpsSource { targetPackage }
        } else {
            SimulatedFpsSource(minFps, maxFps)
        }

        fpsOverlay?.hide()
        fpsOverlay = FloatingFpsOverlay(this, source).apply {
            show()
        }
    }

    private fun startScreenRecording(resultCode: Int, resultData: Intent) {
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpManager.getMediaProjection(resultCode, resultData) ?: return
        val tempFile = storageHelper.createTempInternalVideoFile()
        tempVideoFile = tempFile

        val dpi = resources.displayMetrics.densityDpi
        recorder = VideoEncoderRecorder(projection, currentConfig, tempFile, dpi).apply {
            start()
        }
    }

    private fun stopAllAndCleanup() {
        fpsOverlay?.hide()
        fpsOverlay = null

        recorder?.stop()
        recorder = null

        val fileToSave = tempVideoFile
        tempVideoFile = null
        if (fileToSave != null && fileToSave.exists()) {
            try {
                storageHelper.finalizeRecording(
                    tempFile = fileToSave,
                    storageLocation = currentConfig.storageLocation,
                    sdTreeUriString = currentConfig.sdTreeUriString
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "RecFPS Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("RecFPS Personal")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopAllAndCleanup()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
