package com.hapiptube.app.player

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

/**
 * Subtitle files the user attached to a library item. The picked file is copied (as UTF-8 text) into the app's own
 * folder, so it keeps working after the picker permission ends, and removing the item's subtitles never touches the
 * user's original file. Keyed by the library item id (the MediaItem's mediaId).
 */
object SubtitleStore {
    private const val MAX_BYTES = 2L * 1024 * 1024 // a feature-length SRT is ~100-200 KB

    private fun file(context: Context, itemId: String): File {
        // The id is only ever a number made by the app, but never trust a value that ends up in a path.
        val safe = itemId.filter { it.isLetterOrDigit() || it == '_' }.ifEmpty { "x" }
        return File(File(context.filesDir, "subtitles").apply { mkdirs() }, "$safe.txt")
    }

    fun has(context: Context, itemId: String): Boolean = file(context, itemId).exists()

    /** @return the number of lines found, or throws [IOException] if the file is too big or is not a subtitle file. */
    @Throws(IOException::class)
    fun import(context: Context, itemId: String, source: Uri): Int {
        val bytes = context.contentResolver.openInputStream(source)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BYTES) throw IOException("الملف كبير على أن يكون ترجمة")
            }
            out.toByteArray()
        } ?: throw IOException("تعذّر فتح الملف")
        val text = SubtitleParser.decode(bytes)
        val cues = SubtitleParser.parse(text)
        if (cues.isEmpty()) throw IOException("لم أجد ترجمة صالحة في هذا الملف (المدعوم: SRT و VTT و LRC)")
        file(context, itemId).writeText(text, Charsets.UTF_8)
        return cues.size
    }

    fun load(context: Context, itemId: String): List<Cue> {
        val f = file(context, itemId)
        return if (f.exists()) try { SubtitleParser.parse(f.readText(Charsets.UTF_8)) } catch (e: Exception) { emptyList() } else emptyList()
    }

    fun remove(context: Context, itemId: String) { file(context, itemId).delete() }
}
