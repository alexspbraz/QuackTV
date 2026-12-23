// "Add from phone": a short-lived web page on the home network that takes one playlist or login.
// The same rules as the desktop app (PhonePairing).
package app.quacktv.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** What the phone sent: either [link], or [server], [user] and [password]. */
data class Paired(val link: String = "", val server: String = "", val user: String = "", val password: String = "", val name: String = "")

/**
 * [text] translates the page. [received] is called once, from a background thread.
 * Only whoever has the code in the address can send, and it stops listening after one playlist, or after too many wrong
 * codes: then [stopped] is called, also from a background thread. [limitMs] is for a whole request. [language] is the
 * tag of the page's text.
 */
class PairingServer(
    private val text: (String) -> String, private val stopped: () -> Unit = {}, private val limitMs: Long = 10_000,
    private val language: String = "en", private val received: (Paired) -> Unit,
) : Closeable {
    val code: String = SecureRandom().let { random -> String(CharArray(6) { LETTERS[random.nextInt(LETTERS.length)] }) }
    private val socket = ServerSocket(0)
    val port: Int get() = socket.localPort

    private val done = AtomicBoolean()
    private val wrong = AtomicInteger()
    // Eight at once and none waiting: a ninth is turned away.
    private val workers = ThreadPoolExecutor(0, 8, 10, TimeUnit.SECONDS, SynchronousQueue()) { Thread(it, "pairing").apply { isDaemon = true } }
    private val limits = ScheduledThreadPoolExecutor(1) { Thread(it, "pairing-limit").apply { isDaemon = true } }

    init {
        thread(isDaemon = true, name = "pairing-accept") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                // Browsers open spare connections and leave them silent: each gets its own thread and a time limit.
                runCatching { workers.execute { runCatching { client.use(::answerInTime) } } }.onFailure { client.close() }
            }
        }
    }

    override fun close() {
        runCatching { socket.close() }
        workers.shutdown()
        limits.shutdown() // the limits already running still end their connections
    }

    /** A socket's own timeout starts again with every byte, so a slow sender would never meet it. */
    private fun answerInTime(client: Socket) {
        val limit = limits.schedule({ runCatching { client.close() } }, limitMs, TimeUnit.MILLISECONDS)
        try { answer(client) } finally { limit.cancel(false) }
    }

    private fun answer(client: Socket) {
        val input = client.getInputStream()
        val head = head(input) ?: return
        val request = head.first().split(' ')
        if (request.size < 2) return
        if (request[1] != "/$code") {
            // A wrong guess at the code; browsers also ask for an icon.
            if (request[1] != "/favicon.ico" && wrong.incrementAndGet() >= MAX_WRONG) {
                close()
                stopped()
            }
            return reply(client, "404 Not Found", gone())
        }
        if (done.get()) return reply(client, "410 Gone", gone())
        if (request[0] == "GET") return reply(client, "200 OK", form())
        if (request[0] != "POST") return reply(client, "405 Method Not Allowed", "")

        val length = head.firstOrNull { it.startsWith("content-length:", true) }?.substringAfter(':')?.trim()?.toIntOrNull()
        if (length == null || length !in 1..MAX_BODY) return reply(client, "413 Content Too Large", "")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) return
            read += n
        }
        val sent = String(body, Charsets.UTF_8)
        val paired = parse(sent)
            ?: return reply(client, "200 OK", form(text(WANTED), values(sent)))
        if (!done.compareAndSet(false, true)) return reply(client, "410 Gone", gone())
        reply(client, "200 OK", page("<p>${escape(text("Sent. Look at the screen with QuackTV."))}</p>"))
        close()
        received(paired)
    }

    /** The request line and headers, or null if there are too many of them or the connection ends first. */
    private fun head(input: InputStream): List<String>? {
        val bytes = ByteArrayOutputStream()
        var newlines = 0
        while (newlines < 2) {
            val b = input.read()
            if (b < 0 || bytes.size() >= MAX_HEAD) return null
            bytes.write(b)
            if (b == '\n'.code) newlines++ else if (b != '\r'.code) newlines = 0
        }
        return bytes.toString("ISO-8859-1").trim().lines()
    }

    private fun reply(client: Socket, status: String, html: String) {
        val body = html.toByteArray()
        val head = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n" +
            "Content-Security-Policy: frame-ancestors 'none'\r\nConnection: close\r\n\r\n"
        client.getOutputStream().run { write(head.toByteArray()); write(body); flush() }
    }

    private fun page(content: String) =
        "<!doctype html><html lang=\"${escape(language)}\"><meta charset=utf-8><meta name=viewport content=\"width=device-width,initial-scale=1\"><meta name=theme-color content=#101114><title>QuackTV</title>" +
            "<style>html{background:#101114;color:#F2F3F5;color-scheme:dark}body{font:17px/1.45 system-ui,sans-serif;max-width:30em;margin:auto;padding:1em}h1{font-size:1.3em;margin:.4em 0 .8em}p,fieldset,form>label{margin:0 0 1em;padding:1em;border:0;border-radius:12px;background:#1A1C21}fieldset{min-width:0}legend{float:left;padding:0;margin-bottom:.8em;font-weight:600}label{display:block;clear:both;color:#A0A5B1}label+label{margin-top:1em}input,button{font:inherit;box-sizing:border-box;width:100%;min-height:3em;border-radius:8px}input{margin-top:.3em;padding:.6em .8em;background:#101114;color:#F2F3F5;border:1px solid #757B88}button{border:0;background:#FFC83D;color:#101114;font-weight:600;cursor:pointer}:focus-visible{outline:3px solid #FFC83D;outline-offset:2px}[role=alert]{color:#FF8A80}</style>" +
            "<h1>QuackTV</h1>$content"

    private fun gone() = page("<p role=alert>${escape(text("Code expired or wrong. Look at the screen with QuackTV."))}</p>")

    /** [sent] fills the fields again after a mistake, but nothing that can hold a password goes back over the network. */
    private fun form(problem: String = "", sent: Map<String, String> = emptyMap()): String {
        fun field(name: String, label: String, type: String = "text", mode: String = "text", value: String = "", more: String = "") =
            "<label>${escape(text(label))}<input name=$name type=$type value=\"${escape(value)}\"$more inputmode=$mode autocapitalize=none autocorrect=off autocomplete=off spellcheck=false></label>"
        // A pasted link can hold the login.
        val server = sent["server"].orEmpty().substringBefore('?').takeIf { '@' !in it }.orEmpty()
        return page(
            (if (problem.isEmpty()) "" else "<p role=alert>${escape(problem)}</p>") +
                // The browser checks the link before sending, so a mistake in it does not lose it.
                "<form method=post>" + field("link", "M3U address", "url", "url", more = " pattern=\"[Hh][Tt][Tt][Pp][Ss]?://\\S+\" title=\"${escape(text(WANTED))}\"") +
                "<fieldset><legend>${escape(text("Or an Xtream login:"))}</legend>" +
                field("server", "Server address", mode = "url", value = server) + field("user", "Username", value = sent["user"].orEmpty()) + field("password", "Password", "password") + "</fieldset>" +
                field("name", "Name (optional)", value = sent["name"].orEmpty()) + "<button>${escape(text("Send"))}</button></form>",
        )
    }

    companion object {
        private const val LETTERS = "abcdefghjkmnpqrstuvwxyz23456789" // none that are read as another
        private const val MAX_HEAD = 8192
        private const val MAX_BODY = 16384
        private const val MAX_WRONG = 20
        private const val WANTED = "Enter an http(s) link, or the server, username and password."

        private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        private fun values(body: String) = body.split('&').filter { '=' in it }.associate {
            it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrDefault("")
        }

        /** Only web addresses: nothing sent over the network may name a file on this device. */
        fun parse(body: String): Paired? {
            val values = values(body)
            val name = values["name"].orEmpty().trim()
            val link = values["link"].orEmpty().trim()
            if (link.isNotEmpty()) {
                val web = (link.startsWith("http://", true) || link.startsWith("https://", true)) && link.none { it.isWhitespace() || it.isISOControl() }
                return if (web) Paired(link = link, name = name) else null
            }
            val server = values["server"].orEmpty().trim()
            val user = values["user"].orEmpty().trim()
            val password = values["password"].orEmpty()
            return if (XtreamAccount.from(server, user, password) == null) null else Paired(server = server, user = user, password = password, name = name)
        }

        /** This device's address on the home network, or null. Not a VPN, and not mobile data. */
        fun localAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
                .filterNot { n -> listOf("tun", "tap", "ppp", "rmnet", "ccmni", "dummy", "docker", "veth").any { n.name.startsWith(it) } }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.asSequence() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
    }
}
