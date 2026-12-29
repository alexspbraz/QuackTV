// Xtream Codes logins and answers. The same rules as the desktop apps (XtreamAccount, XtreamReader).
package app.quacktv.core

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.BufferedInputStream
import java.io.IOException
import java.io.FilterReader
import java.io.InputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

private const val HEX = "0123456789abcdef"

/** The first 16 bytes in lower case. Favourites are stored by keys written like this, so it must never change. */
fun hex16(hash: ByteArray): String {
    val text = CharArray(32)
    for (i in 0 until 16) {
        val byte = hash[i].toInt()
        text[2 * i] = HEX[byte shr 4 and 15]
        text[2 * i + 1] = HEX[byte and 15]
    }
    return String(text)
}

/**
 * An Xtream login. It is stored as an ordinary playlist source, server/player_api.php?username=&password=, so it needs
 * nothing of its own in the database or in a backup. [server] is scheme, host, port and any path, without a closing slash.
 */
data class XtreamAccount(val server: String, val user: String, val password: String) {
    private val query get() = "username=${encode(user)}&password=${encode(password)}"
    private val path get() = "${encode(user)}/${encode(password)}"

    val source get() = "$server$API?$query"
    val guide get() = "$server/xmltv.php?$query"
    fun call(action: String?) = if (action == null) source else "$source&action=$action"

    fun live(id: String) = "$server/live/$path/$id.ts"
    /** [kind] is "movie" or "series". */
    fun recording(kind: String, id: String, extension: String) = "$server/$kind/$path/$id.$extension"

    /** A channel key that does not change with the password. [kind]: "live", "movie", "series" or "episode". */
    fun key(kind: String, id: String): String {
        val uri = URI(server)
        val port = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
        // The authority without a login, for host names java.net.URI will not parse (underscores).
        val host = (uri.host ?: uri.rawAuthority.substringAfterLast('@').substringBeforeLast(':')).lowercase()
        return hex16(MessageDigest.getInstance("SHA-256").digest("xtream\n$host:$port\n$kind\n$id".toByteArray()))
    }

    companion object {
        private const val API = "/player_api.php"

        private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
        private fun decode(text: String) = try {
            URLDecoder.decode(text, "UTF-8")
        } catch (_: IllegalArgumentException) {
            text
        }

        private fun isWeb(address: String) = UrlPolicy.isRemote(address) &&
            address.substringAfter("://").substringBefore('/').isNotEmpty() && address.none { it.isWhitespace() || it.isISOControl() }

        /** Null when the source is anything else, including a get.php M3U link. */
        fun parse(source: String): XtreamAccount? {
            val path = source.substringBefore('?').substringBefore('#')
            if (!isWeb(path) || !path.endsWith(API, true)) return null
            val values = source.substringAfter('?', "").substringBefore('#').split('&')
                .filter { it.indexOf('=') > 0 }.associate { it.substringBefore('=') to decode(it.substringAfter('=')) }
            val user = values["username"].orEmpty()
            val password = values["password"].orEmpty()
            return if (user.isEmpty() || password.isEmpty()) null else XtreamAccount(path.dropLast(API.length), user, password)
        }

        /** From what a person typed. "host:port" is enough for the server; so is a pasted API or M3U link. */
        fun from(server: String, user: String, password: String): XtreamAccount? {
            var text = server.trim()
            if (text.isEmpty() || user.isEmpty() || password.isEmpty()) return null
            if ("://" !in text) text = "http://$text"
            var path = text.substringBefore('?').substringBefore('#')
            if (!isWeb(path)) return null
            for (file in listOf(API, "/get.php", "/xmltv.php")) if (path.endsWith(file, true)) path = path.dropLast(file.length)
            path = path.trimEnd('/')
            // Something java.net cannot read could not be keyed later.
            val usable = runCatching { URI(path).rawAuthority != null }.getOrDefault(false)
            return if (usable) XtreamAccount(path, user, password) else null
        }
    }
}

/** Reads the API's answers. They are untrusted and untidy: numbers arrive as strings, fields are null or missing. */
object XtreamReader {
    private const val UNREADABLE = "The server sent an unreadable answer."
    private const val MAX_EPISODES = 20_000
    // Longer text would not fit when the row is read back from the database.
    private const val MAX_TEXT = 8 * 1024

