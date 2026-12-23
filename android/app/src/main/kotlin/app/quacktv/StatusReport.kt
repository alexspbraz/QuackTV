package app.quacktv

import android.os.Build
import android.provider.Settings
import androidx.media3.common.util.UnstableApi
import app.quacktv.cast.CastCodes
import app.quacktv.core.UrlPolicy
import app.quacktv.core.playerStatus
import app.quacktv.data.ChannelQuery
import app.quacktv.data.rowsSql
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Tells the owner's own server what is on, at each change and every minute, once they have entered its address.
 * A playlist or stream address is never part of it.
 */
@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@UnstableApi
suspend fun reportStatus(app: QuackApp) {
    val id = CastCodes(app).id()
    val device = Settings.Global.getString(app.contentResolver, "device_name") ?: Build.MODEL
    app.prefs.flow.map { it.statusAddress }.distinctUntilChanged().collectLatest { address ->
        if (!UrlPolicy.isRemote(address)) return@collectLatest
        val minutes = flow { while (true) { emit(Unit); delay(60_000) } }
        var failing = false
        val changes = app.engine.states
            .map { Triple(it.channel, playerStatus(it.channel != null, it.playing, it.buffering, it.message != null), it.message) }
            .distinctUntilChanged()
        // A moment's buffering between two states is not worth a message of its own.
        combine(changes, minutes) { now, _ -> now }.debounce(2_000).conflate().collect { (channel, status, problem) ->
            val ok = runCatching {
                val body = JSONObject().put("app", "QuackTV").put("version", BuildConfig.VERSION_NAME)
                    .put("id", id).put("device", device).put("state", status).put("time", System.currentTimeMillis() / 1000)
                problem?.let { body.put("problem", it) }
                if (channel != null) {
                    // A name that is itself an address may hold a password.
                    if ("://" !in channel.name) body.put("channel", channel.name)
                    if (channel.grp.isNotEmpty()) body.put("group", channel.grp)
                    if (channel.playlistId != 0L) programme(app, channel.playlistId, channel.id)?.let { body.put("programme", it) }
                }
                withContext(Dispatchers.IO) {
                    val request = Request.Builder().url(address)
                        .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                    app.http.newCall(request).execute().use { it.isSuccessful }
                }
            }.getOrElse { if (it is kotlin.coroutines.cancellation.CancellationException) throw it else false }
            // Once per outage, and without the address, which may hold a token.
            if (!ok && !failing) app.log.write("status report failed")
            failing = !ok
        }
    }
}

private suspend fun programme(app: QuackApp, playlist: Long, channel: Long): String? {
    val dao = app.repository.dao
    val row = dao.channelRows(rowsSql(ChannelQuery(playlist, id = channel))).firstOrNull() ?: return null
    val shift = (row.shift * 3600).toLong() + app.prefs.flow.first().guideOffsetHours * 3600L
    val now = System.currentTimeMillis() / 1000 - shift
    return dao.schedule(playlist, row.epgId ?: return null, now, now + 1, 1).firstOrNull()?.title
}
