package com.hapiptube.app.data.download

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException

/**
 * Moves a finished download from the app's private folder into the device's public media library.
 *
 * Order of destinations:
 *  1. A custom folder the user picked (SAF tree URI, D-016 item 12) - if it is still accessible.
 *  2. Android 10+ (API 29+): MediaStore -> Movies/HapipTube or Music/HapipTube. No permission needed.
 *  3. Android 7-9 (API 24-28): direct write to the public Movies/Music folder + media scan. Needs the
 *     WRITE_EXTERNAL_STORAGE runtime permission (requested by MainActivity). Without it the file stays in the app's
 *     private folder and the UI says so (previously this was the silent default on <= 9 - fixed).
 *
 * The returned string is a `content://` URI or an absolute file path (both are understood by the library/player).
 */
object MediaStorePublisher {

    private const val APP_FOLDER = "HapipTube"

    @Throws(IOException::class)
    fun publish(context: Context, file: File, displayName: String, mimeType: String, isAudio: Boolean, subFolder: String? = null): String {
        val tree = DownloadSettings.treeUri(context, isAudio)
        if (tree != null) {
            try {
                return publishToTree(context, tree, file, displayName, mimeType, subFolder)
            } catch (e: Exception) {
                // Permission revoked / folder deleted: fall through to the default location instead of losing the file.
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishToMediaStore(context, file, displayName, mimeType, isAudio, subFolder)
        } else {
            publishLegacy(context, file, displayName, mimeType, isAudio, subFolder)
        }
    }

    /** Finds the child folder [name] of [parent] inside a picked tree, or creates it (playlist folders, Batch 2b). */
    private fun findOrCreateDir(context: Context, tree: android.net.Uri, parent: android.net.Uri, name: String): android.net.Uri {
        val resolver = context.contentResolver
        val parentId = DocumentsContract.getDocumentId(parent)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
            }
        }
        return DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw IOException("تعذّر إنشاء مجلد القائمة")
    }

    private fun publishToTree(context: Context, tree: android.net.Uri, file: File, displayName: String, mimeType: String, subFolder: String?): String {
        val resolver = context.contentResolver
        var parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        if (!subFolder.isNullOrBlank()) parent = findOrCreateDir(context, tree, parent, subFolder)
        val doc = DocumentsContract.createDocument(resolver, parent, mimeType, displayName)
            ?: throw IOException("تعذّر إنشاء الملف في المجلد المخصص")
        try {
            val out = resolver.openOutputStream(doc) ?: throw IOException("تعذّر فتح الملف للكتابة")
            out.use { o -> file.inputStream().use { it.copyTo(o) } }
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, doc) } catch (ignored: Exception) {}
            throw if (e is IOException) e else IOException("فشل نسخ الملف للمجلد المخصص", e)
        }
        return doc.toString()
    }

    private fun publishToMediaStore(context: Context, file: File, displayName: String, mimeType: String, isAudio: Boolean, subFolder: String?): String {
        val collection = if (isAudio) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val folder = if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/$APP_FOLDER" + (subFolder?.takeIf { it.isNotBlank() }?.let { "/$it" } ?: ""))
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

    @Suppress("DEPRECATION") // getExternalStoragePublicDirectory is the only public-folder API below API 29
    private fun publishLegacy(context: Context, file: File, displayName: String, mimeType: String, isAudio: Boolean, subFolder: String?): String {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return file.absolutePath // stays private; the UI explains and the user can grant the permission

        val root = Environment.getExternalStoragePublicDirectory(if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES)
        val base = File(root, APP_FOLDER)
        val dir = if (subFolder.isNullOrBlank()) base else File(base, subFolder)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("تعذّر إنشاء مجلد HapipTube")
        val target = uniqueFile(dir, displayName)
        val part = File(dir, target.name + ".part")
        try {
            file.inputStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            if (!part.renameTo(target)) throw IOException("تعذّر إنهاء الملف في المجلد العام")
        } catch (e: Exception) {
            part.delete(); target.delete()
            throw if (e is IOException) e else IOException("فشل نسخ الملف للمجلد العام", e)
        }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mimeType), null)
        return target.absolutePath
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) { f = File(dir, "$stem ($i)$ext"); i++ }
        return f
    }
}
