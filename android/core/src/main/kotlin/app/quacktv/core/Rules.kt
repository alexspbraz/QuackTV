// Ported from the Windows QuackTV (TextFold, UrlPolicy, ChannelMatcher, Redactor, ReconnectPolicy).
package app.quacktv.core

import java.text.Normalizer

/**
 * Batches for the database: at most [count] items, and fewer when their text ([size], in characters) adds up, so that
 * long hostile ones cannot fill the memory.
 */
fun <T> Sequence<T>.batches(count: Int, text: Int = 2 * 1024 * 1024, size: (T) -> Int): Sequence<List<T>> = sequence {
    var batch = ArrayList<T>()
    var total = 0
    for (item in this@batches) {
        batch.add(item)
        total += size(item)
        if (batch.size >= count || total >= text) {
            yield(batch)
            batch = ArrayList()
            total = 0
        }
    }
    if (batch.isNotEmpty()) yield(batch)
}

private val marks = Regex("\\p{Mn}+")

/** Lower case without accents, so "tele" finds "Télé". */
fun fold(text: String): String =
    if (text.all { it.code < 128 }) text.lowercase()
    else marks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase()

/** Where an address came from, which decides how far it is trusted. */
enum class UrlSource { TYPED, LOCAL_PLAYLIST, REMOTE_PLAYLIST }

// A comma separates only when another address follows, so one inside a query string stays.
private val guideSeparator = Regex("""[\r\n]+|,(?=\s*(?:https?|content)://)""", RegexOption.IGNORE_CASE)

/** The guide field (and a playlist's url-tvg) as an ordered list of addresses, five at most. */
fun splitGuides(text: String): List<String> =
    text.split(guideSeparator).map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(5)

/** The guide addresses of a backup, which is untrusted: never a plain file path, as for the playlist's own address. */
fun backupGuides(text: String): String =
    splitGuides(text).filter { UrlPolicy.isRemote(it) || it.startsWith("content://") }.joinToString("\n")

/** Gate for every address handed to the player or the downloader. */
object UrlPolicy {
    private val network = setOf("http", "https", "rtsp", "rtmp", "rtmps", "udp", "rtp")

    fun isAllowed(url: String?, source: UrlSource = UrlSource.TYPED): Boolean {
        if (url.isNullOrBlank() || url.any { it.isISOControl() }) return false
        val sep = url.indexOf("://")
        if (sep <= 0) return false
        val scheme = url.substring(0, sep).lowercase()
        if (scheme in network) return url.length > sep + 3
        return when (source) {
            UrlSource.TYPED -> scheme == "file" || scheme == "content"
            // Shared storage only: a playlist must not point the player at the app's own files.
            UrlSource.LOCAL_PLAYLIST -> ".." !in url && "%" !in url &&
                (url.startsWith("file:///storage/") || url.startsWith("file:///sdcard/"))
            UrlSource.REMOTE_PLAYLIST -> false
        }
    }

    /** Whether a stream at [channel] may open [url], an address found inside it: a remote one never this device's own files. */
    fun mayOpen(url: String, channel: String): Boolean {
        fun remote(address: String) = address.substringBefore(':', "").lowercase().let { it in network || it == "data" }
        return remote(url) || !remote(channel)
    }

    fun isRemote(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)
}

/** See [ChannelMatcher.version]. */
data class Version(val key: String, val rank: Int, val word: String)

data class MatchChannel(val key: String, val tvgId: String?, val tvgName: String?, val name: String)

/** Pairs playlist channels with guide channels: exact tvg-id first, then the cleaned-up name. */
class ChannelMatcher(guide: Iterable<EpgChannel>) {
    private val byId = HashMap<String, String>()
    private val byName = HashMap<String, MutableList<String>>()

    init {
        for (g in guide) {
            byId.putIfAbsent(g.id.lowercase(), g.id)
            for (name in g.names.map(::clean).filter { it.isNotEmpty() }.distinct())
                byName.getOrPut(name) { mutableListOf() }.add(g.id)
        }
    }

