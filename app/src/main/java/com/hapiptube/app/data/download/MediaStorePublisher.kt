package com.hapiptube.app.data.download

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/**
 * Moves a finished download from the app's private folder into the device's public media library
 * (Movies/HapipTube or Music/HapipTube), so it shows up in Gallery / music apps and survives uninstall.
 *
 * Android 10+ (API 29): MediaStore insert, no permission needed for files the app itself creates.
 * Android 6-9: would need WRITE_EXTERNAL_STORAGE (a runtime permission prompt) for little benefit, so the
 * file deliberately stays in the app's own external folder and the path is returned unchanged.
 */
object MediaStorePublisher {

    /** @return a `content://` URI string when published, or the original file path when it was left in place. */
    @Throws(IOException::class)
    fun publish(context: Context, file: File, displayName: String, mimeType: String, isAudio: Boolean): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return file.absolutePath

        val collection = if (isAudio) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val folder = if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/HapipTube")
            // Hidden from other apps until the copy is complete, so nobody sees a half-written file.
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: throw IOException("تعذّر إنشاء الملف في مكتبة الجهاز")

        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("تعذّر فتح الملف للكتابة")
            output.use { out -> file.inputStream().use { input -> input.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null) // never leave a broken entry behind
            throw if (e is IOException) e else IOException("فشل نسخ الملف لمكتبة الجهاز", e)
        }
        return uri.toString()
    }
}
