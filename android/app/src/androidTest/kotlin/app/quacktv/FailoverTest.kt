package app.quacktv

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.quacktv.core.Kind
import app.quacktv.data.ChannelQuery
import app.quacktv.data.Filter
import app.quacktv.data.rowsSql
import app.quacktv.ui.AppViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import kotlin.concurrent.thread

/** Dead channels end to end, against a server inside the test: needs nothing on the computer. */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class FailoverTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as QuackApp
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val root = "http://127.0.0.1:${server.localPort}"
    private val requests = Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var list = ""
    /** Paths under /flaky/ are refused until this is set. */
    @Volatile private var mended = false
    /** How long each playlist download after the first takes. */
    @Volatile private var slow = 0L

    // Five minutes of silence, so a good channel keeps playing.
    private val sound = ByteArrayOutputStream().apply {
        val data = 8000 * 2 * 300
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16).put("data".toByteArray()).putInt(data)
        write(head.array())
        write(ByteArray(data))
    }.toByteArray()

    // /list.m3u is the playlist, paths under /good/ play, everything else is a dead channel.
    private fun serve() = thread(isDaemon = true) {
        while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            thread(isDaemon = true) {
                runCatching {
                    socket.use {
                        val lines = it.getInputStream().bufferedReader()
                        val path = lines.readLine()?.split(' ')?.getOrNull(1) ?: ""
                        while (!lines.readLine().isNullOrEmpty()) Unit
                        requests.add(path)
                        val good = path.startsWith("/good/") || mended && path.startsWith("/flaky/")
                        val body = if (path == "/list.m3u") list.toByteArray() else if (good) sound else null
                        val status = if (body != null) "200 OK" else if (path.startsWith("/flaky/")) "403 Forbidden" else "404 Not Found"
                        val out = it.getOutputStream()
                        out.write("HTTP/1.1 $status\r\nContent-Length: ${body?.size ?: 0}\r\nConnection: close\r\n\r\n".toByteArray())
                        if (path == "/list.m3u" && slow > 0 && requests.count { p -> p == path } > 1) {
                            // A drip, so that no read times out.
                            for (part in body!!.toList().chunked(body.size / 10 + 1)) {
                                Thread.sleep(slow / 10)
                                out.write(part.toByteArray())
                                out.flush()
                            }
                        } else if (body != null) out.write(body)
                        out.flush()
                    }
                }
            }
        }
    }

    private fun list(vararg channels: Pair<String, String>) =
        "#EXTM3U\n" + channels.joinToString("") { (name, path) -> "#EXTINF:-1 group-title=\"G\",$name\n$root$path\n" }

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun waitForPlaying(path: String, seconds: Int) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        var last = ""
        while (true) {
            val state = app.engine.states.value
            val now = "${state.channel?.name} playing=${state.playing} ${state.message.orEmpty()}"
            if (now != last) Log.i("Failover", now).also { last = now }
            if (state.playing && state.channel?.url == root + path) return
            assertTrue("timed out on $now, asked $requests", SystemClock.elapsedRealtime() < end)
            Thread.sleep(100)
        }
    }

    private fun watchFirst(change: () -> Unit, expected: String, seconds: Int = 90, meanwhile: () -> Unit = {}) = runBlocking {
        serve()
        // On screen, or Android 15 refuses audio focus and nothing plays.
        val screen = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        onMain { screen.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        instrumentation.waitForIdleSync()
        // Made after the screen's own, so that this one is told of failures.
        val vm = onMain { AppViewModel(app) }
        val id = app.repository.addPlaylist("failover test", "$root/list.m3u", 0, null)
        try {
            app.repository.refreshPlaylist(id)
            val first = app.repository.dao.channelRows(rowsSql(ChannelQuery(id, kind = Kind.LIVE))).first { it.name == "TVI" }
            change()
            onMain { vm.play(first.id) }
            meanwhile()
            waitForPlaying(expected, seconds)
            // Only the channel that was chosen is history, not the versions tried for it.
            Thread.sleep(500)
            assertEquals(listOf("TVI"), app.repository.dao.channelRows(rowsSql(ChannelQuery(id, Filter.RECENT))).map { it.name })
            Log.i("Failover", "asked $requests")
        } finally {
            onMain {
                app.engine.stop()
                screen.finish()
            }
            app.repository.dao.deletePlaylist(id)
            server.close()
        }
    }

    @Test fun deadChannelMovesToTheVersionThatPlays() {
        list = list("TVI" to "/dead/tvi", "TVI HD" to "/dead/hd", "TVI SD" to "/good/sd", "TVI 24" to "/good/news")
        watchFirst({}, "/good/sd")
        assertTrue("/good/news" !in requests)
        assertEquals(1, requests.count { it == "/list.m3u" })
    }

    @Test fun aKindOfStreamTheAppLacksDoesNotStopIt() {
        list = list("TVI" to "/good/tvi.ism/manifest", "TVI HD" to "/good/hd")
        watchFirst({}, "/good/hd")
    }

    @Test fun allDeadRefreshesTheListAndPlaysTheNewAddress() {
        list = list("TVI" to "/dead/tvi", "TVI HD" to "/dead/hd")
        // The provider moves the channel while the app is failing on the old address.
        watchFirst({ list = list("TVI" to "/good/moved", "TVI HD" to "/dead/hd") }, "/good/moved")
        assertEquals(2, requests.count { it == "/list.m3u" })
    }

    @Test fun aRefreshSlowerThanTheRetriesStillCounts() {
        list = list("TVI" to "/dead/tvi", "TVI HD" to "/dead/hd")
        watchFirst({
            list = list("TVI" to "/good/slow", "TVI HD" to "/dead/hd")
            slow = 45_000
        }, "/good/slow", seconds = 75)
    }

    private fun waitForRetrying() {
        val end = SystemClock.elapsedRealtime() + 60_000
        while (!app.engine.states.value.retrying) {
            assertTrue("never gave up, asked $requests", SystemClock.elapsedRealtime() < end)
            Thread.sleep(100)
        }
    }

    @Test fun aRefusedChannelComesBackByItself() {
        list = list("TVI" to "/flaky/tvi")
        var since = 0L
        watchFirst({}, "/flaky/tvi") {
            // Let the refresh and its new try fail first, so that only the later retry can bring it back.
            val end = SystemClock.elapsedRealtime() + 60_000
            while (requests.count { it == "/list.m3u" } < 2) {
                assertTrue("no refresh, asked $requests", SystemClock.elapsedRealtime() < end)
                Thread.sleep(100)
            }
            Thread.sleep(8_000)
            waitForRetrying()
            mended = true
            since = SystemClock.elapsedRealtime()
        }
        Log.i("Failover", "back after ${(SystemClock.elapsedRealtime() - since) / 1000} s")
        assertTrue(SystemClock.elapsedRealtime() - since in 5_000..45_000)
    }

    @Test fun theChosenChannelIsTriedAgainAfterItsOtherVersionFails() {
        list = list("TVI" to "/flaky/tvi", "TVI HD" to "/dead/hd")
        var since = 0L
        watchFirst({}, "/flaky/tvi") {
            val end = SystemClock.elapsedRealtime() + 60_000
            while (requests.count { it == "/list.m3u" } < 2) {
                assertTrue("no refresh, asked $requests", SystemClock.elapsedRealtime() < end)
                Thread.sleep(100)
            }
            Thread.sleep(15_000)
            waitForRetrying()
            mended = true
            since = SystemClock.elapsedRealtime()
        }
        assertTrue(SystemClock.elapsedRealtime() - since < 45_000)
    }

    /** Takes over five minutes: the second refresh. */
    @Test fun anAddressMendedLaterIsFoundByTheSecondRefresh() {
        list = list("TVI" to "/dead/tvi")
        var since = 0L
        watchFirst({}, "/good/later", seconds = 420) {
            val end = SystemClock.elapsedRealtime() + 60_000
            while (requests.count { it == "/list.m3u" } < 2) {
                assertTrue("no first refresh, asked $requests", SystemClock.elapsedRealtime() < end)
                Thread.sleep(100)
            }
            since = SystemClock.elapsedRealtime()
            Thread.sleep(5_000)
            list = list("TVI" to "/good/later")
        }
        Log.i("Failover", "second refresh after ${(SystemClock.elapsedRealtime() - since) / 1000} s")
        assertEquals(3, requests.count { it == "/list.m3u" })
    }
}
