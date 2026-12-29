package app.quacktv.core

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream

sealed interface EpgItem {
    /** Roughly what it takes in memory. */
    fun textLength(): Int
}

data class EpgChannel(val id: String, val names: List<String>, val icon: String? = null) : EpgItem {
    override fun textLength() = id.length + names.sumOf { it.length } + (icon?.length ?: 0)
}

/** Times are UTC Unix seconds. Stop is 0 when the file gives none. */
data class Programme(
    val channel: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val subTitle: String? = null,
    val description: String? = null,
    val category: String? = null,
    val episode: String? = null,
) : EpgItem {
    override fun textLength() = listOf(channel, title, subTitle, description, category, episode).sumOf { it?.length ?: 0 }
}

open class GuideException(message: String) : IOException(message)

/** The file ends in the middle. */
private class CutOffException : GuideException("The guide is cut off.")

/** Streams an XMLTV file (plain, gzip or xz) one element at a time. The file is untrusted. */
object Xmltv {
    private const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    private const val MAX_TEXT = 8 * 1024
    // The parser holds a whole text or attribute in memory before it can be cut to MAX_TEXT.
    private const val MAX_ELEMENT = 16L * 1024 * 1024
    // The parser keeps an entry for every open element, whatever its name. A real guide nests three deep.
    private const val MAX_DEPTH = 64
    private const val MAX_NAMES = 8
    private const val MAX_NAME = 500
    // Every guide channel is in memory at once while they are matched. A small compressed file can hold any number.
    private const val MAX_CHANNELS = 100_000
    private const val MAX_CHANNEL_TEXT = 8 * 1024 * 1024
    // 1970 to 2100: anything else is a mistake or an attack.
    private val sensible = 0 until 4_102_444_800
    // A file asking for more is refused rather than risking a small device.
    private const val XZ_MEMORY_KIB = 80 * 1024 // "xz -9" asks for a little over 64 MiB

    /** Channels and programmes in file order; channels past the limits are left out. Lazy: consume it once, while the stream is open. */
    fun read(
        input: InputStream, maxBytes: Long = MAX_BYTES, maxChannels: Int = MAX_CHANNELS, maxChannelText: Int = MAX_CHANNEL_TEXT,
    ): Sequence<EpgItem> = sequence {
        // DOCDECL processing stays off (the default), so no DTD or external entity is ever read.
        val xml = XmlPullParserFactory.newInstance().newPullParser()
        val limited = Limited(decompress(input), maxBytes)
        xml.setInput(limited, null)
        var event = xml.next()
        while (event != XmlPullParser.START_TAG && event != XmlPullParser.END_DOCUMENT) event = xml.next()
        if (event != XmlPullParser.START_TAG || xml.name != "tv") throw GuideException("This is not an XMLTV guide.")

        val ids = HashSet<String>()
        var room = maxChannelText
        // Whether there is room for a channel, whichever kind of item names it first.
        fun fits(id: String, more: Int): Boolean {
            val size = more + if (id in ids) 0 else id.length
            if (size > room || (id !in ids && ids.size >= maxChannels)) return false
            room -= size
            ids.add(id)
            return true
        }

        while (true) {
            limited.startElement()
            if (xml.next() == XmlPullParser.END_DOCUMENT) {
                if (xml.depth > 0) throw CutOffException()
                break
            }
            if (xml.eventType != XmlPullParser.START_TAG) continue
            checkDepth(xml)
            val item = when (xml.name) {
                "channel" -> channel(xml)?.takeIf { c -> fits(c.id, c.names.sumOf { it.length }) }
                "programme" -> programme(xml)?.takeIf { fits(it.channel, 0) }
                else -> null
            }
            if (item != null) yield(item)
        }
    }

    /** As [read], but an error in the XML, or a file cut off, ends the items and is given to [broken]. Limits still throw. */
    fun readUntilError(input: InputStream, broken: (Exception) -> Unit): Sequence<EpgItem> = sequence {
        try {
            for (item in read(input)) yield(item) // yieldAll would not throw in here
        } catch (e: XmlPullParserException) {
            broken(e)
        } catch (e: CutOffException) {
            broken(e)
        }
    }

    private fun checkDepth(xml: XmlPullParser) {
        if (xml.depth > MAX_DEPTH) throw GuideException("The guide is too large.")
    }

    private class Child(val name: String, val text: String, val system: String?, val src: String?)

    /** The direct children of the current element; leaves the parser on its end tag. */
    private fun children(xml: XmlPullParser): List<Child> {
        val depth = xml.depth
        val result = ArrayList<Child>(8)
        var name = ""
        var system: String? = null
        var src: String? = null
        val text = StringBuilder()
        while (true) {
            when (xml.next()) {
                XmlPullParser.START_TAG -> {
                    checkDepth(xml)
                    if (xml.depth == depth + 1) {
                        name = xml.name
                        system = xml.getAttributeValue(null, "system")
                        src = xml.getAttributeValue(null, "src")
                        text.setLength(0)
                    }
                }
                XmlPullParser.TEXT -> if (xml.depth > depth && text.length < MAX_TEXT) text.append(xml.text.take(MAX_TEXT - text.length))
                XmlPullParser.END_TAG -> {
                    if (xml.depth == depth) return result
                    if (xml.depth == depth + 1 && result.size < 64) result.add(Child(name, text.toString().trim(), system, src))
                }
                XmlPullParser.END_DOCUMENT -> throw CutOffException()
            }
        }
    }

