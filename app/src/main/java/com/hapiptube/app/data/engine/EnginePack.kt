package com.hapiptube.app.data.engine

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Pure rules of the signed engine pack (Batch 7, ADR D-037): what the manifest says, which version counts as newer, and the
 * file checksum. No Android classes, so it is unit-tested. The manifest (engine.json) is signed as a whole; it names the
 * SHA-256 and size of the yt-dlp file, so a signed manifest + matching file = a trusted engine.
 */
object EnginePack {

    data class Manifest(val version: String, val sha256: String, val size: Long)

    private val VERSION = Regex("""\d{4}\.\d{2}\.\d{2}(\.\d+)?""")
    private val HEX64 = Regex("[0-9a-f]{64}")
    const val MAX_SIZE = 40L * 1024 * 1024

    /** The manifest CI writes is one compact JSON line; fields are read by name. Throws IllegalArgumentException when anything is off. */
    fun parseManifest(bytes: ByteArray): Manifest {
        val text = String(bytes, Charsets.UTF_8)
        fun str(name: String) = Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(text)?.groupValues?.get(1)
        fun num(name: String) = Regex("\"$name\"\\s*:\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull()
        require(num("format") == 1L) { "unsupported manifest format" }
        val version = str("ytdlp_version")?.takeIf { VERSION.matches(it) } ?: throw IllegalArgumentException("bad version")
        val sha = str("sha256")?.lowercase()?.takeIf { HEX64.matches(it) } ?: throw IllegalArgumentException("bad sha256")
        val size = num("size")?.takeIf { it in 1..MAX_SIZE } ?: throw IllegalArgumentException("bad size")
        return Manifest(version, sha, size)
    }

    /** yt-dlp versions are dates ("2026.12.01", nightly "2026.12.01.123456"): compared part by part as numbers. */
    fun compareVersions(a: String, b: String): Int {
        val x = a.trim().split('.').map { it.toLongOrNull() ?: 0L }
        val y = b.trim().split('.').map { it.toLongOrNull() ?: 0L }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0L }).compareTo(y.getOrElse(i) { 0L })
            if (c != 0) return c
        }
        return 0
    }

    /** True when [candidate] should replace [installed]. Never downgrades (a replayed old signed manifest does nothing). */
    fun isNewer(candidate: String, installed: String?): Boolean =
        installed.isNullOrBlank() || compareVersions(candidate, installed) > 0

    fun sha256Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256Hex(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        return hex(md.digest())
    }

    fun sha256Hex(file: File): String = file.inputStream().use { sha256Hex(it) }

    private fun hex(d: ByteArray) = d.joinToString("") { "%02x".format(it) }
}
