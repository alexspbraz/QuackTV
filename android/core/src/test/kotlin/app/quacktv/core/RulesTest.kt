package app.quacktv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {
    @Test fun allowsStreamsAndTypedLocalFiles() {
        for (u in listOf("http://host/live/1.ts", "HTTPS://host/index.m3u8?token=a", "rtsp://host/s", "rtmps://host/app",
            "udp://@239.0.0.1:1234", "rtp://239.0.0.1:5000", "content://docs/1", "file:///storage/emulated/0/a.mkv"))
            assertTrue(u, UrlPolicy.isAllowed(u))
    }

    @Test fun rejectsEverythingElse() {
        for (u in listOf("", "javascript:alert(1)", "javascript://x", "edl://x", "lavfi://t", "-o=/tmp/x", "relative/path.ts", "http://host/a\nb", "://x"))
            assertFalse(u, UrlPolicy.isAllowed(u))
    }

    @Test fun playlistsAreTrustedLessThanTyping() {
        val shared = "file:///storage/emulated/0/a.mkv"
        assertTrue(UrlPolicy.isAllowed(shared, UrlSource.LOCAL_PLAYLIST))
        assertFalse(UrlPolicy.isAllowed(shared, UrlSource.REMOTE_PLAYLIST))
        for (u in listOf("content://x/1", "file:///data/data/x/db", "file:///storage/../data/x", "file:///storage/%2e%2e/data/x"))
            assertFalse(u, UrlPolicy.isAllowed(u, UrlSource.LOCAL_PLAYLIST))
        assertTrue(UrlPolicy.isAllowed("http://host/1.ts", UrlSource.REMOTE_PLAYLIST))
    }
}

class ChannelMatcherTest {
    private val matcher = ChannelMatcher(
        listOf(
            EpgChannel("RTP1.pt", listOf("RTP 1")), EpgChannel("SICNoticias.pt", listOf("SIC Notícias")), EpgChannel("CNN.us", listOf("CNN")),
            EpgChannel("CNN.pt", listOf("CNN")), EpgChannel("Sport1.uk", listOf("Sport 1")), EpgChannel("Sport1Plus1.uk", listOf("Sport 1 +1")),
        ),
    )

    private fun match(name: String, tvgId: String? = null, tvgName: String? = null) = matcher.match(MatchChannel("k", tvgId, tvgName, name))

    @Test fun findsTheGuideChannel() {
        assertEquals("RTP1.pt", match("Anything", "rtp1.PT"))
        assertEquals("RTP1.pt", match("RTP 1 HD"))
        assertEquals("RTP1.pt", match("PT: RTP1 FHD [Geo-blocked]"))
        assertEquals("SICNoticias.pt", match("|PT| SIC Noticias (1080p)"))
        assertEquals("Sport1.uk", match("UK - Sport 1 4K"))
        assertEquals("Sport1Plus1.uk", match("Sport 1 +1"))
        assertEquals("RTP1.pt", match("Canal Um", tvgName = "RTP 1"))
    }

    @Test fun looksOnlyAtTheStartOfAHugeName() {
        assertEquals("RTP1.pt", match("RTP 1" + " ".repeat(600) + "x".repeat(60_000)))
        val began = System.nanoTime()
        assertNull(match("(".repeat(64_000)))
        assertTrue(System.nanoTime() - began < 1_000_000_000)
    }

    @Test fun countryInTheIdPicksBetweenNamesakes() {
        assertEquals("CNN.pt", match("CNN", "CNNInternational.pt"))
        assertEquals("CNN.us", match("CNN", "Other.us"))
        assertNull(match("CNN", "CNN.br")) // better no guide than another country's
    }

    @Test fun leavesUnknownChannelsUnmatched() {
        assertNull(match("Something Else"))
        assertNull(match("HD"))
        assertNull(match("", "unknown.pt"))
    }
}

class RedactorTest {
    @Test fun removesCredentialsWhereverTheyAppear() {
        for (line in listOf(
            "http://alice:hunter2@host:8080/get.php", "http://host/get.php?username=alice&password=hunter2&type=m3u",
            "http://host:8080/live/alice/hunter2/123.ts", "http://host:8080/alice/hunter2/123", "https://host/movie/alice/hunter2/9.mkv",
            "rtsp://alice:hunter2@10.0.0.1/cam", "https://host/hls/index.m3u8?token=hunter2&u=alice", "udp://alice:hunter2@239.0.0.1:1234",
            "Failed to open /live/alice/hunter2/5.ts", "HTTP error 403 for path /series/alice/hunter2/1.mp4",
            "request: password=hunter2&username=alice", "Cookie: session=hunter2; user=alice", "Authorization: Basic hunter2alice",
            "opening 'HTTP://HOST/Live/alice/hunter2/1.TS' now",
            "http://alice:pa/hunter2@host/1.ts", "http://alice:hunter2/x@host/1.ts", "http://alice:hunter2?x@host/1.ts", "http://host/get.php?password=a@hunter2",
        )) {
            val safe = Redactor.redact(line)
            assertFalse(safe, "hunter2" in safe || "alice" in safe)
        }
    }

    @Test fun keepsWhatHelpsDiagnose() {
        assertEquals("Could not open http://host:8080/….ts: timeout", Redactor.redact("Could not open http://host:8080/live/a/b/1.ts: timeout"))
        assertEquals("https://host/….m3u8", Redactor.redact("https://host/x/index.m3u8?token=zz"))
        assertEquals("Imported 946 channels in 0.8 s", Redactor.redact("Imported 946 channels in 0.8 s"))
    }
}

