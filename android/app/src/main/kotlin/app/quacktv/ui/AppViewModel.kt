package app.quacktv.ui

import kotlinx.coroutines.flow.drop
import app.quacktv.cast.findAgain
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import app.quacktv.core.Chromecast
import kotlinx.coroutines.NonCancellable
import android.os.SystemClock
import app.quacktv.cast.CastCodes
import app.quacktv.cast.CastDevice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.quacktv.cast.sendToChromecast
import app.quacktv.cast.sendToTv
import app.quacktv.cast.stopChromecast
import app.quacktv.core.CastRequest
import app.quacktv.core.ChannelMatcher
import app.quacktv.core.RefreshBudget
import app.quacktv.core.TvLink
import android.widget.Toast
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import okhttp3.Request
import app.quacktv.core.UpdateCheck
import app.quacktv.BuildConfig
import app.quacktv.core.DrmSettings

import app.quacktv.data.Channel
import app.quacktv.core.UrlSource
import app.quacktv.tr
import app.quacktv.Updater
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.cachedIn
import app.quacktv.QuackApp
import app.quacktv.core.Kind
import app.quacktv.core.UrlPolicy
import app.quacktv.data.Airing
import app.quacktv.data.Backup
import app.quacktv.data.ChannelQuery
import app.quacktv.data.ChannelRow
import app.quacktv.data.Filter
import app.quacktv.data.GuideChannel
import app.quacktv.data.GuideResult
import app.quacktv.data.PendingReminder
import app.quacktv.data.ResumePoint
import app.quacktv.notificationId
import app.quacktv.core.splitGuides
import app.quacktv.core.XtreamAccount
import app.quacktv.data.Playlist
import app.quacktv.data.Settings
import app.quacktv.data.Vault
import app.quacktv.data.VodView
import app.quacktv.data.rowsSql
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Browse(
    val filter: Filter = Filter.ALL,
    val group: String = "",
    val search: String = "",
    val kind: Int = Kind.LIVE,
    /** In the films section: shows rather than films. */
    val series: Boolean = false,
    /** The show that is open, and the season chosen in it. */
    val show: ShowRef? = null,
    val season: Int? = null,
)

data class ShowRef(val key: String, val name: String)

