package app.quacktv

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.quacktv.data.Airing
import app.quacktv.data.AppDb
import app.quacktv.data.Channel
import app.quacktv.data.ChannelQuery
import app.quacktv.data.EpgMap
import app.quacktv.data.GuideResult
import app.quacktv.data.Hidden
import app.quacktv.data.HiddenGroup
import app.quacktv.data.Repository
import app.quacktv.data.rowsSql
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

/** Several guides per playlist, against a small server inside the test: no computer needed. */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class GuideListTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: AppDb
    private lateinit var repo: Repository

    /** Path to body; a missing path is a 404. The body's hash is its ETag. */
    private val pages = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val server = ServerSocket(0)

    @Before fun open() {
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    val path = reader.readLine().split(' ')[1]
                    val headers = generateSequence { reader.readLine().takeIf { it.isNotEmpty() } }.toList()
                    val body = pages[path]?.toByteArray()
                    val tag = "\"${pages[path].hashCode()}\""
                    val status = when {
                        body == null -> "404 Not Found"
                        headers.any { it.equals("If-None-Match: $tag", true) } -> "304 Not Modified"
                        else -> "200 OK"
                    }
                    val send = if (status.startsWith("200")) body!! else ByteArray(0)
                    socket.getOutputStream().run {
                        write("HTTP/1.1 $status\r\nETag: $tag\r\nContent-Length: ${send.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(send)
                        flush()
                    }
                }
            }
        }
        context.deleteDatabase("guides.db")
        db = Room.databaseBuilder(context, AppDb::class.java, "guides.db").build()
        repo = Repository(context, db, (context.applicationContext as QuackApp).http)
    }

    @After fun close() {
        server.close()
        db.close()
        context.deleteDatabase("guides.db")
    }

    private fun address(path: String) = "http://127.0.0.1:${server.localPort}$path"

    private fun guide(title: String, vararg ids: String): String {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)
        val start = Instant.now()
        return "<tv>" + ids.joinToString("") { "<channel id=\"$it\"><display-name>$it</display-name></channel>" } +
            ids.joinToString("") {
                "<programme channel=\"$it\" start=\"${stamp.format(start)}\" stop=\"${stamp.format(start.plusSeconds(3600))}\"><title>$title</title></programme>"
            } + "</tv>"
    }

    private suspend fun titles(id: Long, channel: String) =
        db.dao().schedule(id, channel, 0, Long.MAX_VALUE / 2, 10).map { it.title }

    @Test fun firstGuideWinsAndFailuresKeepData() = runBlocking {
        pages["/1"] = guide("one", "a")
        pages["/2"] = guide("two", "a", "b")
        val id = repo.addPlaylist("t", "content://none/list", 24, "${address("/1")}\n${address("/2")},${address("/missing")}")

        var result = repo.refreshGuide(id)
        assertEquals(listOf("3 (127.0.0.1)"), result.failed)
        assertEquals(listOf("one"), titles(id, "a"))
        assertEquals(listOf("two"), titles(id, "b"))

        // Nothing changed: both answer 304 and keep what they had.
        result = repo.refreshGuide(id)
        assertNull(result.programmes)
        assertEquals(listOf("one"), titles(id, "a"))
        assertEquals(listOf("two"), titles(id, "b"))

        // The first one fails: its previous download stays and still wins.
        val first = pages.remove("/1")!!
        result = repo.refreshGuide(id)
        assertEquals(2, result.failed.size)
        assertEquals(listOf("one"), titles(id, "a"))

        // The first one drops the channel: the second, though unchanged, takes it over.
        pages["/1"] = guide("one", "c")
        repo.refreshGuide(id)
        assertEquals(listOf("two"), titles(id, "a"))
        assertEquals(listOf("one"), titles(id, "c"))

        // And takes it back when it returns.
        pages["/1"] = first
        repo.refreshGuide(id)
        assertEquals(listOf("one"), titles(id, "a"))
        assertEquals(listOf("two"), titles(id, "b"))
        assertEquals(emptyList<String>(), titles(id, "c"))
        assertEquals(listOf("a", "b"), db.dao().guideChannels(id).map { it.xmltvId }.sorted())

        // A guide taken out of the list takes its programmes with it.
        repo.editPlaylist(id, "t", "content://none/list", 24, address("/2"), 12)
        repo.refreshGuide(id)
        assertEquals(listOf("two"), titles(id, "a"))
    }

    @Test fun aGuideWithAnErrorIsUsedUpToItUnlessTheStoredOneHoldsAsMuch() = runBlocking {
        pages["/1"] = guide("cut", "a", "b").removeSuffix("</tv>") + "<broken"
        val id = repo.addPlaylist("t", "content://none/list", 24, address("/1"))
        assertEquals(GuideResult(2, emptyList(), listOf("1 (127.0.0.1)")), repo.refreshGuide(id))
        assertEquals(listOf("cut"), titles(id, "b"))
        // Asked for again without a tag, so a mended one would be read.
        db.query("SELECT COUNT(*) FROM guide_source WHERE etag IS NOT NULL", null).use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }

        pages["/1"] = guide("less", "a").removeSuffix("</tv>") + "<broken"
        assertTrue(runCatching { repo.refreshGuide(id) }.isFailure)
        assertEquals(listOf("cut"), titles(id, "a"))
    }

    /** Public guides cover far more channels than a playlist has: each of their programmes used to read every channel. */
    @Test fun searchIsQuickWhenMostGuideChannelsAreNotInThePlaylist() = runBlocking {
        val dao = db.dao()
        val id = repo.addPlaylist("t", "content://none/list", 24, null)
        val now = System.currentTimeMillis() / 1000
        dao.insertChannels(List(20_000) {
            Channel(playlistId = id, key = "k$it", name = "c$it", search = "c$it", grp = "g${it % 2}", url = "http://h/$it", tvgId = null, tvgName = null,
                logo = null, number = it, shift = 0.0, userAgent = null, referrer = null, headers = null)
        })
        // The programmes of the other 4,900 guide channels come first, so all of them are looked at.
        // Two channels share guide channel 0; the first one is hidden.
        dao.insertMaps(List(100) { EpgMap(id, "k$it", "x$it", false) } + EpgMap(id, "k500", "x0", false))
        dao.insert(Hidden(id, "k0"))
        dao.insertAirings(List(5_000) {
            Airing(playlistId = id, channel = "x$it", start = if (it < 100) now + it else now - 1, stop = now + 9_000, title = "crime $it", search = "crime $it", subTitle = null,
                description = null, category = null, episode = null)
        })
        val start = System.nanoTime()
        val hits = repo.searchGuide(id, "crime")
        assertEquals(hits[0].start + 7200, repo.searchGuide(id, "crime", 2)[0].start)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(listOf("c500") + List(99) { "c${it + 1}" }, hits.map { it.channelName })
        assertTrue("took $ms ms", ms < 2_000) // tens of seconds when every channel is read
        dao.insert(HiddenGroup(id, "g1"))
        assertEquals(listOf("c500") + List(49) { "c${it * 2 + 2}" }, repo.searchGuide(id, "crime").map { it.channelName })
    }

    /** What "Continue watching" and "Resume last channel at start" play. */
    @Test fun theLastChannelIsStillFoundAfterARefresh() = runBlocking {
        pages["/list"] = "#EXTM3U\n#EXTINF:-1,one\nhttp://h/1\n#EXTINF:-1,two\nhttp://h/2\n"
        val id = repo.addPlaylist("t", address("/list"), 24, null)
        repo.refreshPlaylist(id)
        val dao = db.dao()
        assertNull(dao.lastWatched().first())
        val rows = dao.channelRows(rowsSql(ChannelQuery(id)))
        rows.reversed().forEach { dao.addHistory(id, it.key) }
        assertEquals(rows[0].id, dao.lastWatched().first())

        repo.refreshPlaylist(id)

        val now = dao.lastWatched().first()!!
        assertNotEquals(rows[0].id, now)
        assertEquals("one", dao.channel(now)?.name)
    }

    @Test fun failsOnlyWhenEveryGuideFails() = runBlocking {
        pages["/1"] = guide("one", "a")
        val id = repo.addPlaylist("t", "content://none/list", 24, address("/1"))
        repo.refreshGuide(id)
        pages.clear()
        val error = runCatching { repo.refreshGuide(id, force = true) }.exceptionOrNull()
        assertEquals(tr("The server answered with error %s.", 404), error?.message)
        repo.editPlaylist(id, "t", "content://none/list", 24, "${address("/1")}\n${address("/2")}", 12)
        val both = runCatching { repo.refreshGuide(id) }.exceptionOrNull()
        assertEquals(tr("Guides not loaded: %s", "1 (127.0.0.1), 2 (127.0.0.1)"), both?.message)
        assertEquals(listOf("one"), titles(id, "a"))
    }
}
