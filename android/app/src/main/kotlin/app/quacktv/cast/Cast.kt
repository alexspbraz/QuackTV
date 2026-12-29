package app.quacktv.cast

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import app.quacktv.core.CastRequest
import app.quacktv.core.Chromecast
import app.quacktv.core.TvLink
import app.quacktv.data.Vault
import org.json.JSONObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.UUID
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** A TV found on the network: another QuackTV, or anything with Google Cast built in. */
data class CastDevice(val name: String, val host: InetAddress, val port: Int, val google: Boolean, val screen: Boolean = true, val id: String? = null) {
    /** What a typed code is kept under: two TVs of one model may swap names. */
    val key get() = id ?: name
}

/** The codes: this TV's own, and the ones typed for other TVs. Sealed, and in neither backups nor the log. */
class CastCodes(context: Context) {
    private val store = context.getSharedPreferences("cast", Context.MODE_PRIVATE)

    // The screen and the listener ask at the same moment: they must get one code, not each make their own.
    @Synchronized
    fun own(): String = Vault.open(store.getString("own", null)).ifEmpty { TvLink.newCode().also { store.edit().putString("own", Vault.seal(it)).apply() } }
    fun of(tv: String): String? = Vault.open(store.getString("tv:$tv", null)).ifEmpty { null }
    fun keep(tv: String, code: String?) = store.edit().putString("tv:$tv", code?.let(Vault::seal)).apply()
    /** A new code next time, so phones paired before must type it again. */
    fun forgetOwn() = store.edit().remove("own").apply()
    /** This TV's name for itself, whatever the network calls it. */
    fun id(): String = store.getString("id", null) ?: UUID.randomUUID().toString().also { store.edit().putString("id", it).apply() }
    var port: Int
        get() = store.getInt("port", 0)
        set(value) = store.edit().putInt("port", value).apply()

    /** What plays on a TV, so Stop is still there after Android has ended the app. Forgotten after six hours. */
    fun keepOn(device: CastDevice?, name: String) {
        val value = device?.let {
            JSONObject().put("tv", it.name).put("host", it.host.hostAddress).put("port", it.port).put("google", it.google)
                .putOpt("id", it.id).put("name", name).put("at", System.currentTimeMillis()).toString()
        }
        store.edit().putString("on", value?.let(Vault::seal)).apply()
    }

    fun on(): Pair<CastDevice, String>? = runCatching {
        val o = JSONObject(Vault.open(store.getString("on", null)))
        if (System.currentTimeMillis() - o.getLong("at") > 6 * 3_600_000) return null
        CastDevice(
            o.getString("tv"), InetAddress.getByName(o.getString("host")), o.getInt("port"), o.getBoolean("google"),
            id = o.optString("id").ifEmpty { null },
        ) to o.getString("name")
    }.getOrNull()
}

private fun nsd(context: Context) = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

/** Every TV found so far, growing as they answer, for as long as it is collected. */
fun discover(context: Context): Flow<List<CastDevice>> = channelFlow {
    val manager = nsd(context)
    val seen = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    val listeners = listOf(TvLink.SERVICE, Chromecast.SERVICE).map { type ->
        object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { seen.trySend(info) }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {}
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
        }.also { manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, it) }
    }
    launch {
        val found = LinkedHashMap<String, CastDevice>()
        // Older Android resolves one service at a time.
        for (info in seen) {
            val device = resolve(manager, info) ?: delay(1_000).let { resolve(manager, info) } ?: continue
            found["${device.google} ${device.name}"] = device
            send(found.values.toList())
        }
    }
    awaitClose { listeners.forEach { runCatching { manager.stopServiceDiscovery(it) } } }
}

/** A TV remembered from before, as it answers now; null when it is not on this network. */
suspend fun findAgain(context: Context, device: CastDevice): CastDevice? = withTimeoutOrNull(15_000) {
    discover(context).mapNotNull { found -> found.firstOrNull { it.google == device.google && it.key == device.key } }.first()
}

