package app.quacktv.core

import org.json.JSONException
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** What a phone asks a TV to play. [url] may hold a password: it only travels encrypted and is never logged. */
data class CastRequest(
    val url: String,
    val name: String,
    val kind: Int = Kind.LIVE,
    val fromMs: Long = 0,
    val userAgent: String? = null,
    val referrer: String? = null,
    val headers: String? = null,
    val drm: DrmSettings? = null,
) {
    fun toJson(): String = JSONObject().put("url", url).put("name", name).put("kind", kind).put("from", fromMs)
        .putOpt("userAgent", userAgent).putOpt("referrer", referrer).putOpt("headers", headers).putOpt("drm", drm?.toJson()).toString()

    companion object {
        /** Null for anything a TV must not play: only network addresses, as from a downloaded playlist. */
        fun fromJson(text: String): CastRequest? = try {
            val o = JSONObject(text)
            fun text(key: String) = o.optString(key).ifEmpty { null }
            val url = o.getString("url")
            if (!UrlPolicy.isAllowed(url, UrlSource.REMOTE_PLAYLIST)) null else CastRequest(
                url, o.optString("name").take(200), o.optInt("kind", Kind.LIVE), o.optLong("from").coerceAtLeast(0),
                text("userAgent"), text("referrer"), text("headers"), text("drm")?.let(DrmSettings::fromJson),
            )
        } catch (_: JSONException) {
            null
        }
    }
}

/**
 * QuackTV to QuackTV. The TV shows a code that is typed once on the phone; it is the key. Each connection starts with a
 * random challenge from the TV that the message is bound to, so a recorded message cannot be played again.
 */
object TvLink {
    const val SERVICE = "_quacktv._tcp"
    private const val MAX_FRAME = 16 * 1024
    private const val ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val CODE_LENGTH = 12
    const val STOP = """{"stop":true}"""
    private val random = SecureRandom()

    fun newCode() = String(CharArray(CODE_LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

    /** The code as typed: spaces, dashes and lower case do not matter. Null if it cannot be a code. */
    fun normalise(code: String) = code.uppercase().filter { it in ALPHABET }.takeIf { it.length == CODE_LENGTH }

    fun key(code: String): SecretKey {
        // SHA-1 because Android 7 has no PBKDF2 with SHA-256; the code itself carries 60 random bits.
        val spec = PBEKeySpec(code.toCharArray(), "QuackTV play on TV".toByteArray(), 100_000, 128)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded, "AES")
    }

    private fun cipher(mode: Int, key: SecretKey, iv: ByteArray, challenge: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, iv))
            updateAAD(challenge)
        }

    /** The phone's side of one message. True if the TV accepted it; false means the code is wrong. Throws if it did not answer. */
    fun send(input: InputStream, output: OutputStream, key: SecretKey, message: String): Boolean {
        val source = DataInputStream(input)
        val challenge = ByteArray(16).also(source::readFully)
        val iv = ByteArray(12).also(random::nextBytes)
        val sealed = iv + cipher(Cipher.ENCRYPT_MODE, key, iv, challenge).doFinal(message.toByteArray())
        require(sealed.size <= MAX_FRAME) { "message too long" }
        DataOutputStream(output).apply { writeInt(sealed.size); write(sealed); flush() }
        return when (source.read()) {
            1 -> true
            0 -> false
            else -> throw EOFException("the TV did not answer")
        }
    }

    /** The TV's side. [accept] gets the text of a message sealed with the right code. */
    fun answer(input: InputStream, output: OutputStream, key: SecretKey, accept: (String) -> Unit) {
        val challenge = ByteArray(16).also(random::nextBytes)
        output.write(challenge)
        output.flush()
        val source = DataInputStream(input)
        val size = source.readInt()
        if (size !in 13..MAX_FRAME) return
        val sealed = ByteArray(size).also(source::readFully)
        val message = try {
            String(cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(12), challenge).doFinal(sealed, 12, size - 12))
        } catch (_: GeneralSecurityException) {
            null
        }
        output.write(if (message == null) 0 else 1)
        output.flush()
        if (message != null) accept(message)
    }
}