    /** The guide channel id, or null. Per channel, so a 50k list needs no second in-memory copy. */
    fun match(c: MatchChannel): String? =
        c.tvgId?.let { byId[it.lowercase()] } ?: byName(c.tvgName, c.tvgId) ?: byName(c.name, c.tvgId)

    private fun byName(name: String?, tvgId: String?): String? {
        val candidates = name?.let { byName[clean(it)] } ?: return null
        val country = country(tvgId) ?: return candidates.first()
        // Namesakes in other countries have other schedules.
        return candidates.firstOrNull { country(it) == country } ?: candidates.firstOrNull { country(it) == null }
    }

    private fun country(id: String?): String? =
        if (id != null && id.length > 3 && id[id.length - 3] == '.' && id.takeLast(2).all { it in 'a'..'z' || it in 'A'..'Z' })
            id.takeLast(2).lowercase() else null

    companion object {
        /**
         * Says which names are one channel in different qualities: "TVI", "TVI HD" and "TVI 4K" share a key. A country
         * prefix stays in it, so "PT: Sports 1" is not "UK: Sports 1". Rank is the order to try them in: HD first, then
         * untagged, SD, and 4K last because it needs the most from the connection. Word is what to search for.
         */
        fun version(name: String): Version {
            // Unlike clean, brackets only separate here: "(UK)" or "(+1)" makes it another channel.
            val text = fold(name.take(NAME_LOOK)).trim()
            val found = prefix.find(text)?.value ?: ""
            val tokens = separators.split(text.substring(found.length).replace("+", " plus ")).filter { it.isNotEmpty() && it != "backup" && it != "geo" }
            val rest = tokens.filterNot { it in quality }
            val rank = when {
                tokens.any { it == "4k" || it == "uhd" } -> 3
                tokens.any { it == "sd" || it == "576p" || it == "480p" } -> 2
                tokens.any { it == "hd" || it == "fhd" || it == "fullhd" || it == "1080p" || it == "720p" } -> 0
                else -> 1
            }
            val country = found.filter { it.isLetter() }
            val key = if (rest.isEmpty()) "" else country + ":" + rest.joinToString("")
            return Version(key, rank, rest.filter { it != "plus" }.maxByOrNull { it.length } ?: "")
        }

        private val quality = setOf("hd", "fhd", "uhd", "sd", "4k", "hevc", "h264", "h265", "raw", "fullhd", "1080p", "720p", "576p", "480p")
        private val bracketed = Regex("""\[[^\]]*\]|\([^)]*\)""")
        // "uk:", "|us|", "pt - "
        private val prefix = Regex("""^(\|[a-z]{2,3}\|\s*|[a-z]{2,3}\s*[:|]\s*|[a-z]{2}\s+-\s+)""")
        private val separators = Regex("""[^\p{L}\p{Nd}]+""")

        /** "PT: SIC Notícias FHD [Geo]" becomes "sicnoticias". */
        private fun clean(name: String): String {
            val text = prefix.replaceFirst(bracketed.replace(fold(name.take(NAME_LOOK)), " ").trim(), "")
            // "+1" is a different schedule, not a quality tag, so the plus survives.
            return separators.split(text.replace("+", " plus ")).filterNot { it in quality }.joinToString("")
        }
    }
}

/**
 * Strips credentials before anything is written. IPTV addresses carry the account password in the user part,
 * the query or the path, and no pattern can tell which path segments are secret, so addresses keep only
 * scheme, host and extension. With an "@" further on, a password may have held a "/", "?" or "#", and then what looks
 * like the host is part of the login: not even that is kept.
 */
object Redactor {
    private val address = Regex("""\b([a-z][a-z0-9+.-]*://)([^\s/?#"']*)([^\s"']*)""", RegexOption.IGNORE_CASE)
    private val extension = Regex("""\.(m3u8?|ts|mp4|mkv|avi|mpd|xml|gz)$""", RegexOption.IGNORE_CASE)
    // The same paths without a scheme, as network libraries print them.
    private val accountPath = Regex("""/(live|movie|series|timeshift)/[^\s"']+""", RegexOption.IGNORE_CASE)
    private val header = Regex("""\b(cookie|set-cookie|authorization|proxy-authorization)\s*:\s*[^\r\n]+""", RegexOption.IGNORE_CASE)
    private val secret = Regex(
        """\b(user(?:name)?|u|pass(?:word)?|pwd|p|token|key|auth|apikey|api_key|sig|signature)=[^&\s"']+""",
        RegexOption.IGNORE_CASE,
    )

