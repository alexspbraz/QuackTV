package app.quacktv.ui

import app.quacktv.tr
import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.tv.material3.Surface
import androidx.tv.material3.Text as TvText
import app.quacktv.core.Kind
import app.quacktv.core.RemoteAction
import app.quacktv.core.remoteAction
import app.quacktv.data.Airing
import app.quacktv.data.ChannelQuery
import app.quacktv.data.ChannelRow
import app.quacktv.data.Filter

private enum class Screen(val label: String) {
    HOME("Home"), LIVE("Live TV"), VOD("Films & series"), RADIO("Radio & Music"), GUIDE("TV Guide"), PLAYLISTS("Playlists"), SETTINGS("Settings")
}

/** Keeps the focused row about a third of the way down, so what comes next is always visible. */
@kotlin.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val pivot = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        offset - (containerSize * 0.3f).coerceAtMost((containerSize - size).coerceAtLeast(0f))
}

/** The interface for a screen across the room, driven only by a remote. */
@kotlin.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TvRoot(vm: AppViewModel, startOnLive: Boolean, onVideoVisible: (Boolean) -> Unit) {
    val app = MaterialTheme.colorScheme
    val scheme = if (app.background.luminance() > 0.5f) androidx.tv.material3.lightColorScheme() else androidx.tv.material3.darkColorScheme()
    val tvColors = scheme.copy(
        surface = app.surfaceVariant, onSurface = app.onSurface,
        inverseSurface = app.primary, inverseOnSurface = app.onPrimary,
        background = app.background, onBackground = app.onBackground,
    )
    androidx.tv.material3.MaterialTheme(colorScheme = tvColors) {
        CompositionLocalProvider(
            LocalBringIntoViewSpec provides pivot,
        ) {
            Scaled { TvScreens(vm, startOnLive, onVideoVisible) }
        }
    }
}

