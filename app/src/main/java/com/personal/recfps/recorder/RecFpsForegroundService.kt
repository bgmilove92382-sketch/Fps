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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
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

        private const val TAG = "RecFpsService"
        private const val CHANNEL_ID = "recfps_channel"
        private const val NOTIF_ID = 1001
    }

    private lateinit var storageHelper: StorageOutputHelper
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recorder: VideoEncoderRecorder? = null
    private var tempVideoFile: File? = null
    private var currentConfig = RecorderConfig()
    private var fpsOverlay: FloatingFpsOverlay? = null
    private var targetPackage: String? = null
    private var stopping = false

    override fun onCreate() {
        super.onCreate()
        storageHelper = StorageOutputHelper(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val i = intent ?: return START_NOT_STICKY
        when (i.action) {
            ACTION_START_ALL -> handleStart(i)
            ACTION_STOP_ALL -> stopAndFinish()
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun readResultData(i: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            i.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            i.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        }
    }

    private fun handleStart(i: Intent) {
        if (recorder != null) return
        stopping = false

        val resultCode = i.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? = readResultData(i)

        val storageName = i.getStringExtra(EXTRA_STORAGE) ?: StorageLocation.SD_CARD.name
        val storageLoc = try {
            StorageLocation.valueOf(storageName)
        } catch (_: Exception) {
            StorageLocation.SD_CARD
        }
        val sdUri = i.getStringExtra(EXTRA_SD_URI)
        val fpsMode = i.getStringExtra(EXTRA_FPS_MODE) ?: "SIMULATED"
        val minFps = i.getIntExtra(EXTRA_MIN_FPS, 60)
        val maxFps = i.getIntExtra(EXTRA_MAX_FPS, 90)
        targetPackage = i.getStringExtra(EXTRA_TARGET_PKG)

        val dm = resources.displayMetrics
        val portrait = dm.heightPixels > dm.widthPixels
        currentConfig = RecorderConfig(
            width = if (portrait) 1080 else 1920,
            height = if (portrait) 1920 else 1080,
            storageLocation = storageLoc,
            sdTreeUriString = sdUri
        )

        startAsMediaProjectionService()
        startFpsOverlay(fpsMode, minFps, maxFps)

        if (resultCode == Activity.RESULT_OK && resultData != null) {
            startScreenRecording(resultCode, resultData)
        }
    }

    private fun startAsMediaProjectionService() {
        val notif = buildNotification("RecFPS running...")
        startForeground(
            NOTIF_ID,
            notif,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
    }

    private fun startFpsOverlay(mode: String, minFps: Int, maxFps: Int) {
        val source: FpsSource = if (mode == "SHIZUKU") {
            ShizukuFpsSource { targetPackage }
        } else {
            SimulatedFpsSource(minFps, maxFps)
        }

        fpsOverlay?.hide()
        fpsOverlay = FloatingFpsOverlay(this, source).also { it.show() }
    }

    private fun startScreenRecording(resultCode: Int, resultData: Intent) {
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpManager.getMediaProjection(resultCode, resultData) ?: return
        val tempFile = storageHelper.createTempInternalVideoFile()
        tempVideoFile = tempFile

        val dpi = resources.displayMetrics.densityDpi
        val rec = VideoEncoderRecorder(projection, currentConfig, tempFile, dpi)
        try {
            rec.start()
            recorder = rec
        } catch (e: Exception) {
            Log.e(TAG, "Recorder start failed", e)
            Toast.makeText(this, "Recorder start failed: ${e.message}", Toast.LENGTH_LONG).show()
            stopAndFinish()
        }
    }

    private fun stopAndFinish() {
        if (stopping) return
        stopping = true

        fpsOverlay?.hide()
        fpsOverlay = null

        val rec = recorder
        recorder = null
        val tmp = tempVideoFile
        tempVideoFile = null
        val cfg = currentConfig

        Thread {
            try {
                rec?.stop()
            } catch (e: Exception) {
                Log.e(TAG, "stop failed", e)
            }
            if (tmp != null && tmp.exists() && tmp.length() > 0L) {
                try {
                    storageHelper.finalizeRecording(
                        tempFile = tmp,
                        storageLocation = cfg.storageLocation,
                        sdTreeUriString = cfg.sdTreeUriString
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "finalize failed", e)
                }
            }
            mainHandler.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "RecFPS Service",
            NotificationManager.IMPORTANCE_LOW
        )
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("RecFPS Personal")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        fpsOverlay?.hide()
        fpsOverlay = null
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }
        recorder = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