data class PlaylistForm(
    val id: Long = 0,
    val name: String = "",
    val source: String = "",
    val guide: String = "",
    val refreshHours: Int = 24,
    val guideHours: Int = 12,
    /** Licensed playback: "" (not used), "widevine" or "playready". */
    val drmSystem: String = "",
    val license: String = "",
    val licenseHeaders: String = "",
    /** An Xtream login instead of [source]. */
    val xtream: Boolean = false,
    val server: String = "",
    val user: String = "",
    val password: String = "",
)

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as QuackApp
    private val repo = app.repository
    private val dao = repo.dao
    val engine = app.engine
    val player = engine.states
    val settings = app.prefs.flow.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())
    val playlists = dao.playlistsFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Only which channel is on: rows follow this, so that they are not drawn again for every change in the player. */
    val playingId = player.map { it.channel?.id }.stateIn(viewModelScope, SharingStarted.Eagerly, player.value.channel?.id)

    /** The playlist being browsed: the saved choice, or the first one. */
    val playlistId = combine(settings, playlists) { s, list -> list.firstOrNull { it.id == s.playlistId }?.id ?: list.firstOrNull()?.id ?: 0 }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    val browse = MutableStateFlow(Browse())
    /** Status line for imports and errors. */
    val status = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    val query = combine(playlistId, browse, settings.map { it.sortByName }.distinctUntilChanged()) { id, b, byName ->
        val view = if (b.kind != Kind.VOD) null else if (b.series) VodView.SHOWS else VodView.FILMS
        if (b.show != null) ChannelQuery(id, kind = Kind.VOD, show = b.show.key, season = b.season)
        else ChannelQuery(id, b.filter, b.group, b.search, byName, b.kind, view)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ChannelQuery(0))

    /** The seasons of the open show. */
    val seasons = combine(playlistId, browse.map { it.show?.key }.distinctUntilChanged()) { id, show -> id to show }
        .flatMapLatest { (id, show) -> if (show == null) flowOf(emptyList()) else dao.seasons(id, show) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())

    /** Loading, or why the episodes of the open show could not be read. */
    val showStatus = MutableStateFlow<String?>(null)

    /** The title last chosen, where the remote's focus goes back to. */
    var titleAt = 0

    /** The playing title if it is in the list, else [titleAt]. */
    suspend fun titleIndex(): Int {
        val playing = player.value.channel?.id ?: return titleAt
        return repo.position(query.value, playing).let { if (it < 0) titleAt else it }
    }

    /** The same section and tab with nothing chosen. */
    private fun unfiltered() = browse.value.let { Browse(kind = it.kind, series = it.series) }

    fun showSeries(on: Boolean) {
        titleAt = 0
        browse.update { Browse(kind = Kind.VOD, search = it.search, series = on) }
    }

    private var opening: kotlinx.coroutines.Job? = null

    fun openShow(row: ChannelRow) {
        val key = row.showKey ?: return
        // A slower answer for the show opened before must not speak for this one.
        opening?.cancel()
        showStatus.value = null
        browse.update { it.copy(kind = Kind.VOD, show = ShowRef(key, row.name), season = null) }
        val showId = row.showId ?: return
        opening = viewModelScope.launch {
            showStatus.value = tr("Loading episodes…")
            showStatus.value = try {
                repo.openShow(row.playlistId, showId)
                null
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                app.log.write("episodes ${e.javaClass.simpleName}: ${e.message}")
                // Only our own messages are shown: library errors can contain the address.
                if (e is app.quacktv.core.PlaylistException) tr(e.message.orEmpty()) else tr("That did not work. You can export the log in Settings.")
            }
        }
    }

    fun season(number: Int) = browse.update { it.copy(season = number) }

    /** One level up: from a season to the seasons, else out of the show. */
    fun closeShow() = browse.update {
        if (it.season != null && seasons.value.size > 1) it.copy(season = null) else it.copy(show = null, season = null)
    }

    val channels = query.flatMapLatest { q -> pager(q) }.cachedIn(viewModelScope)
    val favourites = playlistId.flatMapLatest { pager(ChannelQuery(it, Filter.FAVOURITES)) }.cachedIn(viewModelScope)
    val allGroups = playlistId.flatMapLatest { dao.groups(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Sections that have something in them; Live TV is always offered. */
    val kinds = playlistId.flatMapLatest { dao.kinds(it) }.map { found -> Kind.all.filter { it == Kind.LIVE || it in found } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, listOf(Kind.LIVE))
    /** The categories of the section (and, for films, the tab) being browsed. */
    val groups = combine(allGroups, browse.map { it.kind to it.series }.distinctUntilChanged()) { all, (kind, series) ->
        all.filter { it.kind == kind && (kind != Kind.VOD || (if (series) it.shows else it.films) > 0) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private fun pager(q: ChannelQuery) =
        Pager(PagingConfig(pageSize = 60, initialLoadSize = 120, enablePlaceholders = true, jumpThreshold = 600)) {
            if (q.filter == Filter.RECENT) dao.pagedRecent(rowsSql(q)) else dao.pagedChannels(rowsSql(q))
        }.flow

    /** Where a channel sits in the list being browsed, even when that page is not loaded. */
    suspend fun position(channelId: Long): Int = repo.position(query.value, channelId).coerceAtLeast(0)

    suspend fun rows(filter: Filter, limit: Int = 20): List<ChannelRow> =
        dao.channelRows(rowsSql(ChannelQuery(playlistId.value, filter, limit = limit)))

    /** Channels, or films and shows, of one section by name. */
    suspend fun search(text: String, kind: Int): List<ChannelRow> =
        if (text.isBlank()) emptyList() else dao.channelRows(rowsSql(ChannelQuery(playlistId.value, search = text, kind = kind, limit = 100)))

    // ---- Playback ----

    /** The TV that channels go to instead of playing here, and what it was last given. */
    data class Casting(val device: CastDevice, val name: String, val ready: Boolean = false)

    val castCodes = CastCodes(app)
    val casting = MutableStateFlow(castCodes.on()?.let { Casting(it.first, it.second, ready = true) })
    private var castJob: Job? = null
    private var stopJob: Job? = null
    // Something sent from here may be playing on the TV.
    private var onTv = casting.value != null

    /** Moves what is playing to [device]; every channel chosen afterwards goes there too. */
    fun castTo(device: CastDevice) {
        val channel = player.value.channel ?: return
        castNetwork = network()
        val at = if (channel.kind == Kind.VOD) engine.progress().first else 0
        if (casting.value?.let { it.device.key != device.key } == true) stopCasting()
        casting.value = Casting(device, channel.name)
        cast(channel, at)
    }

    /**
     * The network the TV was last seen on. A Google Cast target is only an address, and on another network
     * something else may answer there: it is found again by name before it is sent anything.
     * shortcut: behind a VPN that stays up the handle may not change with the Wi-Fi.
     */
    private var castNetwork: Network? = null

    private fun network() = app.getSystemService(ConnectivityManager::class.java).activeNetwork

    private suspend fun seenHere(device: CastDevice): CastDevice? {
        val now = network()
        if (now != null && now == castNetwork) return device
        val found = findAgain(app, device)
        if (found != null) castNetwork = now
        return found
    }

    /** TVs that refused the code last typed: it is asked for again, not thrown away, as the answer is not proof. */
    val refusedCodes = mutableSetOf<String>()

    private fun cast(channel: Channel, fromMs: Long) {
        val device = casting.value?.device ?: return
        casting.value = Casting(device, channel.name)
        val overtaken = castJob
        castJob = viewModelScope.launch {
            // Giving up the earlier send closes its connection, so the TV ends on the latest choice.
            overtaken?.cancelAndJoin()
            stopJob?.join()
            // Stopped first: many providers allow only one connection.
            engine.stop()
            val request = CastRequest(channel.url, channel.name, channel.kind, fromMs, channel.userAgent, channel.referrer, channel.headers, repo.drm(channel.playlistId))
            val problem = try {
                if (CastRequest.fromJson(request.toJson()) == null) tr("A file on this phone cannot be played on the TV.")
                else if (device.google) {
                    val playable = request.drm == null && Chromecast.media(request.url).isNotEmpty()
                    val here = if (playable) seenHere(device) else null
                    // Not found: nothing of ours is on whatever has that address now, so no stop is sent either.
                    if (playable && here == null) onTv = false
                    if (here != null) {
                        onTv = true
                        casting.value = Casting(here, channel.name)
                    }
                    when {
                        playable && here == null -> tr("Could not play on %s.", device.name)
                        here != null && sendToChromecast(here, request) -> null
                        else -> tr("%s could not play this stream. QuackTV on the TV may be able to.", device.name)
                    }
                } else {
                    onTv = true
                    if (sendToTv(device, castCodes.of(device.key).orEmpty(), request.toJson())) {
                        refusedCodes.remove(device.key)
                        null
                    } else {
                        refusedCodes.add(device.key)
                        onTv = false
                        tr("%s refused the code.", device.name)
                    }
                }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive() // closing an overtaken connection fails too
                app.log.write("play on TV failed ${e.javaClass.simpleName}")
                tr("Could not play on %s.", device.name)
            }
            ensureActive()
            val target = casting.value?.device ?: device
            if (problem == null) {
                casting.value = Casting(target, channel.name, ready = true)
            } else {
                // Or the TV stays on what it had, or on the Chromecast's idle screen.
                if (onTv && device.google) stopJob = stopOn(target)
                onTv = false
                casting.value = null
                Toast.makeText(app, problem, Toast.LENGTH_LONG).show()
                // Back on the phone, but only in sight: nothing starts behind a locked screen.
                if (app.reminders.foreground.value) {
                    engine.play(channel, fromMs, request.drm)
                    addressPlayed.value++ // shows the player
                }
            }
        }
    }

    private fun stopOn(device: CastDevice) = app.scope.launch {
        val stopped = try {
            if (device.google) {
                stopChromecast(device)
                true
            } else sendToTv(device, castCodes.of(device.key).orEmpty(), TvLink.STOP)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.log.write("stop on TV failed ${e.javaClass.simpleName}")
            false
        }
        if (!stopped) Toast.makeText(app, tr("Could not reach %s.", device.name), Toast.LENGTH_LONG).show()
    }

    /** The TV picker is open. Held here because turning the screen rebuilds the player that opens it. */
    var pickingTv by mutableStateOf(false)

    fun stopCasting() {
        val device = casting.value?.device ?: return
        val sending = castJob
        castJob = null
        onTv = false
        casting.value = null
        stopJob = app.scope.launch {
            sending?.cancelAndJoin()
            stopOn(device).join()
        }
    }

    /** Counts stops from a phone, so the TV leaves the player and its last frame. */
    val phoneStops = MutableStateFlow(0)

    private var phoneChose = false

    /** On the TV: a paired phone asks for a channel, or to stop. */
    fun fromPhone(message: String) {
        if (message == TvLink.STOP) {
            // Not if someone has since chosen something else with the remote.
            if (!phoneChose) return
            phoneChose = false
            engine.stop()
            phoneStops.value++
            return
        }
        val request = CastRequest.fromJson(message) ?: return
        viewModelScope.launch {
            // The same channel in this TV's own playlist also gets favourites and the other versions when it fails.
            val own = dao.channelByUrl(request.url)?.let { dao.channel(it) }
            // A film goes on where the phone was, not where this TV last left it.
            if (own != null && own.kind == Kind.VOD && request.fromMs > 0) dao.insert(ResumePoint(own.playlistId, own.key, request.fromMs))
            if (own != null) play(own.id) else engine.play(
                Channel(
                    playlistId = 0, key = "", name = request.name, search = "", grp = "", url = request.url, tvgId = null, tvgName = null,
                    logo = null, number = 0, shift = 0.0, userAgent = request.userAgent, referrer = request.referrer,
                    headers = request.headers, kind = request.kind,
                ),
                request.fromMs, request.drm,
            )
            phoneChose = true
            addressPlayed.value++ // shows the player
        }
    }

    /** The list that was being browsed when the channel was chosen: CH+/- moves within it. */
    private var zapQuery = ChannelQuery(0)

    /** True from choosing a channel until the player has it. */
    var starting = false
        private set

    // The channel on now and the one before it, by key: ids change when a playlist is refreshed.
    private var current: Pair<Long, String>? = null
    private var before: Pair<Long, String>? = null

    /** Back to the channel watched before this one; asking again returns. */
    fun playLastChannel() {
        before?.let { (playlist, key) -> watchChannel(playlist, key) }
    }

    // Versions of the channel that have failed since the user last chose one, so each is tried once.
    private val failedVersions = mutableSetOf<Pair<Long, String>>()

    // What the user chose: CH+/- goes on from there, as a replacement may not be in the list.
    private var chosen: Channel? = null
    /** When each playlist was last refreshed because nothing in it would play. */
    private val refreshes = RefreshBudget()
    /** Counts the channels the user chose, so a new choice is told from another try at the same one. */
    private var choice = 0
    /** Whether any version tried since the user chose could not be fetched. */
    private var unreachable = false
    /** Whether playback already went back to the chosen channel since the last choice or refresh. */
    private var wentBack = false
    /** A refresh after a failure is downloading: starting anything else would drop what it brings. */
    private var fetching = false

    /** The live channel playing has failed: plays the same channel in another quality, from the same playlist. */
    private fun playOtherVersion(failed: Channel, connection: Boolean) {
        if (connection) unreachable = true
        val session = engine.session
        viewModelScope.launch {
            failedVersions.add(failed.playlistId to failed.key)
            val wanted = ChannelMatcher.version(failed.name)
            val next = if (!settings.value.switchVersions || wanted.key.isEmpty()) null else dao.channelRows(rowsSql(ChannelQuery(failed.playlistId, search = wanted.word, kind = Kind.LIVE, playable = true)))
                .filter { (it.playlistId to it.key) !in failedVersions }
                .map { it to ChannelMatcher.version(it.name) }
                .filter { it.second.key == wanted.key }
                .minByOrNull { it.second.rank }?.first
            // Something else may have been chosen, or playback stopped, while this looked.
            if (starting || engine.session != session) return@launch
            if (next == null) {
                // A protected or undecodable channel would fail the same after a refresh.
                // Without a refresh, the retries belong on what was chosen, not on the last version tried.
                if (unreachable && !refreshAndRetry(failed, session) && !playMoved(failed, session)) backToChosen(failed, session)
                return@launch
            }
            // Not a system notice: that would lie over the banner and the controls.
            notice(tr("%s failed, playing %s", failed.name, next.name))
            play(next.id, zapQuery, retry = true)
        }
    }

    // Home shows the status too and never clears it, so a passing notice takes itself away.
    private fun notice(text: String) {
        status.value = text
        viewModelScope.launch {
            delay(5_000)
            status.compareAndSet(text, null)
        }
    }

    /**
     * Refreshes the playlist and tries the chosen channel again, as often as [RefreshBudget] allows.
     */
    private suspend fun refreshAndRetry(failed: Channel, session: Int): Boolean {
        val wanted = chosen ?: return false
        val id = failed.playlistId
        // One at a time: a download slower than the five minutes between them must not be doubled.
        if (fetching || !refreshes.allow(id, choice, SystemClock.elapsedRealtime())) return false
        notice(tr("Refreshing the playlist…"))
        fetching = true
        try {
            // Not cancelled by closing the screen: that would leave the import half done.
            withContext(NonCancellable) { repo.refreshPlaylist(id) }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.log.write("refresh after failure ${e.javaClass.simpleName}") // the old channels stay
        } finally {
            fetching = false
        }
        // Not waited for: a guide can take minutes, and someone is waiting for a picture.
        app.scope.launch { runCatching { repo.refreshGuide(id) } }
        val found = repo.idNow(wanted) ?: return true
        // The channel may have come back by itself while the list was downloading.
        if (starting || engine.session != session || player.value.playing) return true
        failedVersions.clear()
        unreachable = false
        wentBack = false
        play(found, zapQuery, retry = true)
        return true
    }

    /** Without another refresh allowed: the list may have been updated meanwhile, and the channel's address with it. */
    private suspend fun playMoved(failed: Channel, session: Int): Boolean {
        if (fetching) return false
        val found = repo.idNow(failed) ?: return false
        val url = dao.channel(found)?.url
        if (url.isNullOrEmpty() || url == failed.url) return false
        if (starting || engine.session != session || player.value.playing) return true
        play(found, zapQuery, retry = true)
        return true
    }

    /** Once only: starting a channel starts its retry count again. */
    private suspend fun backToChosen(failed: Channel, session: Int) {
        val wanted = chosen ?: return
        if (fetching || wentBack || wanted.key == failed.key) return
        val found = repo.idNow(wanted) ?: return
        if (starting || engine.session != session || player.value.playing) return
        wentBack = true
        play(found, zapQuery, retry = true)
    }


    fun play(channelId: Long, from: ChannelQuery = query.value, retry: Boolean = false, started: (kind: Int) -> Unit = {}) {
        if (!retry) {
            choice++
            failedVersions.clear()
            unreachable = false
            wentBack = false
            phoneChose = false
        }
        // Another version tried because the chosen one failed: nobody chose it, so it is not history.
        val fallback = failedVersions.isNotEmpty()
        starting = true
        pending = channelId
        viewModelScope.launch {
            // A show's own row has no address; it is opened, never played.
            val channel = dao.channel(channelId)?.takeIf { it.url.isNotEmpty() } ?: run {
                starting = false
                if (pending == channelId) pending = null
                return@launch
            }
            if (!retry) chosen = channel
            val episodeOf = if (channel.kind == Kind.VOD && channel.series != null) channel.showId ?: channel.series else null
            val browsing = from.search.isBlank() && (from.filter == Filter.ALL || from.filter == Filter.GROUP)
            zapQuery = when {
                // An episode chosen from the library moves through its show.
                episodeOf != null && browsing -> ChannelQuery(channel.playlistId, kind = Kind.VOD, show = episodeOf)
                from.playlistId == channel.playlistId && from.filter != Filter.RECENT && (from.kind == null || from.kind == channel.kind) -> from
                else -> ChannelQuery(channel.playlistId, kind = channel.kind)
            }.copy(playable = true)
            // The lists follow what is playing: a film opened from Home belongs with the films.
            if (!retry && browse.value.kind != channel.kind) browse.value = Browse(kind = channel.kind, series = episodeOf != null)
            // Choosing the film that is already running must not jump back to the last saved point.
            val running = player.value.let { it.channel?.id == channel.id && it.message == null && (it.playing || it.buffering) }
            if (casting.value != null) {
                cast(channel, if (channel.kind == Kind.VOD) dao.resumePosition(channel.playlistId, channel.key) ?: 0 else 0)
            } else if (!(running && channel.kind == Kind.VOD)) {
                engine.play(channel, if (channel.kind == Kind.VOD) dao.resumePosition(channel.playlistId, channel.key) ?: 0 else 0, repo.drm(channel.playlistId))
            }
            starting = false
            if (pending == channelId) pending = null
            val now = channel.playlistId to channel.key
            current?.takeIf { !retry && it != now }?.let { before = it }
            current = now
            // Before the writes: during an import they wait for the database, and the screen must not.
            started(channel.kind)
            // The setting first: a history write that waits for an import would undo a playlist chosen meanwhile.
            app.prefs.update { it.copy(playlistId = channel.playlistId) }
            if (!fallback) dao.addHistory(channel.playlistId, channel.key)
        }
    }

    /** Switches section; whatever plays from another one stops. */
    fun section(kind: Int) {
        if (player.value.channel.let { it != null && it.kind != kind }) engine.stop()
        if (browse.value.kind != kind) browse.value = Browse(kind = kind)
    }

    val lastWatched = dao.lastWatched().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun playLast() {
        viewModelScope.launch {
            dao.lastWatched().first()?.let { play(it) }
        }
    }

    /** The channel asked for and not yet playing: quick presses count from it, not from the one still on screen. */
    private var pending: Long? = null
    private var zapping: Job? = null

    fun zap(step: Int) {
        val earlier = zapping
        zapping = viewModelScope.launch {
            earlier?.join()
            val from = pending ?: run {
                val current = player.value.channel ?: return@launch playLast()
                // From the channel chosen, even while another version of it plays. Ids change with a refresh.
                chosen?.takeIf { it.playlistId == current.playlistId }?.let { repo.idNow(it) } ?: repo.idNow(current) ?: current.id
            }
            repo.neighbour(zapQuery, from, step)?.let { play(it, zapQuery) }
        }
    }

    fun playNumber(number: Int) {
        viewModelScope.launch {
            val id = dao.channelByNumber(playlistId.value, number, browse.value.kind)
            if (id != null) play(id) else status.value = tr("No channel %s", number)
        }
    }

    // ---- Channels ----

    fun toggleFavourite(row: ChannelRow) = viewModelScope.launch { repo.setFavourite(row, !row.favourite) }
    fun moveFavourite(row: ChannelRow, by: Int) = viewModelScope.launch { repo.moveFavourite(row.playlistId, row.key, by) }
    fun toggleHidden(row: ChannelRow) = viewModelScope.launch { repo.setHidden(row, !row.hidden) }
    fun setGroupHidden(group: String, hidden: Boolean) = viewModelScope.launch {
        // Do not leave the list showing a category that was just hidden.
        if (hidden && browse.value.group == group) browse.value = unfiltered()
        repo.setGroupHidden(playlistId.value, group, hidden)
    }
    /** Counts addresses played without a playlist, so the screens know to show the player. */
    val addressPlayed = MutableStateFlow(0)

    /** Plays one address. Nothing about it is remembered: it belongs to no playlist. */
    fun playAddress(address: String, source: UrlSource = UrlSource.TYPED): Boolean {
        val url = address.trim()
        if (!UrlPolicy.isAllowed(url, source)) {
            status.value = tr("That address is not allowed.")
            return false
        }
        // Only the server or file name is shown: the address itself may hold a password.
        val name = Uri.parse(url).let { it.host?.takeIf(String::isNotEmpty) ?: it.lastPathSegment }.orEmpty()
        val channel = Channel(playlistId = 0, key = "", name = name, search = "", grp = "", url = url, tvgId = null, tvgName = null,
            logo = null, number = 0, shift = 0.0, userAgent = null, referrer = null, headers = null)
        phoneChose = false
        if (casting.value != null) cast(channel, 0)
        else {
            engine.play(channel)
            addressPlayed.value++
        }
        return true
    }

    fun setGroups(groups: Collection<String>, hidden: Boolean) = viewModelScope.launch {
        browse.value = unfiltered()
        groups.forEach { repo.setGroupHidden(playlistId.value, it, hidden) }
    }
    fun moveGroups(groups: Collection<String>, kind: Int) = viewModelScope.launch {
        browse.value = unfiltered()
        repo.setGroupKinds(playlistId.value, groups, kind)
    }

    fun renameGroup(group: String, newName: String) = viewModelScope.launch {
        if (browse.value.group == group) browse.value = unfiltered()
        repo.renameGroup(playlistId.value, group, newName)
    }
    fun setGroupKind(group: String, kind: Int) = viewModelScope.launch {
        if (browse.value.group == group) browse.value = unfiltered()
        repo.setGroupKind(playlistId.value, group, kind)
    }
    fun moveChannel(row: ChannelRow, group: String) = viewModelScope.launch { repo.moveChannel(row.playlistId, row.key, group) }
    fun setChannelKind(row: ChannelRow, kind: Int) = viewModelScope.launch { repo.setChannelKind(row.playlistId, row.key, kind) }
    fun resetChannel(row: ChannelRow) = viewModelScope.launch { repo.resetChannel(row.playlistId, row.key) }
    fun resetCategories() = viewModelScope.launch {
        browse.value = unfiltered()
        repo.resetCategories(playlistId.value)
    }
    fun selectPlaylist(id: Long) = viewModelScope.launch {
        browse.value = Browse()
        app.prefs.update { it.copy(playlistId = id) }
    }
    fun update(change: (Settings) -> Settings) = viewModelScope.launch { app.prefs.update(change) }
    fun show(filter: Filter, group: String = "", kind: Int = browse.value.kind) {
        titleAt = 0
        val half = allGroups.value.firstOrNull { filter == Filter.GROUP && it.grp == group && it.kind == kind }
        browse.update {
            // A category with only films, or only shows, opens on that tab.
            val series = if (half?.films == 0) true else if (half?.shows == 0) false else it.kind == kind && it.series
            Browse(filter, group, kind = kind, series = series)
        }
    }

    // ---- Reminders ----

    val reminders = dao.reminders().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val reminderBanners get() = app.reminders.banners

    /** A channel asked for from a reminder; the interface on screen shows it its own way. */
    val watchRequest = MutableStateFlow<Long?>(null)

    fun watchChannel(playlistId: Long, key: String) {
        // The channel's id changes with every refresh; its key does not.
        app.scope.launch { dao.channelId(playlistId, key)?.let { watchRequest.value = it } }
    }

    /** A newer version found by the check at start; shown once. */
    val newVersion = MutableStateFlow<String?>(null)
    /** What "Update now" is doing, in words; null before it is pressed. */
    val updateNote = MutableStateFlow<String?>(null)
    private var updating: Job? = null

    fun updateNow() {
        val version = newVersion.value ?: return
        if (updating?.isActive == true) return
        updateNote.value = tr("Downloading…")
        updating = viewModelScope.launch {
            // Offered again at the next start if the installation never finishes.
            app.prefs.update { it.copy(lastUpdateCheck = 0) }
            try {
                val file = withContext(Dispatchers.IO) {
                    Updater.download(app, app.http, version) { updateNote.value = tr("Downloading…") + " $it%" }
                }
                Updater.install(app, file)
                updateNote.value = tr("If the installation does not start, get the new version from GitHub.")
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                app.log.write("update failed: ${e.javaClass.simpleName} ${e.message}")
                updateNote.value = tr("The update failed. Get the new version from GitHub.")
            }
        }
    }

    fun closeUpdate() {
        updating?.cancel()
        updateNote.value = null
        newVersion.value = null
    }

    init {
        viewModelScope.launch { casting.drop(1).collect { castCodes.keepOn(it?.device, it?.name.orEmpty()) } }
    }

    init {
        viewModelScope.launch {
            // Only the file of the version now running: one still waiting to be installed stays.
            withContext(Dispatchers.IO) { Updater.clear(app, BuildConfig.VERSION_NAME) }
            val saved = app.prefs.flow.first()
            val now = System.currentTimeMillis()
            if (!UpdateCheck.due(saved.checkForUpdates, saved.lastUpdateCheck, now)) return@launch
            app.prefs.update { it.copy(lastUpdateCheck = now) }
            newVersion.value = withContext(Dispatchers.IO) {
                // Offline, refused or rate-limited: only the log hears of it.
                runCatching {
                    val request = Request.Builder().url(UpdateCheck.LIST).header("User-Agent", "QuackTV").build()
                    app.http.newCall(request).execute().use { response ->
                        // peekBody caps what is read, whatever the server sends.
                        if (!response.isSuccessful) null
                        else UpdateCheck.newer(response.peekBody(4L * 1024 * 1024).string(), "android-v", BuildConfig.VERSION_NAME)
                    }
                }.getOrNull()
            }
        }
    }

    fun toggleReminder(row: ChannelRow, airing: Airing) = app.scope.launch {
        if (reminders.value.any { it.playlistId == row.playlistId && it.key == row.key && it.start == airing.start }) {
            app.reminders.remove(row.playlistId, row.key, airing.start)
        } else {
            app.reminders.add(row.playlistId, row.key, airing.start, airing.title)
        }
    }

    fun removeReminder(r: PendingReminder) = app.scope.launch { app.reminders.remove(r.playlistId, r.key, r.start) }
    fun dismissReminder(r: PendingReminder) = app.reminders.dismiss(r.notificationId)

    // ---- Guide ----

    /** Programmes of one channel overlapping [from, to), in the channel's own (shifted) time. */
    suspend fun schedule(row: ChannelRow, from: Long, to: Long, limit: Int = 200): List<Airing> {
        val epg = row.epgId ?: return emptyList()
        val shift = (row.shift * 3600).toLong() + settings.value.guideOffsetHours * 3600L
        return dao.schedule(row.playlistId, epg, from - shift, to - shift, limit).map { it.copy(start = it.start + shift, stop = it.stop + shift) }
    }

    /** The programme on air and the one after. */
    suspend fun nowNext(row: ChannelRow): List<Airing> {
        val now = System.currentTimeMillis() / 1000
        return schedule(row, now, now + 48 * 3600, 2)
    }

    suspend fun row(channelId: Long): ChannelRow? {
        val channel = dao.channel(channelId) ?: return null
        return dao.channelRows(rowsSql(ChannelQuery(channel.playlistId, id = channelId))).firstOrNull()
    }

    /** Ticks each minute, only while something is collecting it. */
    val minute = flow {
        while (true) {
            val now = System.currentTimeMillis()
            emit(now / 1000)
            kotlinx.coroutines.delay(60_000 - now % 60_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), System.currentTimeMillis() / 1000)

    suspend fun searchGuide(text: String) = repo.searchGuide(playlistId.value, text, settings.value.guideOffsetHours)
    suspend fun guideChannels(playlistId: Long): List<GuideChannel> = dao.guideChannels(playlistId)
    fun setMapping(row: ChannelRow, xmltvId: String?) = viewModelScope.launch { repo.setMapping(row.playlistId, row.key, xmltvId) }

    // ---- Playlists ----

    fun form(p: Playlist): PlaylistForm {
        val source = Vault.open(p.source)
        val drm = p.drm?.let { DrmSettings.fromJson(Vault.open(it)) }
        val form = PlaylistForm(
            p.id, p.name, source, Vault.open(p.epgOverride), p.refreshHours, p.epgHours,
            drmSystem = drm?.system.orEmpty(), license = drm?.license.orEmpty(), licenseHeaders = drm?.headers.orEmpty(),
        )
        // An Xtream login is edited as its parts: the address would show the password.
        val account = XtreamAccount.parse(source) ?: return form
        return form.copy(source = "", xtream = true, server = account.server, user = account.user, password = account.password)
    }

    /** @return false when the address is not usable, with the reason in [status]. */
    fun save(form: PlaylistForm): Boolean {
        var source = form.source.trim()
        val guide = form.guide.trim()
        if (form.xtream) {
            source = XtreamAccount.from(form.server, form.user.trim(), form.password)?.source ?: run {
                status.value = tr("Enter the server, username and password.")
                return false
            }
        } else if (!UrlPolicy.isAllowed(source) || !(source.startsWith("content:") || source.startsWith("file:") || UrlPolicy.isRemote(source))) {
            status.value = tr("Enter an http(s) address or pick a file.")
            return false
        }
        if (splitGuides(guide).any { !(UrlPolicy.isRemote(it) || it.startsWith("content:")) }) {
            status.value = tr("The guide address must start with http:// or https://.")
            return false
        }
        val drm = if (form.drmSystem.isEmpty()) null else DrmSettings(form.drmSystem, form.license.trim(), form.licenseHeaders.trim())
        drm?.problem()?.let {
            status.value = tr(it)
            return false
        }
        val name = form.name.trim().ifEmpty { tr("Playlist") }
        viewModelScope.launch {
            val id = if (form.id == 0L) {
                repo.addPlaylist(name, source, form.refreshHours, guide)
            } else {
                repo.editPlaylist(form.id, name, source, form.refreshHours, guide, form.guideHours)
                form.id
            }
            repo.setDrm(id, drm)
            // A new one is used once its channels are in, so one that fails does not replace the one that works.
            if (form.id != 0L) app.prefs.update { it.copy(playlistId = id) }
            refresh(id, added = form.takeIf { it.id == 0L })
        }
        return true
    }

    /** Keeps read access to a picked file across restarts. */
    fun keepAccess(uri: Uri) {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    suspend fun noPlaylists() = dao.playlists().isEmpty()

    fun delete(id: Long) = viewModelScope.launch {
        if (player.value.channel?.playlistId == id) engine.stop()
        dao.deletePlaylist(id)
    }

    /** A new login the provider rejected, to correct and try again. Kept in memory only. */
    val refused = MutableStateFlow<PlaylistForm?>(null)

    /** Counts first imports, so the screens know to show the channels. */
    val firstImport = MutableStateFlow(0)

    // The application scope: an import must finish even if the screen is rebuilt or closed.
    fun refresh(id: Long, added: PlaylistForm? = null) = work(tr("Importing playlist…")) {
        val isNew = dao.playlist(id)?.refreshed == 0L
        val result = try {
            repo.refreshPlaylist(id) { status.value = tr("Importing playlist… %s channels", it) }
        } catch (e: app.quacktv.core.LoginRefusedException) {
            // A new login the provider rejects is not kept.
            if (added != null) {
                dao.deletePlaylist(id)
                refused.value = added
            }
            throw e
        }
        if (added != null) {
            browse.value = unfiltered()
            app.prefs.update { it.copy(playlistId = id) }
        }
        if (isNew && dao.playlists().none { it.id != id && it.refreshed > 0 }) firstImport.value++
        val skipped = if (result.rejected > 0) ", " + tr("%s skipped", result.rejected) else ""
        val summary = tr("%s channels", result.channels) + skipped
        status.value = summary
        val playlist = dao.playlist(id)
        if (playlist != null && repo.guideSources(playlist).isNotEmpty()) {
            status.value = "$summary. " + tr("Loading the guide…")
            val guide = repo.refreshGuide(id)
            status.value = "$summary. " + (guide.programmes?.let { tr("%s programmes", it) } ?: tr("Guide unchanged")) + failedText(guide)
        }
    }

    fun refreshGuide(id: Long) = work(tr("Loading the guide…")) {
        val guide = repo.refreshGuide(id, force = true)
        status.value = tr("%s programmes, %s channels with a guide", guide.programmes ?: 0, dao.matchedCount(id)) + failedText(guide)
    }

    private fun failedText(guide: GuideResult) =
        (if (guide.failed.isEmpty()) "" else ". " + tr("Guides not loaded: %s", guide.failed.joinToString())) +
            if (guide.cut.isEmpty()) "" else ". " + tr("Guides with an error, only partly read: %s", guide.cut.joinToString())

    private fun work(title: String, block: suspend () -> Unit) {
        app.scope.launch {
            busy.value = true
            status.value = title
            try {
                block()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                app.log.write("$title ${e.javaClass.simpleName}: ${e.message}")
                // Only our own messages are shown: library errors can contain the address.
                status.value = if (e is app.quacktv.core.PlaylistException || e is app.quacktv.core.GuideException) {
                    tr(e.message.orEmpty())
                } else {
                    tr("That did not work. You can export the log in Settings.")
                }
            } finally {
                busy.value = false
            }
        }
    }

    // ---- Data ----

    fun export(uri: Uri, includeAddresses: Boolean) = work(tr("Exporting…")) {
        // Off the main thread: the file may be in a cloud folder.
        withContext(Dispatchers.IO) {
            val text = Backup.export(repo, settings.value, includeAddresses)
            app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
        }
        status.value = tr("Backup saved")
    }

    /** What the last restore did, shown until dismissed. */
    val restored = MutableStateFlow<String?>(null)

    fun import(uri: Uri) = work(tr("Restoring…")) {
        val result = withContext(Dispatchers.IO) {
            Backup.import(repo, app.prefs, app.contentResolver.openInputStream(uri)!!.use { it.readNBytesLimited(8 * 1024 * 1024) })
        }
        result.ids.forEach { refresh(it) }
        restored.value = listOfNotNull(
            tr("Playlists restored: %s", result.added),
            if (result.updated > 0) tr("Playlists updated: %s", result.updated) else null,
            if (result.skipped > 0) {
                tr("Not restored: %s. The backup holds no address for them. Add each playlist with the same name, then restore again.", result.skipped)
            } else null,
        ).joinToString("\n")
    }

    fun exportLog(uri: Uri) = work(tr("Exporting log…")) {
        withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(app.log.read().toByteArray()) } }
        status.value = tr("Log saved")
    }

    fun clearCache() = work(tr("Clearing cache…")) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // Not a playlist or guide being downloaded right now; those remove themselves.
            app.cacheDir.listFiles { file -> !(file.name.startsWith("fetch") && file.name.endsWith(".tmp")) }?.forEach { it.deleteRecursively() }
        }
        coil3.SingletonImageLoader.get(app).memoryCache?.clear()
        dao.clearHistory()
        dao.clearAllResume()
        status.value = tr("Cache and history cleared")
    }

    init {
        engine.onLiveFailed = ::playOtherVersion
        // Only what existed at start: a playlist added later is imported by save().
        app.scope.launch { repo.refreshDue(app.log::write) }
    }
}

private fun java.io.InputStream.readNBytesLimited(limit: Int): String {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        if (out.size() + n > limit) throw app.quacktv.core.PlaylistException(tr("The file is too large."))
        out.write(buffer, 0, n)
    }
    return out.toString("UTF-8")
}
