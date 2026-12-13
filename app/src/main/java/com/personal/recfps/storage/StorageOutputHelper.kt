package com.personal.recfps.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import com.personal.recfps.recorder.StorageLocation
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StorageOutputHelper(private val context: Context) {

    fun createOpenSdTreeIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        }
    }

    fun persistSdTreePermission(treeUri: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return try {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun createTempInternalVideoFile(): File {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "RecFpsTemp")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "temp_${timestamp()}.mp4")
    }

    fun createFinalInternalVideoFile(): File {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "RecFPS")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "REC_${timestamp()}.mp4")
    }

    fun moveTempToSdCard(tempFile: File, sdTreeUriString: String?): Uri? {
        if (!tempFile.exists() || sdTreeUriString.isNullOrBlank()) return null
        val treeUri = Uri.parse(sdTreeUriString)
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return null
        val targetDoc = rootDoc.createFile("video/mp4", "REC_${timestamp()}.mp4") ?: return null

        context.contentResolver.openOutputStream(targetDoc.uri, "w")?.use { out ->
            FileInputStream(tempFile).use { input ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
            out.flush()
        } ?: return null

        tempFile.delete()
        return targetDoc.uri
    }

    fun finalizeRecording(
        tempFile: File,
        storageLocation: StorageLocation,
        sdTreeUriString: String?
    ): String? {
        return when (storageLocation) {
            StorageLocation.INTERNAL -> {
                val target = createFinalInternalVideoFile()
                FileInputStream(tempFile).use { input ->
                    FileOutputStream(target).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                tempFile.delete()
                target.absolutePath
            }
            StorageLocation.SD_CARD -> {
                val sdUri = moveTempToSdCard(tempFile, sdTreeUriString)
                if (sdUri != null) {
                    sdUri.toString()
                } else {
                    // SD URI missing/inaccessible fallback -> safe internal save
                    val fallback = createFinalInternalVideoFile()
                    tempFile.copyTo(fallback, overwrite = true)
                    tempFile.delete()
                    fallback.absolutePath
                }
            }
        }
    }

    private fun timestamp(): String {
        return SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    }
}