@Suppress("DEPRECATION") // the replacement needs Android 14
private suspend fun resolve(manager: NsdManager, info: NsdServiceInfo): CastDevice? {
    val result = CompletableDeferred<NsdServiceInfo?>()
    runCatching {
        manager.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) { result.complete(null) }
            override fun onServiceResolved(info: NsdServiceInfo) { result.complete(info) }
        })
    }.onFailure { result.complete(null) }
    val found = withTimeoutOrNull(5_000) { result.await() } ?: return null
    val google = found.serviceType.contains("googlecast")
    fun attribute(key: String) = found.attributes[key]?.let { String(it) }
    // Bit 0 of "ca" is video out; speakers do not have it.
    val screen = !google || (attribute("ca")?.toIntOrNull()?.and(1) ?: 1) == 1
    return CastDevice((if (google) attribute("fn") else null) ?: found.serviceName, found.host ?: return null, found.port, google, screen, attribute("id"))
}

/** Takes what paired phones send, until cancelled. */
suspend fun receiveFromPhones(context: Context, codes: CastCodes, log: (String) -> Unit, accept: (String) -> Unit): Unit = coroutineScope {
    val key = withContext(Dispatchers.Default) { TvLink.key(codes.own()) }
    // The same port as last time when it is free: a phone already sending here keeps reaching this TV.
    val server = runCatching { ServerSocket(codes.port) }.getOrElse { ServerSocket(0) }
    codes.port = server.localPort
    val manager = nsd(context)
    val info = NsdServiceInfo().apply {
        serviceName = "QuackTV ${Build.MODEL}"
        serviceType = TvLink.SERVICE
        port = server.localPort
        setAttribute("id", codes.id())
    }
    val registration = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) {}
        override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) { log("play on TV: cannot announce ($error)") }
        override fun onServiceUnregistered(info: NsdServiceInfo) {}
        override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
    }
    manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
    // A few at once, each cut off after ten seconds: one slow device must not keep the others out.
    val room = Semaphore(8)
    launch(Dispatchers.IO) {
        while (!server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: continue
            if (!room.tryAcquire()) {
                client.close()
                continue
            }
            launch {
                val limit = launch(start = CoroutineStart.UNDISPATCHED) { try { delay(10_000) } finally { client.close() } }
                try {
                    runCatching {
                        client.use {
                            it.soTimeout = 5_000
                            var message: String? = null
                            TvLink.answer(it.getInputStream(), it.getOutputStream(), key) { text -> message = text }
                            message
                        }
                    }.getOrNull()?.let { withContext(Dispatchers.Main) { accept(it) } }
                } finally {
                    limit.cancel()
                    room.release()
                }
            }
        }
    }
    try {
        awaitCancellation()
    } finally {
        runCatching { manager.unregisterService(registration) }
        server.close() // also ends the accept above
    }
}

/** One connection, closed at once if the caller gives up: a read does not notice by itself. */
private suspend fun <T> connected(socket: Socket, device: CastDevice, use: (Socket) -> T): T = coroutineScope {
    val closer = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { socket.close() } }
    try {
        socket.use {
            it.connect(InetSocketAddress(device.host, device.port), 5_000)
            it.soTimeout = 15_000
            use(it)
        }
    } finally {
        closer.cancel()
    }
}

/** False: the TV does not have this code. Throws if it cannot be reached. */
suspend fun sendToTv(device: CastDevice, code: String, message: String): Boolean = withContext(Dispatchers.IO) {
    val key = TvLink.key(code)
    connected(Socket(), device) { TvLink.send(it.getInputStream(), it.getOutputStream(), key, message) }
}

// shortcut: a Chromecast's certificate is its own, and proving it is a real one needs Google's library. So a device on the
// home network posing as a TV would be told the address if the user picked it. This socket is used for nothing else.
@SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
private fun castSocket(): Socket {
    val any = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) {}
        override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {}
        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    }
    return SSLContext.getInstance("TLS").apply { init(null, arrayOf(any), null) }.socketFactory.createSocket()
}

/** False: the Chromecast cannot play it. */
suspend fun sendToChromecast(device: CastDevice, request: CastRequest): Boolean = withContext(Dispatchers.IO) {
    if (request.drm != null) return@withContext false
    Chromecast.media(request.url).any { (url, type) ->
        connected(castSocket(), device) {
            Chromecast(it.getInputStream(), it.getOutputStream()).play(url, request.name, type, request.kind != app.quacktv.core.Kind.VOD, request.fromMs)
        }
    }
}

suspend fun stopChromecast(device: CastDevice) = withContext(Dispatchers.IO) {
    connected(castSocket(), device) { Chromecast(it.getInputStream(), it.getOutputStream()).stop() }
}
