package app.quacktv.core

import org.json.JSONArray
import org.json.JSONException

/** Is there a newer release? Only version numbers are taken from GitHub's answer: the addresses are built here. */
object UpdateCheck {
    /** The only page ever opened. */
    const val PAGE = "https://github.com/alexspbraz/QuackTV/releases"
    const val LIST = "https://api.github.com/repos/alexspbraz/QuackTV/releases?per_page=30"
    private const val DAY = 24 * 60 * 60 * 1000L

    private fun numbers(text: String): List<Int>? {
        val parts = text.split('.').map { it.toIntOrNull() ?: return null }
        return parts.takeIf { it.size == 3 }
    }

    private val order = Comparator<List<Int>> { a, b ->
        a.indices.firstNotNullOfOrNull { i -> (a[i] - b[i]).takeIf { it != 0 } } ?: 0
    }

    /** The newest published version of [line] (such as "android-v") above [current], or null. */
    fun newer(json: String, line: String, current: String): String? {
        val mine = numbers(current) ?: return null
        return try {
            val releases = JSONArray(json)
            (0 until releases.length()).mapNotNull { releases.optJSONObject(it) }
                .filterNot { it.optBoolean("draft") || it.optBoolean("prerelease") }
                .map { it.optString("tag_name") }
                .filter { it.startsWith(line) }
                .mapNotNull { numbers(it.removePrefix(line)) }
                .filter { order.compare(it, mine) > 0 }
                .maxWithOrNull(order)
                ?.joinToString(".")
        } catch (_: JSONException) {
            null
        }
    }

    /** The file of an Android release that runs on every device. */
    fun apk(version: String) = "QuackTV-$version-android-universal.apk"

    /** Where a file of an Android release is downloaded from. */
    fun download(version: String, file: String) = "$PAGE/download/android-v$version/$file"

    /** The SHA-256 that a SHA256SUMS.txt gives for [file], in lower case, or null. */
    fun checksum(sums: String, file: String): String? = sums.lineSequence()
        .map { it.trim().split(Regex("\\s+"), limit = 2) }
        .firstOrNull { it.size == 2 && it[1].removePrefix("*") == file }
        ?.get(0)?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }

    /** At most once a day, and only when switched on. */
    fun due(enabled: Boolean, lastMs: Long, nowMs: Long) = enabled && (lastMs == 0L || nowMs - lastMs >= DAY || lastMs > nowMs)
}