/**
 * Google Cast's own protocol, spoken directly: Google's library is closed source and may not be shipped together with
 * the GPL video decoders. Messages are protobuf, each after its length, over TLS to port 8009.
 */
class Chromecast(input: InputStream, private val output: OutputStream, private val patienceMs: Long = 45_000) {
    data class Message(val source: String, val destination: String, val namespace: String, val payload: String)

    private val input = DataInputStream(input)
    private var request = 0

    fun write(message: Message) {
        val body = encode(message)
        DataOutputStream(output).apply { writeInt(body.size); write(body); flush() }
    }

    fun read(): Message {
        val size = input.readInt()
        require(size in 1..MAX_MESSAGE) { "bad message" }
        return decode(ByteArray(size).also(input::readFully))
    }

    private fun say(to: String, namespace: String, payload: JSONObject) = write(Message(SENDER, to, namespace, payload.toString()))

    /** The next answer that [wanted] recognises; heartbeats are answered on the way. */
    private fun <T : Any> await(wanted: (Message, JSONObject) -> T?): T {
        // Its heartbeats keep every read alive, so the wait as a whole needs its own limit.
        val until = System.nanoTime() + patienceMs * 1_000_000
        while (System.nanoTime() - until < 0) {
            val message = read()
            val json = runCatching { JSONObject(message.payload) }.getOrNull() ?: continue
            if (message.namespace == HEARTBEAT && json.optString("type") == "PING") {
                say(message.source, HEARTBEAT, JSONObject().put("type", "PONG"))
            } else {
                wanted(message, json)?.let { return it }
            }
        }
        throw IOException("no answer")
    }

    private fun connect(to: String) = say(to, CONNECTION, JSONObject().put("type", "CONNECT"))

    private fun player(status: JSONObject): JSONObject? {
        val apps = status.optJSONObject("status")?.optJSONArray("applications") ?: return null
        return (0 until apps.length()).map(apps::getJSONObject).firstOrNull { it.optString("appId") == MEDIA_RECEIVER }
    }

    /** Plays [url] with Google's standard player. False if the device cannot play it. */
    fun play(url: String, title: String, contentType: String, live: Boolean, fromMs: Long = 0): Boolean {
        connect(RECEIVER)
        say(RECEIVER, RECEIVER_SPACE, JSONObject().put("type", "LAUNCH").put("appId", MEDIA_RECEIVER).put("requestId", ++request))
        val app = await { message, json ->
            if (json.optString("type") == "LAUNCH_ERROR") throw IOException("launch refused")
            if (message.namespace == RECEIVER_SPACE) player(json) else null
        }
        val transport = app.getString("transportId")
        connect(transport)
        val media = JSONObject().put("contentId", url).put("contentType", contentType).put("streamType", if (live) "LIVE" else "BUFFERED")
            .put("metadata", JSONObject().put("metadataType", 0).put("title", title))
        val load = ++request
        say(
            transport, MEDIA,
            JSONObject().put("type", "LOAD").put("media", media).put("autoplay", true).put("currentTime", fromMs / 1000).put("requestId", load),
        )
        // The player also reports what it was playing before: only the session that answers this LOAD counts.
        var mine: Int? = null
        return await { _, json ->
            val first = json.optJSONArray("status")?.optJSONObject(0)
            if (first != null && json.optInt("requestId") == load) mine = first.optInt("mediaSessionId")
            val ours = first?.takeIf { mine != null && it.optInt("mediaSessionId") == mine }
            when {
                json.optString("type") in setOf("LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST") -> false
                ours?.optString("idleReason") == "ERROR" -> false
                ours?.optString("playerState") == "PLAYING" -> true
                else -> null
            }
        }
    }

