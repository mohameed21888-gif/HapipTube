package com.hapiptube.app.data.update

import com.hapiptube.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface UpdateCheckResult {
    /** No repository was baked into this build (local build) - nothing to check. */
    data object Disabled : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Available(val offer: UpdateOffer) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

/**
 * Asks GitHub for the latest release of the repo this build came from (HapipTube_SKILL.md section 7).
 * Needs the repo to be public: an unauthenticated request cannot see a private repo's releases, and we deliberately
 * never embed a token in the APK. Unauthenticated API limit is 60 requests/hour per IP - plenty for one check per launch.
 */
object UpdateChecker {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun check(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val repo = BuildConfig.UPDATE_REPO
        if (repo.isEmpty()) return@withContext UpdateCheckResult.Disabled
        if (!UpdateLogic.isValidRepo(repo)) return@withContext UpdateCheckResult.Failed("إعداد مستودع التحديث غير صالح")
        try {
            val request = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .build()
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> return@withContext UpdateCheckResult.Failed(
                        "لا يوجد إصدار منشور بعد (أو أن المستودع خاص، ويجب أن يكون عامًا ليعمل التحديث)"
                    )
                    response.code == 403 || response.code == 429 -> return@withContext UpdateCheckResult.Failed(
                        "رفض GitHub الطلب مؤقتًا (حد الطلبات). جرّب بعد قليل"
                    )
                    !response.isSuccessful -> return@withContext UpdateCheckResult.Failed("خطأ من GitHub: ${response.code}")
                }
                val body = response.body?.string() ?: return@withContext UpdateCheckResult.Failed("رد فارغ من GitHub")
                val json = JSONObject(body)
                val assets = json.optJSONArray("assets")
                val list = buildList {
                    if (assets != null) for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        add(
                            ReleaseAsset(
                                name = a.optString("name"),
                                url = a.optString("browser_download_url"),
                                sizeBytes = a.optLong("size", -1L),
                                sha256 = UpdateLogic.parseDigest(a.optString("digest", "").ifEmpty { null })
                            )
                        )
                    }
                }
                val offer = UpdateLogic.pickOffer(ReleaseInfo(json.optString("tag_name"), list), repo, BuildConfig.VERSION_CODE)
                if (offer == null) UpdateCheckResult.UpToDate else UpdateCheckResult.Available(offer)
            }
        } catch (e: IOException) {
            UpdateCheckResult.Failed("لا يوجد اتصال بالإنترنت أو أن GitHub غير متاح")
        } catch (e: org.json.JSONException) {
            UpdateCheckResult.Failed("رد GitHub غير مفهوم")
        }
    }
}
