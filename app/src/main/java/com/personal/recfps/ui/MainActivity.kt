package com.personal.recfps.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.personal.recfps.recorder.RecFpsForegroundService
import com.personal.recfps.recorder.StorageLocation
import com.personal.recfps.storage.StorageOutputHelper

class MainActivity : AppCompatActivity() {

    private val prefs by lazy {
        getSharedPreferences("recfps_prefs", Context.MODE_PRIVATE)
    }
    private val storageHelper by lazy { StorageOutputHelper(this) }

    private var selectedStorage: StorageLocation = StorageLocation.SD_CARD
    private var sdTreeUri: String? = null
    private var selectedMode: String = "SIMULATED"

    private lateinit var tvSdPath: TextView
    private lateinit var etMinFps: EditText
    private lateinit var etMaxFps: EditText
    private lateinit var etTargetPkg: EditText

    private val pickSdFolderLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val uri: Uri? = result.data?.data
                if (uri != null && storageHelper.persistSdTreePermission(uri)) {
                    sdTreeUri = uri.toString()
                    prefs.edit().putString("sd_tree_uri", sdTreeUri).apply()
                    tvSdPath.text = "SD Folder: Selected"
                    Toast.makeText(this, "SD Card folder set", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "SD permission failed", Toast.LENGTH_SHORT).show()
                }
            }
        }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                launchService(result.resultCode, result.data)
            } else {
                Toast.makeText(this, "Screen capture cancelled", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sdTreeUri = prefs.getString("sd_tree_uri", null)
        val savedStorage = prefs.getString("storage_loc", StorageLocation.SD_CARD.name)
        selectedStorage = try {
            StorageLocation.valueOf(savedStorage ?: StorageLocation.SD_CARD.name)
        } catch (_: Exception) {
            StorageLocation.SD_CARD
        }

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val title = TextView(this).apply {
            text = "RecFPS Personal (1080p 60FPS)"
            textSize = 20f
        }
        root.addView(title)

        // Storage selection: SD Card vs Internal
        val lblStorage = TextView(this).apply {
            text = "\nSave Video Location:"
            textSize = 15f
        }
        root.addView(lblStorage)

        val rbSd = RadioButton(this).apply {
            text = "SD Card"
            isChecked = selectedStorage == StorageLocation.SD_CARD
        }
        val rbInternal = RadioButton(this).apply {
            text = "Internal Storage"
            isChecked = selectedStorage == StorageLocation.INTERNAL
        }
        val rgStorage = RadioGroup(this).apply {
            addView(rbSd)
            addView(rbInternal)
            setOnCheckedChangeListener { _, checkedId ->
                selectedStorage = if (checkedId == rbInternal.id) {
                    StorageLocation.INTERNAL
                } else {
                    StorageLocation.SD_CARD
                }
                prefs.edit().putString("storage_loc", selectedStorage.name).apply()
            }
        }
        root.addView(rgStorage)

        tvSdPath = TextView(this).apply {
            text = if (sdTreeUri != null) "SD Folder: Selected" else "SD Folder: Not selected yet"
        }
        root.addView(tvSdPath)

        val btnPickSd = Button(this).apply {
            text = "Choose SD Card Folder"
            setOnClickListener {
                pickSdFolderLauncher.launch(storageHelper.createOpenSdTreeIntent())
            }
        }
        root.addView(btnPickSd)

        // FPS Mode selection
        val lblFps = TextView(this).apply {
            text = "\nFPS Meter Mode:"
            textSize = 15f
        }
        root.addView(lblFps)

        val rbSim = RadioButton(this).apply {
            text = "Custom Range (Simulated)"
            isChecked = true
        }
        val rbShizuku = RadioButton(this).apply {
            text = "Real-Time (Shizuku)"
        }
        val rgMode = RadioGroup(this).apply {
            addView(rbSim)
            addView(rbShizuku)
            setOnCheckedChangeListener { _, checkedId ->
                selectedMode = if (checkedId == rbShizuku.id) "SHIZUKU" else "SIMULATED"
            }
        }
        root.addView(rgMode)

        etMinFps = EditText(this).apply {
            hint = "Min FPS (e.g. 60)"
            setText("60")
        }
        etMaxFps = EditText(this).apply {
            hint = "Max FPS (e.g. 90)"
            setText("90")
        }
        etTargetPkg = EditText(this).apply {
            hint = "Target package for Shizuku (e.g. com.pubg.imobile)"
            setText(prefs.getString("target_pkg", "") ?: "")
        }
        root.addView(etMinFps)
        root.addView(etMaxFps)
        root.addView(etTargetPkg)

        val btnOverlayPerm = Button(this).apply {
            text = "Grant Overlay Permission"
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    Toast.makeText(this@MainActivity, "Overlay permission already granted", Toast.LENGTH_SHORT).show()
                }
            }
        }
        root.addView(btnOverlayPerm)

        val btnStart = Button(this).apply {
            text = "\nStart Recorder + FPS"
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Please grant Overlay permission first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                prefs.edit().putString("target_pkg", etTargetPkg.text.toString().trim()).apply()
                val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(mpManager.createScreenCaptureIntent())
            }
        }
        root.addView(btnStart)

        val btnStop = Button(this).apply {
            text = "Stop Recorder + FPS"
            setOnClickListener {
                val stopIntent = Intent(this@MainActivity, RecFpsForegroundService::class.java).apply {
                    action = RecFpsForegroundService.ACTION_STOP_ALL
                }
                startService(stopIntent)
            }
        }
        root.addView(btnStop)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun launchService(resultCode: Int, resultData: Intent) {
        val minFps = etMinFps.text.toString().toIntOrNull() ?: 60
        val maxFps = etMaxFps.text.toString().toIntOrNull() ?: 90
        val targetPkg = etTargetPkg.text.toString().trim().ifEmpty { null }

        val serviceIntent = Intent(this, RecFpsForegroundService::class.java).apply {
            action = RecFpsForegroundService.ACTION_START_ALL
            putExtra(RecFpsForegroundService.EXTRA_RESULT_CODE, resultCode)
            putExtra(RecFpsForegroundService.EXTRA_RESULT_DATA, resultData)
            putExtra(RecFpsForegroundService.EXTRA_STORAGE, selectedStorage.name)
            putExtra(RecFpsForegroundService.EXTRA_SD_URI, sdTreeUri)
            putExtra(RecFpsForegroundService.EXTRA_FPS_MODE, selectedMode)
            putExtra(RecFpsForegroundService.EXTRA_MIN_FPS, minFps)
            putExtra(RecFpsForegroundService.EXTRA_MAX_FPS, maxFps)
            putExtra(RecFpsForegroundService.EXTRA_TARGET_PKG, targetPkg)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }
}