    // Json holds a whole text in memory before it can be cut to MAX_TEXT.
    private const val MAX_ITEM = 16 * 1024 * 1024

    /** Fails once one item of an answer is larger than any real one. */
    private class Limited(answer: InputStream) : FilterReader(answer.reader()) {
        private var read = 0
        fun startItem() { read = 0 }
        override fun read(buffer: CharArray, offset: Int, length: Int): Int = super.read(buffer, offset, length).also {
            if (it > 0) read += it
            if (read > MAX_ITEM) throw IOException("too large")
        }
    }

    /** Checks the answer to the login call. [now] in Unix seconds. */
    fun checkLogin(answer: InputStream, now: Long) {
        val info = try {
            val reader = JsonReader(Limited(answer))
            var found: Map<String, String> = emptyMap()
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() == "user_info" && reader.peek() == JsonToken.BEGIN_OBJECT) found = fields(reader) else reader.skipValue()
            }
            found
        } catch (_: IOException) {
            throw PlaylistException("This server does not answer like an Xtream server.")
        } catch (_: IllegalStateException) {
            throw PlaylistException("This server does not answer like an Xtream server.")
        }
        val allowed = info["auth"] == "1"
        val status = info["status"].orEmpty()
        val expires = info["exp_date"]?.toLongOrNull() ?: 0
        if (allowed && (status.equals("Expired", true) || (expires in 1 until now))) throw LoginRefusedException("This account has expired.")
        if (!allowed || status.equals("Banned", true) || status.equals("Disabled", true)) {
            throw LoginRefusedException("The server refused the login. Check the username and password.")
        }
    }

    /** One row per show, which cannot be played itself: its empty address says so. */
    fun shows(account: XtreamAccount, categories: Map<String, String>, input: InputStream): Sequence<ChannelEntry> =
        objects(input).mapNotNull { item ->
            val id = item.id("series_id") ?: return@mapNotNull null
            val show = entry(account, categories, item, id, "", account.key("series", id), Kind.VOD)
            show.copy(logo = picture(account, item["cover"]), series = show.name, showId = id)
        }

    /**
     * The episodes in a get_series_info answer, in order. "episodes" is an object keyed by season, or a list of
     * lists, or a plain list of episodes, or empty. One show is small, so a list is returned; it is still read as a stream.
     */
    fun episodes(account: XtreamAccount, showId: String, show: String, input: InputStream): List<ChannelEntry> {
        val found = ArrayList<ChannelEntry>()
        fun episode(reader: JsonReader, key: Int) {
            val item = fields(reader)
            val id = item.id("id") ?: return
            val season = item["season"]?.toIntOrNull() ?: key
            val episode = item["episode_num"]?.toIntOrNull() ?: 0
            found.add(
                ChannelEntry(
                    name = item["title"] ?: "%s S%02dE%02d".format(Locale.ROOT, show, season, episode),
                    url = account.recording("series", id, item.id("container_extension") ?: "mp4"),
                    kind = Kind.VOD, key = account.key("episode", id),
                    series = show, season = season, episode = episode, showId = showId,
                ),
            )
            if (found.size > MAX_EPISODES) throw PlaylistException(UNREADABLE)
        }
        fun season(reader: JsonReader, key: Int) {
            if (reader.peek() != JsonToken.BEGIN_ARRAY) return reader.skipValue()
            reader.beginArray()
            while (reader.hasNext()) if (reader.peek() == JsonToken.BEGIN_OBJECT) episode(reader, key) else reader.skipValue()
            reader.endArray()
        }
        val stream = input.buffered()
        if (blank(stream)) return found
        try {
            val reader = JsonReader(Limited(stream))
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return found
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() != "episodes") {
                    reader.skipValue()
                } else if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) season(reader, reader.nextName().toIntOrNull() ?: 0)
                    reader.endObject()
                } else if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                    reader.beginArray()
                    var key = 0
                    while (reader.hasNext()) if (reader.peek() == JsonToken.BEGIN_OBJECT) episode(reader, 0) else season(reader, ++key)
                    reader.endArray()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        } catch (_: IOException) {
            throw PlaylistException(UNREADABLE)
        } catch (_: IllegalStateException) {
            throw PlaylistException(UNREADABLE)
        }
        return found.sortedWith(compareBy({ it.season }, { it.episode }))
    }

    /** Leaves the stream at its start. True when there is nothing but white space. */
    private fun blank(stream: BufferedInputStream): Boolean {
        stream.mark(1024)
        var first = stream.read()
        while (first >= 0 && first.toChar().isWhitespace()) first = stream.read()
        if (first >= 0) stream.reset()
        return first < 0
    }

    /** One object's plain values, trimmed, cut to a sane length and not empty; anything nested is passed over. */
    private fun fields(reader: JsonReader): Map<String, String> {
        val values = HashMap<String, String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            when (reader.peek()) {
                JsonToken.STRING, JsonToken.NUMBER -> reader.nextString().trim().take(MAX_TEXT).takeIf { it.isNotEmpty() }?.let { values[name] = it }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return values
    }

    /** The objects of a list, one at a time. A provider with nothing may send false, null, {} or nothing. */
    private fun objects(input: InputStream): Sequence<Map<String, String>> = sequence {
        val stream = input.buffered()
        if (blank(stream)) return@sequence
        try {
            val limited = Limited(stream)
            val reader = JsonReader(limited)
            when (reader.peek()) {
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        limited.startItem()
                        if (reader.peek() == JsonToken.BEGIN_OBJECT) yield(fields(reader)) else reader.skipValue()
                    }
                    reader.endArray()
                }
                JsonToken.NULL -> {}
                JsonToken.BOOLEAN -> if (reader.nextBoolean()) throw PlaylistException(UNREADABLE)
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    if (reader.hasNext()) throw PlaylistException(UNREADABLE)
                }
                else -> throw PlaylistException(UNREADABLE)
            }
        } catch (_: IOException) {
            throw PlaylistException(UNREADABLE)
        } catch (_: IllegalStateException) {
            throw PlaylistException(UNREADABLE)
        }
    }

    // An id goes into an address, so only letters, digits, _ and - are accepted.
    private val safe = Regex("[A-Za-z0-9_-]{1,64}")
    private fun Map<String, String>.id(name: String) = get(name)?.takeIf(safe::matches)

    fun categories(input: InputStream): Map<String, String> = objects(input)
        .mapNotNull { c -> c.id("category_id")?.let { id -> c["category_name"]?.let { id to it } } }
        .toMap()

    /** A picture address, which may be relative to the server. Web addresses only. */
    private fun picture(account: XtreamAccount, address: String?): String? = address?.let {
        runCatching { URI(account.server + "/").resolve(it.replace(" ", "%20")).toString() }.getOrNull()?.takeIf(UrlPolicy::isRemote)
    }

    private fun entry(account: XtreamAccount, categories: Map<String, String>, item: Map<String, String>, id: String, url: String, key: String, kind: Int) =
        ChannelEntry(
            name = item["name"] ?: id, url = url, logo = picture(account, item["stream_icon"]),
            group = item.id("category_id")?.let(categories::get), channelNumber = item["num"], kind = kind, key = key,
        )

    /** Lazy: consume once, while the stream is open. */
    fun live(account: XtreamAccount, categories: Map<String, String>, input: InputStream): Sequence<ChannelEntry> =
        objects(input).mapNotNull { item ->
            val id = item.id("stream_id") ?: return@mapNotNull null
            entry(account, categories, item, id, account.live(id), account.key("live", id), Kind.LIVE).copy(tvgId = item["epg_channel_id"])
        }

    fun films(account: XtreamAccount, categories: Map<String, String>, input: InputStream): Sequence<ChannelEntry> =
        objects(input).mapNotNull { item ->
            val id = item.id("stream_id") ?: return@mapNotNull null
            val url = account.recording("movie", id, item.id("container_extension") ?: "mp4")
            entry(account, categories, item, id, url, account.key("movie", id), Kind.VOD)
        }
}
