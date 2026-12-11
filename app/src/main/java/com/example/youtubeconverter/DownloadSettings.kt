package com.example.youtubeconverter

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File

/**
 * Where finished files go.
 *
 * By default they go to Download/Converted Files. The user can pick any folder
 * with the system folder picker, and the app keeps the permission.
 */
object DownloadSettings {
    private const val PREFS = "download_settings"
    private const val KEY_TREE = "save_tree"
    private const val KEY_NAME = "save_name"

    const val DEFAULT_NAME = "Download/Converted Files"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun folderUri(context: Context): Uri? {
        val raw = prefs(context).getString(KEY_TREE, null) ?: return null
        return runCatching { Uri.parse(raw) }.getOrNull()
    }

    fun folderName(context: Context): String =
        prefs(context).getString(KEY_NAME, null) ?: DEFAULT_NAME

    fun setFolder(context: Context, uri: Uri, name: String) {
        prefs(context)
            .edit()
            .putString(KEY_TREE, uri.toString())
            .putString(KEY_NAME, name)
            .apply()
    }

    fun useDefault(context: Context) {
        prefs(context).edit().remove(KEY_TREE).remove(KEY_NAME).apply()
    }

    /** Reads the folder name of a tree link, e.g. "Music". */
    fun nameOf(context: Context, uri: Uri): String =
        DocumentFile.fromTreeUri(context, uri)?.name ?: "Chosen folder"

    /**
     * Copies one finished file into the chosen folder.
     * Returns false when the folder no longer works, so the caller can fall back.
     */
    fun saveToFolder(context: Context, tree: Uri, source: File, baseName: String, ext: String): Boolean {
        val mime = if (ext.equals("mp3", true)) "audio/mpeg" else "video/mp4"
        return try {
            val folder = DocumentFile.fromTreeUri(context, tree) ?: return false

            // Pick a name that is not in the folder yet.
            var name = "$baseName.$ext"
            var index = 1
            while (folder.findFile(name) != null) {
                name = "$baseName ($index).$ext"
                index++
                if (index > 500) return false
            }

            val created = folder.createFile(mime, baseName) ?: return false
            if (!created.name.orEmpty().endsWith(".$ext", ignoreCase = true)) {
                created.renameTo(name)
            }

            context.contentResolver.openOutputStream(created.uri)?.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            } ?: return false

            created.length() > 0
        } catch (e: Exception) {
            false
        }
    }
}

/** Starts the download worker. */
fun startQueueService(context: Context) {
    context.startForegroundService(
        Intent(context, QueueService::class.java).setAction(QueueService.ACTION_START)
    )
}