class ReconnectPolicyTest {
    @Test fun aFailingChannelRefreshesItsPlaylistTwiceAtMost() {
        val b = RefreshBudget()
        val m = 60_000L
        assertTrue(b.allow(1, choice = 1, nowMs = 0))
        assertFalse(b.allow(1, 1, 4 * m))
        assertTrue(b.allow(1, 1, 5 * m))
        assertFalse(b.allow(1, 1, 60 * m)) // the same failure never starts over
        assertFalse(b.allow(1, 2, 19 * m)) // another channel: a quarter of an hour after the latest download
        assertTrue(b.allow(1, 2, 20 * m))
        assertTrue(b.allow(1, 2, 25 * m))
        assertFalse(b.allow(1, 2, 84 * m))
        assertTrue(b.allow(1, 2, 85 * m)) // the same channel, an hour later: a new pair
        assertTrue(b.allow(2, 2, 20 * m)) // each playlist has its own
    }

    @Test fun reconnectsStreamsButNotFinishedRecordingsOrLocalFiles() {
        fun applies(u: String, failed: Boolean) = ReconnectPolicy.applies(u, failed)
        assertTrue(applies("http://h/live/1.ts", false))
        assertTrue(applies("udp://@239.0.0.1:1234", false))
        assertTrue(applies("rtsp://h/cam", true))
        assertFalse(applies("http://h/films/a.mp4", false))
        assertFalse(applies("http://h/films/a.mkv?token=1", false))
        assertTrue(applies("http://h/films/a.mp4", true))
        assertFalse(applies("file:///storage/a.ts", true))
        assertFalse(applies("content://x/a.ts", true))
        // What the playlist says goes before the address.
        assertTrue(ReconnectPolicy.applies("http://h/3.flv", false, Kind.LIVE))
        assertFalse(ReconnectPolicy.applies("http://h/1", false, Kind.VOD))
        assertTrue(ReconnectPolicy.applies("http://h/1", true, Kind.VOD))
        assertTrue(ReconnectPolicy.applies("http://h/r", false, Kind.RADIO))
        assertFalse(ReconnectPolicy.applies("http://h/r.mp3", false, Kind.RADIO))
    }

    @Test fun aGivenUpChannelIsTriedLaterForTenMinutes() {
        val p = ReconnectPolicy()
        assertEquals(List(20) { 30_000L } + null, List(21) { p.later() })
        p.reset()
        assertEquals(30_000L, p.later())
        repeat(30) { p.later() }
        // A moment of picture does not start the count again, or a stream that keeps dropping is retried all night.
        p.playing(0)
        p.next(5_000)
        assertEquals(null, p.later())
        // Two stable minutes do.
        p.playing(10_000)
        p.next(130_000)
        assertEquals(30_000L, p.later())
    }

    @Test fun backsOffAndGivesUp() {
        val p = ReconnectPolicy()
        p.playing(0)
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 8000L, null), List(6) { p.next(0) })
    }

    @Test fun aStreamThatKeepsDyingAfterAMinuteIsGivenUp() {
        val p = ReconnectPolicy()
        var now = 0L
        var attempts = 0
        while (attempts < 20) {
            p.playing(now)
            now += 60_000
            if (p.next(now) == null) break
            attempts++
        }
        assertEquals(5, attempts)
    }

    @Test fun aStreamThatNeverOpenedIsTriedOnceMoreAndThenGivenUp() {
        val p = ReconnectPolicy()
        assertEquals(1000L, p.next(0))
        assertEquals(null, p.next(60_000))
        p.playing(0)
        p.reset() // another channel: what played before does not count for it
        assertEquals(1000L, p.next(0))
        assertEquals(null, p.next(0))
    }

    @Test fun aBackupNamesNoPlainFilesAsGuides() {
        assertEquals("https://a/g.xml,x\ncontent://b/1", backupGuides("https://a/g.xml,x\nfile:///data/data/app.quacktv/x\n/etc/hosts\ncontent://b/1"))
        assertEquals("", backupGuides("file:///x"))
    }

    @Test fun batchesEndByCountOrByText() {
        val sizes = sequenceOf("a", "b", "c", "long text", "d").batches(2, text = 5, size = String::length).toList()
        assertEquals(listOf(listOf("a", "b"), listOf("c", "long text"), listOf("d")), sizes)
        assertEquals(emptyList<List<String>>(), emptySequence<String>().batches(2, size = String::length).toList())
    }

    @Test fun aMomentOfBufferingDoesNotRestartTheTwoMinutes() {
        val p = ReconnectPolicy()
        p.playing(0)
        repeat(3) { p.next(0) }
        p.playing(0)
        p.playing(100_000) // back from buffering
        assertEquals(1000L, p.next(130_000))
    }

    @Test fun aRemoteStreamOpensNoLocalFiles() {
        val remote = "http://h/live.m3u8"
        for (local in listOf("file:///data/data/app.quacktv/databases/q.db", "/data/x", "content://contacts/1", "asset:///a", "android.resource://a/1", "rawresource:///1", "FILE:///x"))
            assertFalse(local, UrlPolicy.mayOpen(local, remote))
        for (fine in listOf("https://h/1.ts", "HTTP://h/1.ts", "data:text/plain,x", "rtmp://h/a", remote)) assertTrue(fine, UrlPolicy.mayOpen(fine, remote))
        assertTrue(UrlPolicy.mayOpen("file:///storage/1.ts", "file:///storage/a.m3u8"))
    }

    @Test fun onlyAStreamThatStayedUpEarnsAFreshSet() {
        val p = ReconnectPolicy()
        p.playing(0)
        p.next(0); p.next(0)
        p.playing(0)
        assertEquals(4000L, p.next(5_000))
        p.playing(0)
        assertEquals(1000L, p.next(300_000))
        assertEquals(1, p.attempt)
    }
}
