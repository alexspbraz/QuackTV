package app.quacktv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class CastTest {
    /** One message over a real connection; what the TV got, and what the phone was told. */
    private fun exchange(tvCode: String, phoneCode: String, message: String): Pair<String?, Boolean> = ServerSocket(0).use { server ->
        var got: String? = null
        val tv = thread { server.accept().use { TvLink.answer(it.getInputStream(), it.getOutputStream(), TvLink.key(tvCode)) { text -> got = text } } }
        val sent = Socket("127.0.0.1", server.localPort).use { TvLink.send(it.getInputStream(), it.getOutputStream(), TvLink.key(phoneCode), message) }
        tv.join()
        got to sent
    }

    @Test fun onlyTheRightCodeGetsThrough() {
        val code = TvLink.newCode()
        val request = CastRequest("http://example.invalid/live/u/p/1.ts", "TVI", userAgent = "x")
        val (got, sent) = exchange(code, code, request.toJson())
        assertTrue(sent)
        assertEquals(request, CastRequest.fromJson(got!!))
        assertEquals(null to false, exchange(code, TvLink.newCode(), request.toJson()))
    }

    @Test fun aRecordedOrOversizedMessageIsDropped() {
        val key = TvLink.key(TvLink.newCode())
        val recorded = ByteArrayOutputStream()
        TvLink.send(ByteArrayInputStream(ByteArray(16) + 1), recorded, key, "hello")
        var got: String? = null
        // The TV's challenge is new each time, so the same bytes no longer open.
        TvLink.answer(ByteArrayInputStream(recorded.toByteArray()), ByteArrayOutputStream(), key) { got = it }
        assertNull(got)
        val huge = ByteArrayOutputStream().also { DataOutputStream(it).writeInt(Int.MAX_VALUE) }
        TvLink.answer(ByteArrayInputStream(huge.toByteArray()), ByteArrayOutputStream(), key) { got = it }
        assertNull(got)
    }

    @Test fun aPhoneCannotOpenTheTvsFiles() {
        for (url in listOf("file:///sdcard/a.mp4", "content://x/y", "nonsense")) assertNull(CastRequest.fromJson(CastRequest(url, "x").toJson()))
        assertNull(CastRequest.fromJson("{}"))
    }

    @Test fun aTvThatDoesNotAnswerIsNotAWrongCode() {
        val key = TvLink.key(TvLink.newCode())
        assertThrows(EOFException::class.java) { TvLink.send(ByteArrayInputStream(ByteArray(16)), ByteArrayOutputStream(), key, "x") }
    }

    @Test fun aChromecastThatOnlyPingsIsGivenUp() {
        val ping = ByteArrayOutputStream().also {
            Chromecast(ByteArrayInputStream(ByteArray(0)), it).write(Chromecast.Message("receiver-0", "sender-0", Chromecast.HEARTBEAT, """{"type":"PING"}"""))
        }.toByteArray()
        val chromecast = Chromecast(ByteArrayInputStream(ping), ByteArrayOutputStream(), patienceMs = 0)
        assertThrows(IOException::class.java) { chromecast.play("http://h/a.m3u8", "A", "application/x-mpegurl", true) }
    }

    @Test fun typedCodes() {
        val code = TvLink.newCode()
        assertEquals(code, TvLink.normalise(code.lowercase().chunked(4).joinToString("-")))
        assertNull(TvLink.normalise("abc"))
    }

    @Test fun castMessagesAndAddresses() {
        val message = Chromecast.Message("sender-0", "receiver-0", "urn:x", """{"text":"é ${"a".repeat(300)}"}""")
        assertEquals(message, Chromecast.decode(Chromecast.encode(message)))
        assertEquals("http://h:8080/live/u/p/7.m3u8" to "application/x-mpegurl", Chromecast.media("http://h:8080/live/u/p/7.ts").single())
        assertEquals(listOf("http://h/u/p/7.m3u8", "http://h/u/p/7"), Chromecast.media("http://h/u/p/7").map { it.first })
        assertEquals("http://h/live/news/123", Chromecast.media("http://h/live/news/123").last().first)
        assertEquals("video/mp4", Chromecast.media("https://h/film.mp4?token=1").single().second)
        assertTrue(Chromecast.media("udp://239.0.0.1:1234").isEmpty())
    }

    @Test fun aChromecastIsLaunchedThenLoaded() {
        fun frames(vararg payloads: Pair<String, String>) = ByteArrayOutputStream().also { out ->
            val chromecast = Chromecast(ByteArrayInputStream(ByteArray(0)), out)
            payloads.forEach { chromecast.write(Chromecast.Message("receiver-0", "sender-0", it.first, it.second)) }
        }.toByteArray()
        val replies = frames(
            Chromecast.HEARTBEAT to """{"type":"PING"}""",
            Chromecast.RECEIVER_SPACE to """{"type":"RECEIVER_STATUS","status":{"applications":[{"appId":"CC1AD845","transportId":"t1","sessionId":"s1"}]}}""",
            // What was playing before must not count.
            Chromecast.MEDIA to """{"type":"MEDIA_STATUS","requestId":0,"status":[{"mediaSessionId":1,"playerState":"PLAYING"}]}""",
            Chromecast.MEDIA to """{"type":"MEDIA_STATUS","requestId":2,"status":[{"mediaSessionId":2,"playerState":"IDLE"}]}""",
            Chromecast.MEDIA to """{"type":"MEDIA_STATUS","requestId":0,"status":[{"mediaSessionId":2,"playerState":"PLAYING"}]}""",
        )
        val sent = ByteArrayOutputStream()
        assertTrue(Chromecast(ByteArrayInputStream(replies), sent).play("http://h/a.m3u8", "A", "application/x-mpegurl", true))
        val wire = Chromecast(ByteArrayInputStream(sent.toByteArray()), ByteArrayOutputStream())
        val said = generateSequence { runCatching { wire.read() }.getOrNull() }.toList()
        assertEquals(listOf("CONNECT", "LAUNCH", "PONG", "CONNECT", "LOAD"), said.map { org.json.JSONObject(it.payload).getString("type") })
        assertEquals("t1", said.last().destination)
    }
}
