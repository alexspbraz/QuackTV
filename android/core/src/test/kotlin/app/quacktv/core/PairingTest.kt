package app.quacktv.core

import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    private fun send(port: Int, path: String, body: String? = null): Pair<Int, String> {
        val http = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        if (body != null) {
            http.doOutput = true
            http.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = http.responseCode
        return status to (if (status == 200) http.inputStream.bufferedReader().readText() else "")
    }

    @Test
    fun `takes one login, with any characters in the password`() {
        val got = LinkedBlockingQueue<Paired>()
        PairingServer({ it }) { got.add(it) }.use { server ->
            val password = "a&b+c%d é"
            assertEquals(404, send(server.port, "/wrong", "link=http://x/y").first)
            assertEquals(200, send(server.port, "/${server.code}").first)
            val refused = send(server.port, "/${server.code}", "link=file:///etc/passwd")
            assertEquals(true, "role=alert" in refused.second)
            val body = "link=&server=host:80&user=me&password=" + URLEncoder.encode(password, "UTF-8")
            assertEquals(200, send(server.port, "/${server.code}", body).first)
            assertEquals(Paired(server = "host:80", user = "me", password = password), got.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `a mistake keeps what was typed, except anything that can hold a password`() {
        PairingServer({ it }, language = "pt-PT") { }.use { server ->
            fun page(body: String) = send(server.port, "/${server.code}", body).second
            val page = page("server=host%3A80&user=%22%3E%3Cb%3Eme&password=&name=My+TV")
            assertTrue(page, "<html lang=\"pt-PT\">" in page && "value=\"host:80\"" in page && "value=\"My TV\"" in page)
            assertTrue(page, "value=\"&quot;&gt;&lt;b&gt;me\"" in page && "<b>" !in page)
            assertTrue("secret" !in page("user=&password=secret&server=http%3A%2F%2Fh%2Fget.php%3Fusername%3Dme%26password%3Dsecret"))
            assertTrue("secret" !in page("user=&password=secret&server=http%3A%2F%2Fme%3Asecret%40h"))
            assertTrue("secret" !in page("link=ftp%3A%2F%2Fh%2Fget.php%3Fpassword%3Dsecret"))
        }
    }

    @Test
    fun `refuses a body that is too large`() {
        PairingServer({ it }) { }.use { assertEquals(413, send(it.port, "/${it.code}", "link=" + "a".repeat(20_000)).first) }
    }

    @Test
    fun `cannot be framed or sniffed`() {
        PairingServer({ it }) { }.use {
            val http = URL("http://127.0.0.1:${it.port}/${it.code}").openConnection()
            assertEquals("nosniff", http.getHeaderField("X-Content-Type-Options"))
            assertEquals("frame-ancestors 'none'", http.getHeaderField("Content-Security-Policy"))
        }
    }

    @Test
    fun `says when wrong codes stopped it`() {
        val stopped = CountDownLatch(1)
        PairingServer({ it }, { stopped.countDown() }) { }.use { server ->
            repeat(19) { assertEquals(404, send(server.port, "/wrong").first) }
            assertEquals(1, stopped.count)
            send(server.port, "/wrong")
            assertTrue(stopped.await(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `a slow sender is cut off, also after closing, and a ninth is turned away`() {
        PairingServer({ it }, limitMs = 1500) { }.use { server ->
            val slow = List(8) { Socket("127.0.0.1", server.port) }
            Thread.sleep(300) // until each has its thread
            // Ended by the server: -1, or a reset.
            fun Socket.ended() = runCatching { soTimeout = 5000; getInputStream().read() }.fold({ it == -1 }, { it !is java.net.SocketTimeoutException })
            val start = System.nanoTime()
            assertTrue(Socket("127.0.0.1", server.port).use { it.ended() })
            assertTrue("the ninth waited", System.nanoTime() - start < 900_000_000)
            server.close()
            val sender = slow.first()
            var sent = 0
            // A byte at a time, well within any limit on one read.
            while (sent < 50 && runCatching { sender.getOutputStream().write('a'.code) }.isSuccess) { sent++; Thread.sleep(100) }
            assertTrue("still open after $sent bytes", sent < 50)
            assertTrue(slow.drop(1).all { it.ended() })
        }
    }

    @Test
    fun `only web links`() {
        assertNull(PairingServer.parse("link=%5C%5Cserver%5Cshare%5Clist.m3u"))
        assertNull(PairingServer.parse("link=content%3A%2F%2Fx"))
        assertNull(PairingServer.parse("server=host&user=&password=p"))
        assertEquals("http://host/get.php?a=1&b=2", PairingServer.parse("link=http%3A%2F%2Fhost%2Fget.php%3Fa%3D1%26b%3D2")?.link)
    }
}
