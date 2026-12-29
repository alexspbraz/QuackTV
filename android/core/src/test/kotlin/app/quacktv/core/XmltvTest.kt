package app.quacktv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPOutputStream

class XmltvTest {
    private val sample = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tv SYSTEM "xmltv.dtd">
        <tv>
          <channel id="RTP1.pt"><display-name>RTP 1</display-name><display-name>RTP Um</display-name><icon src="http://i/1.png"/></channel>
          <programme start="20261128203000 +0100" stop="20261128213000 +0100" channel="RTP1.pt">
            <title lang="pt">Jornal</title><sub-title>Edição</sub-title><desc>Notícias do dia.</desc>
            <category>News</category><episode-num system="onscreen">S1E2</episode-num>
          </programme>
          <programme start="202611282130" channel="RTP1.pt"><title>No offset, no stop</title></programme>
          <programme start="garbage" channel="RTP1.pt"><title>Bad time</title></programme>
          <programme start="20261128220000 +0000" channel="RTP1.pt"></programme>
        </tv>
    """.trimIndent()

    private fun read(bytes: ByteArray, max: Long = Long.MAX_VALUE) = Xmltv.read(bytes.inputStream(), max).toList()
    private fun gzip(text: String) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()
    private fun utc(y: Int, mo: Int, d: Int, h: Int, m: Int) = LocalDateTime.of(y, mo, d, h, m).toEpochSecond(ZoneOffset.UTC)

    @Test fun nestingHasALimit() {
        val deep = "<a>".repeat(100)
        for (text in listOf("<tv>$deep", "<tv><programme channel=\"a\" start=\"20261128203000\">$deep", "<tv><channel id=\"a\">$deep"))
            assertEquals("The guide is too large.", assertThrows(GuideException::class.java) { read(text.toByteArray()) }.message)
        // Many side by side are no problem.
        assertEquals(emptyList<EpgItem>(), read("<tv>${"<a><b/></a>".repeat(1000)}</tv>".toByteArray()))
    }

    @Test fun anErrorKeepsWhatCameBeforeIt() {
        fun programmes(n: Int) = "<programme channel=\"a\" start=\"20261128203000\"><title>T</title></programme>".repeat(n)
        for (end in listOf("<broken", "<a></b></tv>", "", "<programme channel=\"a\" start=\"20261128203000\"><title>T")) {
            var error: Exception? = null
            // Three to a batch: the last, unfinished one must not be lost with the error.
            val batches = Xmltv.readUntilError("<tv>${programmes(4)}$end".byteInputStream()) { error = it }.batches(3, size = EpgItem::textLength).toList()
            assertEquals(end, listOf(3, 1), batches.map { it.size })
            assertTrue(end, error != null)
        }
        fun fine(text: String) = Xmltv.readUntilError(text.byteInputStream()) { throw AssertionError(it) }.toList()
        assertEquals(4, fine("<tv>${programmes(4)}</tv>\n").size)
        // A limit is no slip of the pen: nothing of such a file is used.
        assertThrows(GuideException::class.java) { fine("<tv>${programmes(4)}${"<a>".repeat(100)}") }
        assertThrows(GuideException::class.java) { fine("<html/>") }
    }

    @Test fun readsPlainAndGzippedFiles() {
        for (bytes in listOf(sample.toByteArray(), gzip(sample))) {
            val items = read(bytes)
            assertEquals(EpgChannel("RTP1.pt", listOf("RTP 1", "RTP Um"), "http://i/1.png"), items.filterIsInstance<EpgChannel>().single())
            val p = items.filterIsInstance<Programme>()
            assertEquals(2, p.size)
            assertEquals(
                Programme("RTP1.pt", utc(2026, 11, 28, 19, 30), utc(2026, 11, 28, 20, 30), "Jornal", "Edição", "Notícias do dia.", "News", "S1E2"),
                p[0],
            )
            assertEquals(utc(2026, 11, 28, 21, 30) to 0L, p[1].start to p[1].stop)
        }
    }

    // Either side of the 2026-10-25 clock change in Europe: the offset in the file decides.
    @Test fun convertsTimesToUtc() {
        assertEquals(utc(2026, 10, 24, 23, 30), Xmltv.parseTime("20261025003000 +0100"))
        assertEquals(utc(2026, 10, 25, 0, 30), Xmltv.parseTime("20261025013000 +0100"))
        assertEquals(utc(2026, 10, 25, 1, 30), Xmltv.parseTime("20261025013000 +0000"))
        assertEquals(utc(2026, 11, 28, 15, 30), Xmltv.parseTime("20261128120000 -0330"))
        assertEquals(utc(2026, 11, 28, 12, 0), Xmltv.parseTime("20261128120000 Z"))
        assertEquals(utc(2026, 11, 28, 12, 0), Xmltv.parseTime("20261128120000"))
        for (bad in listOf("", "2026", "20261399120000", "20261128120000 +99", "19691231235959", "21000101000000", "99991231235959"))
            assertNull(bad, Xmltv.parseTime(bad))
    }

    @Test fun showsEpisodeNumbersTheWayPeopleWriteThem() {
        mapOf(
            "<episode-num system=\"xmltv_ns\">6.5.0/1</episode-num>" to "S7 E6",
            "<episode-num system=\"xmltv_ns\">.12.</episode-num>" to "E13",
            "<episode-num system=\"xmltv_ns\">1/3 . 0/10 .</episode-num>" to "S2 E1",
            "<episode-num system=\"xmltv_ns\">..</episode-num>" to null,
            "<episode-num system=\"dd_progid\">EP012345.0001</episode-num>" to null,
            "<episode-num system=\"xmltv_ns\">0.0.</episode-num><episode-num system=\"onscreen\">Ep. 7</episode-num>" to "Ep. 7",
        ).forEach { (elements, expected) ->
            val xml = "<tv><programme channel=\"a\" start=\"20261128120000\"><title>t</title>$elements</programme></tv>"
            assertEquals(expected, (read(xml.toByteArray()).single() as Programme).episode)
        }
    }

    private fun xz(text: String) =
        ByteArrayOutputStream().also { o -> XZOutputStream(o, LZMA2Options()).use { it.write(text.toByteArray()) } }.toByteArray()

    // Told apart by the first bytes, like gzip.
    @Test fun readsTheStrongestXzPreset() {
        val o = ByteArrayOutputStream()
        // The dictionary of "xz -9" without its compressor, which the test's heap cannot hold.
        val strongest = LZMA2Options(9).apply { mode = LZMA2Options.MODE_UNCOMPRESSED }
        XZOutputStream(o, strongest).use { it.write(sample.toByteArray()) }
        assertEquals(read(sample.toByteArray()), read(o.toByteArray()))
    }

    @Test fun readsXzFiles() = assertEquals(read(sample.toByteArray()), read(xz(sample)))

    @Test fun aCutOffXzFileFails() {
        val broken = xz(sample).let { it.copyOf(it.size / 2) }
        assertThrows(Exception::class.java) { read(broken) }
    }

    @Test fun externalEntitiesAreNeverResolved() {
        val secret = File.createTempFile("quacktv", ".txt").apply { writeText("TOPSECRET"); deleteOnExit() }
        val xml = "<!DOCTYPE tv [<!ENTITY x SYSTEM \"${secret.toURI()}\">]><tv><channel id=\"a\"><display-name>&x;</display-name></channel></tv>"
        val names = runCatching { read(xml.toByteArray()).filterIsInstance<EpgChannel>().flatMap { it.names } }.getOrDefault(emptyList())
        assertFalse(names.any { "TOPSECRET" in it })
    }

    @Test fun stopsAtTheSizeLimitEvenWhenCompressed() {
        val error = assertThrows(Exception::class.java) { read(gzip("<tv>" + " ".repeat(2_000_000) + "</tv>"), max = 100_000) }
        assertTrue(error.toString(), "too large" in error.toString())
        val packed = assertThrows(Exception::class.java) { read(xz("<tv>" + " ".repeat(2_000_000) + "</tv>"), max = 100_000) }
        assertTrue(packed.toString(), "too large" in packed.toString())
    }

    @Test fun longTextIsCutAndLongIdsAreDropped() {
        val long = "x".repeat(100_000)
        val start = "start=\"20261128120000\""
        val items = read(
            ("<tv><channel id=\"$long\"><display-name>a</display-name></channel><programme channel=\"$long\" $start><title>a</title></programme>" +
                "<programme channel=\"a\" $start><title>$long</title><desc>$long&amp;$long</desc></programme></tv>").toByteArray(),
        )
        val p = items.single() as Programme
        assertEquals(8192 to 8192, p.title.length to p.description!!.length)
    }

    @Test fun aChannelHasAFewShortNames() {
        val names = (1..20).joinToString("") { "<display-name>$it${"x".repeat(5_000)}</display-name>" }
        val channel = read("<tv><channel id=\"a\">$names</channel></tv>".toByteArray()).single() as EpgChannel
        assertEquals(List(8) { 500 }, channel.names.map { it.length })
    }

    @Test fun channelsPastTheLimitsAreLeftOut() {
        fun programme(id: String) = "<programme channel=\"$id\" start=\"20261128120000\"><title>t</title></programme>"
        val guide = "<tv>" + "abc".map { "<channel id=\"$it\"><display-name>name</display-name></channel>" }.joinToString("") +
            "abcd".map { programme("$it") }.joinToString("") + "</tv>"
        fun ids(channels: Int, text: Int) = Xmltv.read(guide.toByteArray().inputStream(), maxChannels = channels, maxChannelText = text)
            .joinToString("") { if (it is EpgChannel) it.id else (it as Programme).channel.uppercase() }
        assertEquals("abcABCD", ids(10, 1000))
        assertEquals("abAB", ids(2, 1000))
        assertEquals("abABC", ids(10, 11)) // room for two names, then one bare id
    }

    @Test fun oneHugeElementStopsTheImport() {
        fun guide(size: Int) = gzip("<tv><programme channel=\"a\" start=\"20261128120000\"><title>" + "x".repeat(size) + "</title></programme></tv>")
        assertEquals(1, read(guide(1_000_000)).size)
        val error = assertThrows(Exception::class.java) { read(guide(20_000_000)) }
        assertTrue(error.toString(), "too large" in error.toString())
        // Many ordinary elements may add up to more.
        val many = "<tv>" + "<channel id=\"a\"><display-name>${"x".repeat(1_000_000)}</display-name></channel>".repeat(20) + "</tv>"
        assertEquals(20, read(gzip(many)).size)
    }

    @Test fun refusesThingsThatAreNotAGuide() {
        for (text in listOf("<html><body>nope</body></html>", "#EXTM3U")) assertThrows(Exception::class.java) { read(text.toByteArray()) }
    }
}