@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvScreens(vm: AppViewModel, startOnLive: Boolean, onVideoVisible: (Boolean) -> Unit) {
    var screen by rememberSaveable { mutableStateOf(if (startOnLive) Screen.LIVE else Screen.HOME) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // With the poster grid, films have a screen of their own; as a list they lie over the picture as before.
    val player = screen == Screen.LIVE || screen == Screen.RADIO || (screen == Screen.VOD && !settings.posterGrid)
    LaunchedEffect(player) { onVideoVisible(player) }
    val kinds by vm.kinds.collectAsStateWithLifecycle()
    /** Where Back goes from the picture. */
    var returnTo by rememberSaveable { mutableStateOf(Screen.HOME) }

    fun watch(id: Long, from: ChannelQuery = vm.query.value) {
        vm.play(id, from)
        returnTo = if (screen == Screen.VOD || screen == Screen.GUIDE) screen else Screen.HOME
        screen = Screen.LIVE
    }
    val addressPlayed by vm.addressPlayed.collectAsStateWithLifecycle()
    var addressShown by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(addressPlayed) {
        if (addressPlayed > addressShown) screen = Screen.LIVE
        addressShown = addressPlayed
    }
    val phoneStops by vm.phoneStops.collectAsStateWithLifecycle()
    var stopsShown by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(phoneStops) {
        if (phoneStops > stopsShown) screen = Screen.HOME
        stopsShown = phoneStops
    }

    // The first playlist is in: show its channels.
    val firstImport by vm.firstImport.collectAsStateWithLifecycle()
    var importShown by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(firstImport) {
        if (firstImport > importShown) {
            vm.section(Kind.LIVE)
            screen = Screen.LIVE
        }
        importShown = firstImport
    }

    // Before the full-screen return, so it also shows over the picture.
    ReminderBanner(vm) { watch(it) }
    ImportDialogs(vm)

    // All three are the full-screen player; they differ in which list lies over it.
    // The guide keeps its day, time and row while a channel chosen from it plays.
    val saved = rememberSaveableStateHolder()
    var backToGuide by rememberSaveable { mutableStateOf(false) }
    if (player) {
        TvLive(vm, grid = { screen = Screen.VOD }) {
            backToGuide = returnTo == Screen.GUIDE
            screen = returnTo
            returnTo = Screen.HOME
        }
        return
    }

    var exitAt by remember { mutableStateOf(0L) }
    val exitHint = tr("Press Back again to leave")
    LaunchedEffect(exitAt) {
        kotlinx.coroutines.delay(2500)
        vm.status.compareAndSet(exitHint, null)
    }
    // Leaving for the player ends the wait above, and the hint would stay.
    DisposableEffect(exitHint) { onDispose { vm.status.compareAndSet(exitHint, null) } }
    BackHandler {
        when {
            screen != Screen.HOME -> screen = Screen.HOME
            SystemClock.elapsedRealtime() - exitAt < 2500 -> (context as Activity).finish()
            else -> {
                exitAt = SystemClock.elapsedRealtime()
                vm.status.value = exitHint
            }
        }
    }

    val menu = remember { Screen.entries.associateWith { FocusRequester() } }
    // Also after a screen change started from the content: the focused item is gone, so park on the menu.
    // The poster screen takes the focus itself.
    LaunchedEffect(screen) {
        withFrameNanos {}
        if (screen != Screen.VOD && !(screen == Screen.GUIDE && backToGuide)) runCatching { menu.getValue(screen).requestFocus() }
    }
    val margin = if (settings.overscan) PaddingValues(horizontal = 40.dp, vertical = 24.dp) else PaddingValues(8.dp)

    val offered = Screen.entries.filter { (it != Screen.VOD || Kind.VOD in kinds) && (it != Screen.RADIO || Kind.RADIO in kinds) }
    Row(Modifier.fillMaxSize().padding(margin)) {
        // Entered at the screen that is open, not at whatever lies beside the item that was left.
        Column(
            Modifier.widthIn(170.dp, 230.dp).width(IntrinsicSize.Max)
                .focusProperties { enter = { if (screen in offered) menu.getValue(screen) else FocusRequester.Default } }.focusGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("QuackTV", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
            offered.forEach { item ->
                Surface(onClick = {
                    when (item) {
                        Screen.LIVE, Screen.GUIDE -> vm.section(Kind.LIVE)
                        Screen.VOD -> vm.section(Kind.VOD)
                        Screen.RADIO -> vm.section(Kind.RADIO)
                        else -> {}
                    }
                    backToGuide = false
                    // Opened from the menu, the guide starts at now.
                    if (item == Screen.GUIDE && screen != item) saved.removeState("guide")
                    screen = item
                }, modifier = Modifier.fillMaxWidth().focusRequester(menu.getValue(item)).testTag("menu-${item.name}")) {
                    MarkedText(item == screen, tr(item.label), Modifier.padding(horizontal = 8.dp, vertical = 12.dp), "   ")
                }
            }
        }
        // Down on the last row stays there; without this it jumps to a menu item lower on the screen.
        Box(
            Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp)
                .focusProperties { exit = { if (it == FocusDirection.Down) FocusRequester.Cancel else FocusRequester.Default } }.focusGroup(),
        ) {
            when (screen) {
                Screen.HOME -> TvHome(vm, { watch(it) }) { filter, group, kind ->
                    vm.section(kind)
                    vm.show(filter, group, kind)
                    returnTo = Screen.HOME
                    screen = if (kind == Kind.VOD && settings.posterGrid) Screen.VOD else Screen.LIVE
                }
                Screen.GUIDE -> saved.SaveableStateProvider("guide") { TvGuide(vm, restore = backToGuide) { watch(it) } }
                Screen.PLAYLISTS -> PlaylistsPane(vm, Modifier.fillMaxSize())
                Screen.SETTINGS -> {
                    val items = settingItems(vm)
                    val status by vm.status.collectAsStateWithLifecycle()
                    Column {
                        status?.let { Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.primary) }
                        val first = remember { FocusRequester() }
                        val top = items.indexOfFirst { it.onClick != null }
                        LazyColumn(Modifier.fillMaxSize().focusRestorer(first)) {
                            itemsIndexed(items) { i, item -> SettingLine(item, if (i == top) Modifier.focusRequester(first) else Modifier) }
                        }
                    }
                }
                Screen.VOD -> TvFilms(vm, found = { watch(it.id, it.section) }) { watch(it) }
                Screen.LIVE, Screen.RADIO -> {}
            }
        }
    }
}