    private fun channel(xml: XmlPullParser): EpgChannel? {
        val id = xml.getAttributeValue(null, "id")
        val children = children(xml)
        if (id.isNullOrBlank() || id.length > MAX_TEXT) return null
        return EpgChannel(
            id,
            children.filter { it.name == "display-name" && it.text.isNotEmpty() }.take(MAX_NAMES).map { it.text.take(MAX_NAME) },
            children.firstOrNull { it.name == "icon" }?.src?.takeIf { it.length <= MAX_TEXT },
        )
    }

    private fun programme(xml: XmlPullParser): Programme? {
        val channel = xml.getAttributeValue(null, "channel")
        val start = parseTime(xml.getAttributeValue(null, "start"))
        var stop = parseTime(xml.getAttributeValue(null, "stop")) ?: 0
        val children = children(xml)
        fun text(name: String) = children.firstOrNull { it.name == name }?.text?.takeIf { it.isNotEmpty() }
        val title = text("title")
        if (channel.isNullOrBlank() || channel.length > MAX_TEXT || title == null || start == null) return null
        if (stop <= start) stop = 0
        return Programme(channel, start, stop, title, text("sub-title"), text("desc"), text("category"), episode(children))
    }

    private fun episode(children: List<Child>): String? {
        val numbers = children.filter { it.name == "episode-num" }
        numbers.firstOrNull { it.system == "onscreen" }?.text?.takeIf { it.isNotEmpty() }?.let { return it }
        val parts = numbers.firstOrNull { it.system == "xmltv_ns" }?.text?.split('.') ?: return null
        fun number(index: Int, prefix: String): String? {
            val digits = parts.getOrNull(index)?.substringBefore('/')?.trim() ?: return null
            if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return null
            val n = digits.toIntOrNull() ?: return null
            return if (n < 100_000) "$prefix${n + 1}" else null
        }
        return listOfNotNull(number(0, "S"), number(1, "E")).joinToString(" ").ifEmpty { null }
    }

    /** "20261128203000 +0100". Seconds and offset are optional; no offset means UTC. Null outside 1970 to 2100. */
    fun parseTime(value: String?): Long? {
        val text = value?.trim() ?: return null
        var digits = 0
        while (digits < text.length && digits < 14 && text[digits] in '0'..'9') digits++
        if (digits < 12 || digits % 2 != 0) return null
        val d = text.substring(0, digits).padEnd(14, '0')
        fun field(from: Int, to: Int) = d.substring(from, to).toInt()
        val time = try {
            LocalDateTime.of(field(0, 4), field(4, 6), field(6, 8), field(8, 10), field(10, 12), field(12, 14))
        } catch (_: DateTimeException) {
            return null
        }

        var offset = 0L
        var zone = text.substring(digits).trim()
        if (zone.isNotEmpty() && zone !in listOf("Z", "UTC", "GMT")) {
            zone = zone.replace(":", "")
            if (zone.length != 5 || zone[0] !in "+-" || !zone.substring(1).all { it in '0'..'9' }) return null
            val hhmm = zone.substring(1).toInt()
            offset = (hhmm / 100) * 3600L + (hhmm % 100) * 60L
            if (offset > 14 * 3600) return null
            if (zone[0] == '-') offset = -offset
        }
        return (time.toEpochSecond(ZoneOffset.UTC) - offset).takeIf { it in sensible }
    }

    // By content, not by file name: guides are often served as .xml while being gzipped, or the reverse.
    private fun decompress(input: InputStream): InputStream {
        val stream = BufferedInputStream(input, 64 * 1024)
        stream.mark(6)
        val magic = ByteArray(6)
        var read = 0
        while (read < 6) {
            val n = stream.read(magic, read, 6 - read)
            if (n < 0) break
            read += n
        }
        stream.reset()
        if (read >= 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte()) return GZIPInputStream(stream, 64 * 1024)
        if (read >= 6 && magic.contentEquals(byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0))) return XZInputStream(stream, XZ_MEMORY_KIB)
        return stream
    }

    /** Fails once more than the limit has been read, in all or for one element, which also stops decompression bombs. */
    private class Limited(inner: InputStream, private val limit: Long) : FilterInputStream(inner) {
        private var total = 0L
        private var mark = 0L
        fun startElement() { mark = total }
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it) }
        private fun count(n: Int) {
            total += n
            if (total > limit || total - mark > MAX_ELEMENT) throw GuideException("The guide is too large.")
        }
    }
}
