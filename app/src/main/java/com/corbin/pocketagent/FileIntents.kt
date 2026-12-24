package com.corbin.pocketagent

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Real Android share sheet and open intent for files Fixer made. */
object FileIntents {
    fun share(activity: Activity, file: File): String {
        return try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = FileStore.mimeFor(file.name)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
            "Share sheet opened for ${file.name}."
        } catch (e: Exception) {
            "Could not open the share sheet: ${e.message ?: "unknown error"}"
        }
    }

    fun open(activity: Activity, file: File): String {
        return try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, FileStore.mimeFor(file.name))
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(intent)
            "Opened ${file.name}."
        } catch (e: ActivityNotFoundException) {
            "No app on this phone can open ${file.name}."
        } catch (e: Exception) {
            "Could not open ${file.name}: ${e.message ?: "unknown error"}"
        }
    }
}