    /** Ends Google's standard player if it is running; other apps on the device are left alone. */
    fun stop() {
        connect(RECEIVER)
        say(RECEIVER, RECEIVER_SPACE, JSONObject().put("type", "GET_STATUS").put("requestId", ++request))
        val status = await { message, json -> json.takeIf { message.namespace == RECEIVER_SPACE && it.optString("type") == "RECEIVER_STATUS" } }
        val session = player(status)?.optString("sessionId") ?: return
        say(RECEIVER, RECEIVER_SPACE, JSONObject().put("type", "STOP").put("sessionId", session).put("requestId", ++request))
    }

    companion object {
        const val SERVICE = "_googlecast._tcp"
        const val PORT = 8009
        private const val MEDIA_RECEIVER = "CC1AD845"
        private const val SENDER = "sender-0"
        private const val RECEIVER = "receiver-0"
        private const val CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val RECEIVER_SPACE = "urn:x-cast:com.google.cast.receiver"
        const val MEDIA = "urn:x-cast:com.google.cast.media"
        private const val MAX_MESSAGE = 128 * 1024

        /** The addresses and types to try on a Chromecast, best first; empty if it can play nothing of the kind. */
        fun media(url: String): List<Pair<String, String>> {
            if (!UrlPolicy.isRemote(url)) return emptyList()
            val path = url.substringBefore('?').lowercase()
            val xtream = Regex("(?i)(https?://[^/]+(?:/live)?/[^/]+/[^/]+/\\d+)(?:\\.ts)?").matchEntire(url)
            // Xtream servers offer the same channel as HLS, which a Chromecast can play and plain .ts it cannot.
            if (xtream != null) {
                val hls = xtream.groupValues[1] + ".m3u8" to "application/x-mpegurl"
                // Without .ts it may only look like Xtream; it may be an HLS stream with no extension.
                return if (path.endsWith(".ts")) listOf(hls) else listOf(hls, url to "application/x-mpegurl")
            }
            return listOf(when {
                path.endsWith(".m3u8") || path.endsWith(".m3u") -> url to "application/x-mpegurl"
                path.endsWith(".mpd") -> url to "application/dash+xml"
                path.endsWith(".mp4") || path.endsWith(".m4v") -> url to "video/mp4"
                path.endsWith(".webm") -> url to "video/webm"
                path.endsWith(".mkv") -> url to "video/x-matroska"
                path.endsWith(".mp3") -> url to "audio/mpeg"
                path.endsWith(".aac") -> url to "audio/aac"
                else -> url to "video/mp2t"
            })
        }

        // The six fields of Cast's CastMessage: version, source, destination, namespace, payload type, text.
        fun encode(message: Message): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            fun number(value: Int) {
                var rest = value
                while (rest >= 0x80) { out.write(rest and 0x7f or 0x80); rest = rest ushr 7 }
                out.write(rest)
            }
            fun text(field: Int, value: String) {
                val bytes = value.toByteArray()
                number(field shl 3 or 2); number(bytes.size); out.write(bytes)
            }
            number(1 shl 3); number(0)
            text(2, message.source); text(3, message.destination); text(4, message.namespace)
            number(5 shl 3); number(0)
            text(6, message.payload)
            return out.toByteArray()
        }

        fun decode(bytes: ByteArray): Message {
            var at = 0
            fun number(): Int {
                var value = 0
                var shift = 0
                do {
                    val b = bytes[at++].toInt()
                    value = value or (b and 0x7f shl shift)
                    shift += 7
                } while (b and 0x80 != 0 && shift < 35)
                return value
            }
            val texts = HashMap<Int, String>()
            while (at < bytes.size) {
                val tag = number()
                when (tag and 7) {
                    0 -> number()
                    2 -> {
                        val size = number()
                        require(size >= 0 && size <= bytes.size - at) { "bad message" }
                        texts[tag ushr 3] = String(bytes, at, size)
                        at += size
                    }
                    else -> throw IllegalArgumentException("bad message")
                }
            }
            return Message(texts[2].orEmpty(), texts[3].orEmpty(), texts[4].orEmpty(), texts[6].orEmpty())
        }
    }
}