    fun redact(line: String): String {
        var text = address.replace(line) { m ->
            val rest = m.groupValues[3]
            val authority = if ('@' in rest) "" else m.groupValues[2].substringAfterLast('@')
            val trailing = if (rest.isNotEmpty() && rest.last() in ":.,)") rest.last().toString() else ""
            val path = rest.dropLast(trailing.length).substringBefore('?').substringBefore('#')
            val ext = extension.find(path)?.value ?: ""
            m.groupValues[1] + authority + (if (rest.length > 1) "/…$ext" else "") + trailing
        }
        text = accountPath.replace(text) { "/${it.groupValues[1]}/…" }
        text = header.replace(text) { "${it.groupValues[1]}: …" }
        return secret.replace(text) { "${it.groupValues[1]}=…" }
    }
}

/**
 * When a channel that cannot be fetched may download its playlist again: at once, and once more five minutes later in
 * case the list was mended meanwhile. The same [choice] of the user's gets no more for an hour, and a new choice waits a quarter of an
 * hour: with the network or the provider down everything fails, and downloading over and over can get an account blocked.
 */
class RefreshBudget {
    private class Spent(val choice: Int, var last: Long, var again: Boolean = false)
    private val spent = HashMap<Long, Spent>()

    fun allow(playlistId: Long, choice: Int, nowMs: Long): Boolean {
        val s = spent[playlistId]
        if (s != null && s.choice == choice && nowMs - s.last < 60 * 60_000L) {
            if (s.again || nowMs - s.last < 5 * 60_000L) return false
            s.again = true
            s.last = nowMs
            return true
        }
        if (s != null && nowMs - s.last < 15 * 60_000L) return false
        spent[playlistId] = Spent(choice, nowMs)
        return true
    }
}

/** The player does not reload a dead live stream by itself; this decides whether and when to. */
class ReconnectPolicy {
    private var playingSince: Long? = null
    var attempt = 0
        private set

    private var played = false
    /** A stream that never opened is tried once more; one that played and dropped gets every attempt. */
    val limit get() = if (played) delays.size else 1

    /** For a channel the user picked. */
    fun reset() {
        attempt = 0
        played = false
        playingSince = null
        late = 0
    }

    private var late = 0

    /** After giving up on a live channel: milliseconds until one more try, or null after ten minutes of them. */
    fun later(): Long? = if (late < 20) 30_000L.also { late++ } else null

    fun playing(nowMs: Long) {
        played = true
        // Counted from the last failure: a pause or a moment of buffering does not start the two minutes again.
        if (playingSince == null) playingSince = nowMs
    }

    /** How long to wait before the next attempt in milliseconds, or null to give up. */
    fun next(nowMs: Long): Long? {
        // Only a stream that held for two minutes starts over: one that keeps dying sooner is given up.
        playingSince?.let { if (nowMs - it >= STABLE_MS) { attempt = 0; late = 0 } }
        playingSince = null
        return if (attempt < limit) delays[attempt++] * 1000L else null
    }

    companion object {
        private val delays = intArrayOf(1, 2, 4, 8, 8)
        private const val STABLE_MS = 120_000L
        private val recordings = listOf(".mp4", ".mkv", ".avi", ".mov", ".webm", ".wmv", ".flv", ".mpg", ".mpeg", ".m4v", ".mp3")
        /** [failed] is true for an error, false for a normal end of stream. [kind]: what the playlist says it is; the address decides only for the rest. */
        fun applies(url: String, failed: Boolean, kind: Int? = null): Boolean {
            if ("://" !in url || url.startsWith("file:", true) || url.startsWith("content:", true)) return false
            // A live channel has no real end. A film does: do not start it over when it finishes.
            val path = url.substringBefore('?').substringBefore('#')
            return failed || kind == Kind.LIVE || kind != Kind.VOD && recordings.none { path.endsWith(it, true) }
        }
    }
}
