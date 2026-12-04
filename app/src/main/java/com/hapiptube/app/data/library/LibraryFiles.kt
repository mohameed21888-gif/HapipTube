package com.hapiptube.app.data.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/**
 * File-level helpers for library items (F-011). The library is built from database rows, but the media itself lives in
 * MediaStore or a folder the user picked, and the user can delete it from the gallery or a file manager at any time.
 * All functions are blocking: call them from Dispatchers.IO, except [shareIntent] which only builds an Intent.
 */
object LibraryFiles {

    /** True if the file behind [uriString] can still be opened. Any failure counts as "gone" (never throws). */
    fun exists(context: Context, uriString: String): Boolean = try {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file") {
            uri.path?.let { File(it).exists() } ?: false
        } else {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }
    } catch (e: Exception) {
        false
    }

    /** Deletes the media file. Returns true when it is gone afterwards (already missing counts as success). */
    fun delete(context: Context, uriString: String): Boolean = try {
        val uri = Uri.parse(uriString)
        when {
            uri.scheme == "file" -> uri.path?.let { File(it).delete() || !File(it).exists() } ?: false
            DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.deleteDocument(context.contentResolver, uri)
            else -> context.contentResolver.delete(uri, null, null) > 0
        } || !exists(context, uriString)
    } catch (e: Exception) {
        !exists(context, uriString)
    }

    /** A chooser intent that shares the file itself (not its link). The receiving app gets temporary read access. */
    fun shareIntent(uriString: String, mediaType: String): Intent {
        val uri = Uri.parse(uriString)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = if (mediaType.startsWith("audio")) "audio/*" else "video/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "مشاركة").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** "Open with…": lets another player app open the file. */
    fun viewIntent(uriString: String, mediaType: String): Intent {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uriString), if (mediaType.startsWith("audio")) "audio/*" else "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(view, "فتح بواسطة").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Best effort: opens the Files app at the download folder (the default HapipTube folder or the one the user picked). */
    fun folderIntent(isAudio: Boolean, pickedTree: Uri?): Intent {
        val folder = if (pickedTree != null) {
            DocumentsContract.buildDocumentUriUsingTree(pickedTree, DocumentsContract.getTreeDocumentId(pickedTree))
        } else {
            Uri.parse("content://com.android.externalstorage.documents/document/primary%3A" + Uri.encode(if (isAudio) "Music/HapipTube" else "Movies/HapipTube"))
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(folder, "vnd.android.document/directory")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
