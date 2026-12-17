package com.hapiptube.app.player

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** One subtitle line shown from [startMs] until [endMs]. */
data class Cue(val startMs: Long, val endMs: Long, val text: String)

/**
 * Reads SRT and WebVTT subtitle files. Pure Kotlin on purpose (unit-tested without a device).
 * Tolerant of what real files look like: BOM, CRLF, missing cue numbers, VTT cue settings, `<i>` / `{\an8}` markup,
 * timestamps with comma or dot milliseconds, and files saved in Windows-1256 (common for Arabic subtitles).
 */
object SubtitleParser {

    /** Decodes raw file bytes: UTF-8 (with or without BOM) or UTF-16 with BOM, otherwise Windows-1256. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, start, bytes.size - start)).toString()
        } catch (e: CharacterCodingException) {
            val cs = try { Charset.forName("windows-1256") } catch (x: Exception) { Charsets.ISO_8859_1 }
            String(bytes, start, bytes.size - start, cs)
        }
    }

    private val TIME = Regex("""(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""")
    private val ARROW = Regex("""^\s*(\S+)\s+-->\s+(\S+)""")
    private val TAGS = Regex("""<[^>]*>|\{\\[^}]*\}""")

    private fun parseTime(s: String): Long? {
        val m = TIME.matchEntire(s) ?: return null
        val h = m.groupValues[1].ifEmpty { "0" }.toLong()
        val min = m.groupValues[2].toLong()
        val sec = m.groupValues[3].toLong()
        val ms = m.groupValues[4].padEnd(3, '0').toLong()
        return ((h * 60 + min) * 60 + sec) * 1000 + ms
    }

    private val LRC_TIME = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")

    /**
     * LRC lyrics: lines like "[01:23.45] text" (a line may carry several time tags). A line stays until the next one starts;
     * the last one is shown for 5 seconds.
     */
    fun parseLrc(text: String): List<Cue> {
        val starts = ArrayList<Pair<Long, String>>()
        for (line in text.replace("\r\n", "\n").replace('\r', '\n').removePrefix("\uFEFF").split('\n')) {
            val tags = LRC_TIME.findAll(line).toList()
            if (tags.isEmpty()) continue
            val words = line.substring(tags.last().range.last + 1).trim()
            if (words.isEmpty()) continue
            for (t in tags) {
                val min = t.groupValues[1].toLong()
                val sec = t.groupValues[2].toLong()
                val frac = t.groupValues[3].padEnd(3, '0').take(3).toLong()
                starts.add(((min * 60 + sec) * 1000 + frac) to words)
            }
        }
        starts.sortBy { it.first }
        return starts.mapIndexed { i, (start, words) ->
            val end = if (i + 1 < starts.size) starts[i + 1].first else start + 5_000L
            Cue(start, if (end > start) end else start + 1L, words)
        }
    }

    fun parse(text: String): List<Cue> {
        if (!text.contains("-->") && LRC_TIME.containsMatchIn(text)) return parseLrc(text)
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').removePrefix("﻿").split('\n')
        val cues = ArrayList<Cue>()
        var i = 0
        while (i < lines.size) {
            val arrow = ARROW.find(lines[i])
            if (arrow == null) { i++; continue }
            val start = parseTime(arrow.groupValues[1])
            val end = parseTime(arrow.groupValues[2])
            i++
            val body = ArrayList<String>()
            while (i < lines.size && lines[i].isNotBlank()) { body.add(lines[i]); i++ }
            if (start != null && end != null && end > start) {
                val clean = body.joinToString("\n") { TAGS.replace(it, "").trim() }
                    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
                    .trim()
                if (clean.isNotEmpty()) cues.add(Cue(start, end, clean))
            }
        }
        return cues.sortedBy { it.startMs }
    }

    /** The cue on screen at [positionMs], or null. [cues] must be sorted by start (as [parse] returns them). */
    fun cueAt(cues: List<Cue>, positionMs: Long): Cue? {
        var lo = 0
        var hi = cues.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        // Cues can overlap, so look back a few entries for one that is still showing.
        var k = found
        var steps = 0
        while (k >= 0 && steps < 4) {
            if (positionMs < cues[k].endMs) return cues[k]
            k--; steps++
        }
        return null
    }
}