@Composable
private fun Card(vm: AppViewModel, title: String, subtitle: String? = null, logo: String? = null, onClick: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    Surface(onClick = onClick, modifier = Modifier.width(210.dp).height(96.dp)) {
        Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (logo != null) {
                Logo(logo, title, settings.showLogos)
                Box(Modifier.width(10.dp))
            }
            Column {
                TvText(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                subtitle?.let { TvText(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun <T> Shelf(title: String, items: List<T>, card: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    Text(title, Modifier.padding(top = 16.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
    // The padding leaves room for the focused card to grow.
    LazyRow(Modifier.focusRestorer(), contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(items) { card(it) }
    }
}

@Composable
private fun TvHome(vm: AppViewModel, watch: (Long) -> Unit, browse: (Filter, String, Int) -> Unit) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val playlist by vm.playlistId.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val groups by vm.allGroups.collectAsStateWithLifecycle()
    val kinds by vm.kinds.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    // Also by [playlists], which change with a scheduled refresh: rows read before it can no longer be played.
    val recent by produceState(emptyList<ChannelRow>(), playlist, busy, playlists) { value = vm.rows(Filter.RECENT) }
    val favourites by produceState(emptyList<ChannelRow>(), playlist, busy, playlists) { value = vm.rows(Filter.FAVOURITES) }
    var categories by remember { mutableStateOf(false) }
    if (categories) CategoriesDialog(vm) { categories = false }
    val lastId by vm.lastWatched.collectAsStateWithLifecycle()
    val last by produceState<ChannelRow?>(null, lastId, busy) { value = lastId?.let { vm.row(it) } }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column {
                status?.let { Text(it, Modifier.announced()) }
                if (playlists.isEmpty()) FirstRun(vm, remote = true)
                Shelf(tr("Continue watching"), listOfNotNull(last)) { Card(vm, it.name, tr("Resume"), it.logo) { watch(it.id) } }
                Shelf(tr("Recently watched"), recent) { Card(vm, it.name, it.grp, it.logo) { watch(it.id) } }
                Shelf(tr("Favourites"), favourites) { Card(vm, it.name, it.grp, it.logo) { watch(it.id) } }
                for (kind in kinds) {
                    Shelf(tr("%s categories", sectionName(kind)), groups.filter { !it.hidden && it.kind == kind }) { g ->
                        Card(vm, g.grp, "${g.count}") { browse(Filter.GROUP, g.grp, kind) }
                    }
                }
                if (playlists.isNotEmpty()) {
                    Shelf(tr("Everything"), kinds) { kind -> Card(vm, allName(kind)) { browse(Filter.ALL, "", kind) } }
                }
                Shelf(tr("Manage"), if (groups.isEmpty()) emptyList() else listOf(tr("✎ Edit categories"))) { Card(vm, it) { categories = true } }
                if (playlists.size > 1) {
                    Shelf(tr("Playlists"), playlists) { p -> Card(vm, p.name, if (p.id == playlist) tr("In use") else null) { vm.selectPlaylist(p.id) } }
                }
            }
        }
    }
}

@Composable
private fun TvGuide(vm: AppViewModel, restore: Boolean, watch: (Long) -> Unit) {
    var search by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (restore) { withFrameNanos {}; runCatching { focus.requestFocus() } } }
    val browse by vm.browse.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    if (search) GuideSearchDialog(vm, { search = false; watch(it) }) { search = false }
    if (choosing) FilterChooser(vm, groups) { choosing = false }
    Column(Modifier.fillMaxSize()) {
        val clock = rememberGuideTime()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(tr("Search programmes")) { search = true }
            GuideDays(clock) { text, go -> TvButton(text, onClick = go) }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(filterName(browse.filter, browse.group, browse.kind) + " ▾", Modifier.widthIn(max = 260.dp)) { choosing = true }
            Text(tr("OK: watch, or details if later · hold OK: details · CH±: page"), style = MaterialTheme.typography.bodySmall)
        }
        GuideGrid(vm, Modifier.fillMaxSize().padding(top = 8.dp), channelWidth = 180.dp, spanSeconds = 3 * 3600L, rowHeight = 52.dp, clock = clock, focus = focus, onPlay = watch)
    }
}

/** Text with a bar in front when it is the current one; a screen reader hears "selected" and not the bar. */
@Composable
private fun MarkedText(selected: Boolean, text: String, modifier: Modifier, otherwise: String = "") = TvText(
    (if (selected) "▌ " else otherwise) + text,
    Modifier.clearAndSetSemantics { contentDescription = text.removeSuffix(" ▾"); if (selected) this.selected = true }.then(modifier),
    maxLines = 1, overflow = TextOverflow.Ellipsis,
)

@Composable
private fun TvButton(text: String, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier) {
        MarkedText(selected, text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
    }
}

/** What CH+ and CH- move through after a search: the whole section, not the category that was on screen. */
private val ChannelRow.section get() = ChannelQuery(playlistId, kind = kind)

/** The films screen: a switch, search and a category chooser above the posters. */
@Composable
@kotlin.OptIn(ExperimentalComposeUiApi::class)
private fun TvFilms(vm: AppViewModel, found: (ChannelRow) -> Unit, watch: (Long) -> Unit) {
    val browse by vm.browse.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    // The posters take the focus when they arrive; until then, and when there are none, the switch has it.
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
    if (choosing) FilterChooser(vm, groups) { choosing = false }
    if (searching) SearchDialog(vm, Kind.VOD, { searching = false; if (it.show) vm.openShow(it) else found(it) }) { searching = false }
    Column(Modifier.fillMaxSize()) {
        if (browse.show == null) {
            Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton(tr("Films"), Modifier.focusRequester(first), selected = !browse.series) { vm.showSeries(false) }
                TvButton(tr("Series"), selected = browse.series) { vm.showSeries(true) }
                TvButton(tr("List view")) { vm.update { it.copy(posterGrid = false) } }
                TvButton(tr("Search")) { searching = true }
                TvButton(filterName(browse.filter, browse.group, Kind.VOD) + " ▾", Modifier.weight(1f, fill = false)) { choosing = true }
            }
        }
        Titles(vm, Modifier.fillMaxSize(), grid = true, remote = true, cell = 120.dp, onSearch = { searching = true }, onCategory = { choosing = true }, onPlay = watch)
    }
}

private enum class Overlay { NONE, BANNER, CHANNELS, OPTIONS }

/** Full-screen live television. The video is always there; everything else lies on top and goes away. */
@Composable
private fun TvLive(vm: AppViewModel, grid: () -> Unit, exit: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    var overlay by remember { mutableStateOf(Overlay.NONE) }
    var digits by remember { mutableStateOf("") }
    var touched by remember { mutableIntStateOf(0) }
    val root = remember { FocusRequester() }
    val settings by vm.settings.collectAsStateWithLifecycle()

    // Nothing to show yet: open the list.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(300)
        if (vm.player.value.channel == null && !vm.starting) overlay = Overlay.CHANNELS
    }
    LaunchedEffect(overlay) {
        if (overlay == Overlay.NONE || overlay == Overlay.BANNER) {
            withFrameNanos {}
            runCatching { root.requestFocus() }
        }
    }
    // By playlist and key, so that a refresh does not bring the banner up again.
    LaunchedEffect(state.channel?.playlistId, state.channel?.key, state.channel?.url) {
        if (state.channel != null && overlay != Overlay.CHANNELS) overlay = Overlay.BANNER
        touched++
    }
    LaunchedEffect(overlay, touched) {
        if (overlay == Overlay.BANNER) {
            kotlinx.coroutines.delay(5000)
            overlay = Overlay.NONE
        }
    }
    LaunchedEffect(digits) {
        if (digits.isNotEmpty()) {
            kotlinx.coroutines.delay(1500)
            digits.toIntOrNull()?.let(vm::playNumber)
            digits = ""
        }
    }

    // Messages such as "No channel 12" or how an import went.
    val status by vm.status.collectAsStateWithLifecycle()
    LaunchedEffect(status) {
        kotlinx.coroutines.delay(4000)
        status?.let { vm.status.compareAndSet(it, null) }
    }

    BackHandler { if (overlay == Overlay.NONE) exit() else overlay = Overlay.NONE }
    if (overlay == Overlay.OPTIONS) OverVideo { PlaybackDialog(vm) { overlay = Overlay.NONE } }

    Box(
        Modifier.fillMaxSize()
            .testTag("tv-live")
            .onPreviewKeyEvent { event ->
                // While the list or options are open they handle the D-pad themselves.
                if (overlay == Overlay.CHANNELS || overlay == Overlay.OPTIONS) return@onPreviewKeyEvent false
                val action = remoteAction(event.key.nativeKeyCode, state.seekable) ?: return@onPreviewKeyEvent false
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                touched++
                when (action) {
                    // With nothing playing there is no banner to show: go to the list.
                    RemoteAction.ShowBanner -> overlay = if (overlay == Overlay.BANNER || state.channel == null) Overlay.CHANNELS else Overlay.BANNER
                    RemoteAction.ChannelList -> overlay = Overlay.CHANNELS
                    RemoteAction.QuickSettings -> overlay = Overlay.OPTIONS
                    RemoteAction.NextChannel -> vm.zap(1)
                    RemoteAction.PreviousChannel -> vm.zap(-1)
                    RemoteAction.LastChannel -> vm.playLastChannel()
                    RemoteAction.PlayPause -> { vm.engine.togglePause(); overlay = Overlay.BANNER }
                    RemoteAction.Stop -> { vm.engine.stop(); exit() }
                    is RemoteAction.Digit -> if (digits.length < 5) digits += action.value
                    is RemoteAction.Seek -> { vm.engine.seekBy(action.seconds * 1000L); overlay = Overlay.BANNER }
                }
                true
            }
            .focusRequester(root)
            .focusable(),
    ) {
        Video(vm, Modifier.fillMaxSize(), hint = overlay != Overlay.CHANNELS, messages = false)
        if (digits.isNotEmpty()) OverVideo {
            Text(
                digits, Modifier.align(Alignment.TopEnd).padding(40.dp).background(Color.Black.copy(alpha = 0.8f)).padding(20.dp),
                color = Color.White, style = MaterialTheme.typography.displaySmall,
            )
        }
        val boxScope = this
        OverVideo {
            with(boxScope) {
                if (overlay == Overlay.BANNER) Banner(vm, Modifier.align(Alignment.BottomCenter))
                if (overlay == Overlay.CHANNELS) ChannelOverlay(vm, grid) { overlay = Overlay.BANNER }
                // Over every overlay, and beside the channel list when that is open.
                val beside = if (overlay != Overlay.CHANNELS) 0.dp else listWidth(settings.overscan)
                Column(
                    Modifier.align(Alignment.TopCenter).padding(start = beside, top = 40.dp).widthIn(max = 560.dp).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    state.notice?.let { OverPicture(it) }
                    status?.let { OverPicture(it) }
                }
            }
        }
    }
}

@Composable
private fun Banner(vm: AppViewModel, modifier: Modifier) {
    val state by vm.player.collectAsStateWithLifecycle()
    val minute by vm.minute.collectAsStateWithLifecycle()
    val channel = state.channel ?: return
    val info by produceState<Pair<ChannelRow?, List<Airing>>>(null to emptyList(), channel.id, minute) {
        val row = vm.row(channel.id)
        value = row to row?.let { vm.nowNext(it) }.orEmpty()
    }
    val (row, airings) = info
    val settings by vm.settings.collectAsStateWithLifecycle()
    Row(modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.8f)).padding(horizontal = 48.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Logo(row?.logo, channel.name, settings.showLogos, 72.dp)
        Column(Modifier.padding(start = 20.dp).weight(1f)) {
            Text(
                if (channel.playlistId == 0L) channel.name else "${channel.number}  ${channel.name}", color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall,
            )
            val now = airings.firstOrNull()?.takeIf { it.start <= minute }
            if (now != null) {
                Text("${timeText(now.start)} – ${timeText(now.stop)}  ${now.title}", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ProgressLine(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(4.dp)) { progress(now, minute) }
            }
            airings.firstOrNull { it.start > minute }?.let {
                Text(tr("Next %s", "${timeText(it.start)}  ${it.title}"), color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SeekBar(vm, Modifier.padding(vertical = 8.dp), touch = false, color = Color.White)
        }
        Text(
            if (state.seekable) tr("◀ ▶ skip 10 s\nOK twice: list · ▼ options") else tr("◀ channels   options ▶"),
            Modifier.padding(start = 20.dp), color = Color.LightGray,
        )
    }
}

private fun listWidth(overscan: Boolean) = if (overscan) 484.dp else 460.dp

/** The channel list over the left of the picture, with the category chooser above it. */
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChannelOverlay(vm: AppViewModel, grid: () -> Unit, chosen: () -> Unit) {
    val channels = vm.channels.collectAsLazyPagingItems()
    val browse by vm.browse.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val playing by vm.player.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val current = remember { FocusRequester() }
    var menu by remember { mutableStateOf<ChannelRow?>(null) }
    var placed by remember { mutableStateOf(false) }
    // The row with the focus, to page from.
    var at by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    menu?.let { ChannelMenu(vm, it, onSearch = { searching = true }, onCategory = { choosing = true }) { menu = null } }

    val categories = remember(groups) { filters(groups) }
    if (choosing) FilterChooser(vm, groups) { choosing = false }
    if (searching) SearchDialog(vm, browse.kind, {
        searching = false
        if (it.show) vm.openShow(it) else {
            vm.play(it.id, it.section)
            chosen()
        }
    }) { searching = false }
    fun category(step: Int) {
        val at = categories.indexOfFirst { it.first == browse.filter && it.second == browse.group }.coerceAtLeast(0)
        val (filter, group) = categories[Math.floorMod(at + step, categories.size)]
        vm.show(filter, group)
    }

    // Start on the channel that is playing, or the first one.
    var target by remember { mutableIntStateOf(0) }
    val films = browse.kind == Kind.VOD
    LaunchedEffect(channels.itemCount > 0, browse) {
        // Films place the focus themselves.
        if (films || channels.itemCount == 0) return@LaunchedEffect
        val playingIndex = playing.channel?.let { vm.position(it.id) }?.coerceAtMost(channels.itemCount - 1) ?: 0
        target = playingIndex
        list.scrollToItem((playingIndex - 3).coerceAtLeast(0))
        withFrameNanos {}
        runCatching { current.requestFocus() }
        placed = true
    }

    val settings by vm.settings.collectAsStateWithLifecycle()
    // Clear of the edges a television may cut off; the panel grows by as much, so the names lose no room.
    val edge = if (settings.overscan) PaddingValues(start = 40.dp, top = 24.dp, end = 16.dp, bottom = 24.dp) else PaddingValues(16.dp)
    Column(
        Modifier.fillMaxHeight().width(listWidth(settings.overscan)).background(Color.Black.copy(alpha = 0.88f)).padding(edge).testTag("tv-channels")
            .onPreviewKeyEvent { event ->
                val page = when (event.key.nativeKeyCode) {
                    android.view.KeyEvent.KEYCODE_CHANNEL_UP, android.view.KeyEvent.KEYCODE_PAGE_UP -> -8
                    android.view.KeyEvent.KEYCODE_CHANNEL_DOWN, android.view.KeyEvent.KEYCODE_PAGE_DOWN -> 8
                    else -> 0
                }
                if (page != 0 && !films && channels.itemCount > 0) {
                    if (event.type == KeyEventType.KeyDown) {
                        val to = (at + page).coerceIn(0, channels.itemCount - 1)
                        at = to
                        target = to
                        scope.launch {
                            list.scrollToItem((to - 3).coerceAtLeast(0))
                            withFrameNanos {}
                            runCatching { current.requestFocus() }
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                val step = when (event.key.nativeKeyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (browse.show != null) return@onPreviewKeyEvent false
                // Left and right change category.
                if (event.type == KeyEventType.KeyDown) category(step)
                true
            },
    ) {
        if (browse.show == null) {
            Line(filterName(browse.filter, browse.group, browse.kind), value = "◀ ▾ ▶") { choosing = true }
            Line(searchName(browse.kind)) { searching = true }
        }
        if (films) {
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { withFrameNanos {}; runCatching { first.requestFocus() } }
            if (browse.show == null) {
                Line(tr("Films"), Modifier.focusRequester(first), selected = !browse.series) { vm.showSeries(false) }
                Line(tr("Series"), selected = browse.series) { vm.showSeries(true) }
                Line(tr("Grid view")) {
                    vm.update { it.copy(posterGrid = true) }
                    grid()
                }
            }
            Titles(vm, Modifier.weight(1f), grid = false, remote = true, onSearch = { searching = true }, onCategory = { choosing = true }) {
                vm.play(it)
                chosen()
            }
        } else if (channels.itemCount == 0) {
            val empty = remember { FocusRequester() }
            LaunchedEffect(Unit) { withFrameNanos {}; runCatching { empty.requestFocus() } }
            Line(tr("Nothing here"), Modifier.focusRequester(empty)) { vm.show(Filter.ALL) }
        }
        val rowSize = 56.dp * (LocalDensity.current.fontScale / LocalTextScale.current).coerceAtLeast(1f)
        if (!films) LazyColumn(Modifier.weight(1f).fillMaxWidth().focusRestorer(), state = list) {
            items(channels.itemCount) { index ->
                val row = channels[index]
                ChannelLine(
                    vm, row, (if (index == target) Modifier.focusRequester(current) else Modifier).onFocusChanged { if (it.hasFocus) at = index },
                    onLongClick = { menu = row }, height = rowSize,
                ) {
                    row?.let { vm.play(it.id) }
                    chosen()
                }
            }
        }
        Text(
            tr("◀ ▶ category · hold OK: search, favourites and more"), Modifier.padding(start = 8.dp, top = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
    }
}
