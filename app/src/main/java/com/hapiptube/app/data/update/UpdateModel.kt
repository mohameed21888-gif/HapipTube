package com.hapiptube.app.data.update

/** One downloadable file of a GitHub release (a subset of the API's asset object). */
data class ReleaseAsset(val name: String, val url: String, val sizeBytes: Long, val sha256: String?)

/** What the updater needs to know about a release: its title and files. */
data class ReleaseInfo(val tag: String, val assets: List<ReleaseAsset>)

data class UpdateOffer(
    val versionCode: Int,
    val apkName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val sha256: String?
)

/**
 * Pure decision logic (no Android, no network) so it can be tested on its own.
 *
 * Contract with release.yml: the APK asset is named `HapipTube-<N>-arm64-v8a.apk` where N is the same number
 * passed as HAPIPTUBE_VERSION_CODE, so the version code travels in the file name and no extra JSON is needed.
 */
object UpdateLogic {
    private val APK_NAME = Regex("""^HapipTube-(\d{1,9})-arm64-v8a\.apk$""")

    /** Returns an offer only when the release carries a well-named APK that is strictly newer than [currentVersionCode]. */
    fun pickOffer(release: ReleaseInfo, repo: String, currentVersionCode: Int): UpdateOffer? {
        val prefix = "https://github.com/$repo/releases/download/"
        return release.assets.asSequence()
            .mapNotNull { asset ->
                val code = APK_NAME.matchEntire(asset.name)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
                // The download must come from this repo's own release files; anything else is refused.
                if (!asset.url.startsWith(prefix)) return@mapNotNull null
                UpdateOffer(code, asset.name, asset.url, asset.sizeBytes, asset.sha256)
            }
            .filter { it.versionCode > currentVersionCode }
            .maxByOrNull { it.versionCode }
    }

    /** "sha256:abcd…" (GitHub's digest format) -> lowercase hex, or null if absent/unrecognised. */
    fun parseDigest(digest: String?): String? {
        val hex = digest?.removePrefix("sha256:")?.lowercase() ?: return null
        return if (digest.startsWith("sha256:") && hex.matches(Regex("[0-9a-f]{64}"))) hex else null
    }

    /** `owner/name` only; protects the URL we build from a malformed build-time setting. */
    fun isValidRepo(repo: String): Boolean = repo.matches(Regex("""[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}"""))
}
