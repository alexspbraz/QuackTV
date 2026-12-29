package app.quacktv.ui

import app.quacktv.tr
import app.quacktv.R
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import android.view.accessibility.AccessibilityManager
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import app.quacktv.core.Kind
import app.quacktv.data.Airing
import app.quacktv.data.ChannelRow
import app.quacktv.data.Filter
import kotlinx.coroutines.flow.update

private fun tabOf(kind: Int) = when (kind) { Kind.VOD -> Tab.VOD; Kind.RADIO -> Tab.RADIO; else -> Tab.LIVE }
private val Tab.kind get() = when (this) { Tab.LIVE, Tab.GUIDE -> Kind.LIVE; Tab.VOD -> Kind.VOD; Tab.RADIO -> Kind.RADIO; else -> null }

private enum class Tab(val label: String, val icon: Int) {
    HOME("Home", R.drawable.ic_home), LIVE("Live", R.drawable.ic_live), VOD("Films", R.drawable.ic_films), RADIO("Radio", R.drawable.ic_radio),
    GUIDE("Guide", R.drawable.ic_guide), FAVOURITES("Favourites", R.drawable.ic_favourites), MORE("More", R.drawable.ic_more)
}

@Composable
fun MobileRoot(vm: AppViewModel, startFullscreen: Boolean, onVideoVisible: (Boolean) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var fullscreen by rememberSaveable { mutableStateOf(startFullscreen) }
    // Here, so that "More" opens where it was left.
    var moreSettings by rememberSaveable { mutableStateOf(false) }
    // The tab whose section was last applied.
    var applied by rememberSaveable { mutableStateOf(Tab.HOME) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    val videoVisible = fullscreen || tab == Tab.LIVE || tab == Tab.VOD || tab == Tab.RADIO
    LaunchedEffect(videoVisible) { onVideoVisible(videoVisible) }

    fun watch(id: Long) = vm.play(id) { kind -> tab = tabOf(kind) }
    val addressPlayed by vm.addressPlayed.collectAsStateWithLifecycle()
    var addressShown by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(addressPlayed) {
        if (addressPlayed > addressShown) fullscreen = true
        addressShown = addressPlayed
    }
    // The first playlist is in: show its channels.
    val firstImport by vm.firstImport.collectAsStateWithLifecycle()
    var importShown by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(firstImport) {
        if (firstImport > importShown) tab = Tab.LIVE
        importShown = firstImport
    }
    // Films and Radio appear only when the playlist has something for them.
    val kinds by vm.kinds.collectAsStateWithLifecycle()
    val tabs = Tab.entries.filter { (it != Tab.VOD || Kind.VOD in kinds) && (it != Tab.RADIO || Kind.RADIO in kinds) }
    LaunchedEffect(tab) {
        // Coming back from picture-in-picture is not a change of tab: it must not stop an address that plays.
        if (tab == applied && vm.browse.value.kind == (tab.kind ?: vm.browse.value.kind)) return@LaunchedEffect
        applied = tab
        tab.kind?.let(vm::section)
        // The guide has no search box, so what was typed in Live TV would thin it out unseen.
        if (tab == Tab.GUIDE) vm.browse.update { it.copy(search = "") }
    }

    // Before the full-screen return, so it also shows over the picture.
    ReminderBanner(vm) { watch(it) }
    ImportDialogs(vm)
    if (vm.pickingTv) CastDialog(vm) { vm.pickingTv = false }
    // Nothing is drawn here while the TV has the channel.
    val casting by vm.casting.collectAsStateWithLifecycle()
    LaunchedEffect(casting != null) { if (casting != null) fullscreen = false }
    if (fullscreen) {
        BackHandler { fullscreen = false }
        FullscreenPlayer(vm) { fullscreen = false }
        return
    }
    BackHandler(tab != Tab.HOME) { tab = Tab.HOME }

    val content: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
        CastBanner(vm)
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.HOME -> Home(vm, ::watch, allFavourites = { tab = Tab.FAVOURITES }, browse = { filter, group, kind ->
                    vm.section(kind)
                    vm.show(filter, group, kind)
                    tab = tabOf(kind)
                })
                Tab.LIVE, Tab.VOD, Tab.RADIO -> Live(vm) { fullscreen = true }
                Tab.GUIDE -> Guide(vm, ::watch)
                Tab.FAVOURITES -> Favourites(vm, ::watch)
                Tab.MORE -> More(vm, moreSettings) { moreSettings = it }
            }
        }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxSize().safeDrawingPadding()) {
            NavigationRail {
                // Taller than a phone on its side.
                Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                    // The icon's name is heard only where its label is not drawn.
                    tabs.forEach {
                        NavigationRailItem(tab == it, { tab = it }, { Icon(painterResource(it.icon), tr(it.label)) }, label = { Text(tr(it.label)) })
                    }
                }
            }
            content(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    // Seven would leave no room for their names. Favourites is then reached from Home, which lists them.
                    val bar = if (tabs.size > 6) tabs - Tab.FAVOURITES else tabs
                    bar.forEach {
                        NavigationBarItem(tab == it, { tab = it }, { Icon(painterResource(it.icon), tr(it.label)) }, label = { Text(tr(it.label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            },
        ) { padding -> content(Modifier.padding(padding).fillMaxSize()) }
    }
}

@Composable
private fun CastBanner(vm: AppViewModel) {
    val casting by vm.casting.collectAsStateWithLifecycle()
    val on = casting ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (on.ready) tr("%s on %s", on.name, on.device.name) else tr("Connecting to %s…", on.device.name),
                Modifier.weight(1f).announced(), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            TextButton({ vm.stopCasting() }) { Text(tr("Stop")) }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Home(vm: AppViewModel, watch: (Long) -> Unit, allFavourites: () -> Unit, browse: (Filter, String, Int) -> Unit) {
    val groups by vm.allGroups.collectAsStateWithLifecycle()
    val kinds by vm.kinds.collectAsStateWithLifecycle()
    var categories by remember { mutableStateOf(false) }
    if (categories) CategoriesDialog(vm) { categories = false }
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val playlist by vm.playlistId.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    val last by vm.lastWatched.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    // Also by [playlists], which change with a scheduled refresh: rows read before it can no longer be played.
    val recent by produceState(emptyList<ChannelRow>(), playlist, player.channel?.id, busy, playlists) { value = vm.rows(Filter.RECENT, 8) }
    val favourites by produceState(emptyList<ChannelRow>(), playlist, busy, playlists) { value = vm.rows(Filter.FAVOURITES, 8) }

    LazyColumn(Modifier.fillMaxSize()) {
        item { Text("QuackTV", Modifier.padding(16.dp), style = MaterialTheme.typography.headlineMedium) }
        status?.let { item { Text(it, Modifier.padding(horizontal = 16.dp).announced()) } }
        if (playlists.isEmpty()) item { FirstRun(vm) }
        else {
            last?.let { item { Line(tr("▶ Continue watching")) { watch(it) } } }
            if (playlists.size > 1) item {
                LazyRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(playlists, key = { it.id }) { Chip(it.id == playlist, { vm.selectPlaylist(it.id) }, it.name) }
                }
            }
            if (recent.isNotEmpty()) item { Heading(tr("Recently watched")) }
            items(recent, key = { "r${it.id}" }) { row -> ChannelLine(vm, row) { watch(row.id) } }
            if (favourites.isNotEmpty()) item { Heading(tr("Favourites")) }
            items(favourites, key = { "f${it.id}" }) { row -> ChannelLine(vm, row) { watch(row.id) } }
            if (favourites.isNotEmpty()) item { Line(tr("All favourites"), onClick = allFavourites) }
            for (kind in kinds) {
                item { Heading(sectionName(kind)) }
                item { Line(allName(kind)) { browse(Filter.ALL, "", kind) } }
                items(groups.filter { !it.hidden && it.kind == kind }, key = { "g$kind/${it.grp}" }) { g ->
                    Line(g.grp, value = "${g.count}") { browse(Filter.GROUP, g.grp, kind) }
                }
            }
            if (groups.isNotEmpty()) item { Line(tr("✎ Edit categories")) { categories = true } }
        }
    }
}

@Composable
private fun Filters(vm: AppViewModel) {
    val browse by vm.browse.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val vod = browse.kind == Kind.VOD
    var choosing by remember { mutableStateOf(false) }
    if (choosing) FilterChooser(vm, groups) { choosing = false }
    val shown = groups.filter { !it.hidden }
    val fixed = listOf(Filter.ALL to tr("All"), Filter.FAVOURITES to tr("Favourites"), Filter.RECENT to tr("Recent"), Filter.HIDDEN to tr("Hidden"))
    val before = if (vod) 2 else 0
    val chips = rememberLazyListState()
    LaunchedEffect(browse.filter, browse.group, vod, shown.isEmpty()) {
        val at = when (browse.filter) {
            Filter.ALL -> 0
            Filter.GROUP -> shown.indexOfFirst { it.grp == browse.group }.let { if (it < 0) return@LaunchedEffect else before + fixed.size + it }
            else -> before + fixed.indexOfFirst { it.first == browse.filter }
        }
        withFrameNanos {} // the chips must be measured
        val row = chips.layoutInfo
        // One already in view, such as the one just tapped, stays where it is.
        if (row.visibleItemsInfo.none { it.index == at && it.offset >= 0 && it.offset + it.size <= row.viewportEndOffset }) chips.animateScrollToItem(at)
    }
    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Outside the row that scrolls, so it is always at hand.
        AssistChip({ choosing = true }, { Text(tr("Category")) })
        LazyRow(Modifier.weight(1f), state = chips, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // One row for everything: a second would leave little room for the posters on a small phone.
            if (vod) {
                // Joined, so that it does not look like a second chosen filter beside "All".
                item {
                    SingleChoiceSegmentedButtonRow {
                        listOf(false to tr("Films"), true to tr("Series")).forEachIndexed { i, (series, name) ->
                            SegmentedButton(browse.series == series, { vm.showSeries(series) }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(name) }
                        }
                    }
                }
                item { AssistChip({ vm.update { it.copy(posterGrid = !it.posterGrid) } }, { Text(if (settings.posterGrid) tr("List view") else tr("Grid view")) }) }
            }
            items(fixed) { (filter, name) -> Chip(browse.filter == filter, { vm.show(filter) }, name) }
            items(shown, key = { it.grp }) { g ->
                val count = if (!vod) g.count else if (browse.series) g.shows else g.films
                Chip(browse.filter == Filter.GROUP && browse.group == g.grp, { vm.show(Filter.GROUP, g.grp) }, "${g.grp} ($count)")
            }
        }
    }
}

@Composable
private fun Channels(vm: AppViewModel, modifier: Modifier, watch: (Long) -> Unit) {
    val channels = vm.channels.collectAsLazyPagingItems()
    val browse by vm.browse.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf<ChannelRow?>(null) }
    menu?.let { ChannelMenu(vm, it) { menu = null } }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    if (playlists.isEmpty()) {
        Column(modifier.verticalScroll(rememberScrollState())) {
            status?.let { Text(it, Modifier.padding(16.dp).announced()) }
            FirstRun(vm)
        }
        return
    }
    // How an import went has been read by then. Not under the dialog that asks for a refused login again: it shows the same text.
    LaunchedEffect(status, busy) {
        val done = status
        if (done == null || busy) return@LaunchedEffect
        kotlinx.coroutines.delay(5000)
        if (vm.refused.value == null) vm.status.compareAndSet(done, null)
    }
    Column(modifier) {
        status?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).announced()) }
        // An open show has its own heading; searching and categories belong to the list it came from.
        if (browse.show == null) {
            Field(browse.search, searchName(browse.kind), Modifier.padding(horizontal = 12.dp)) { vm.browse.value = browse.copy(search = it) }
            Filters(vm)
        }
        if (browse.kind == Kind.VOD) {
            Titles(vm, Modifier.fillMaxSize(), grid = settings.posterGrid, remote = false, onPlay = watch)
        } else LazyColumn(Modifier.fillMaxSize().testTag("channels")) {
            if (channels.itemCount == 0 && channels.loadState.refresh is LoadState.NotLoading) item { Text(tr("Nothing here"), Modifier.padding(16.dp)) }
            if (channels.itemCount > 0) item {
                Text(
                    tr("Touch and hold a channel for more."), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
            items(channels.itemCount) { index ->
                val row = channels[index]
                ChannelLine(
                    vm, row, onLongClick = { menu = row },
                    trailing = {
                        if (row != null) StarButton(vm, row)
                    },
                ) { row?.let { watch(it.id) } }
            }
        }
    }
}

@Composable
private fun Live(vm: AppViewModel, fullscreen: () -> Unit) {
    // A split window can be wider than tall and still too narrow for the list (340dp) beside the player.
    val landscape = LocalConfiguration.current.let { it.orientation == Configuration.ORIENTATION_LANDSCAPE && it.screenWidthDp >= 520 }
    val picture: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            Video(vm, Modifier.fillMaxSize())
            val label = tr("Fullscreen")
            Box(
                Modifier.fillMaxSize().semantics { contentDescription = label }
                    .clickable(interactionSource = null, indication = null, role = Role.Button) { fullscreen() },
            )
        }
    }
    val browse by vm.browse.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    val films = browse.kind == Kind.VOD
    // Movable: when the picture appears the list moves in the layout but keeps its place.
    val list = remember { movableContentOf<Modifier> { modifier -> Channels(vm, modifier) { vm.play(it) } } }
    // The room the tab really has: the window height also counts bars and navigation.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tooShort = maxHeight < 300.dp
        // Choosing a channel here keeps the list on screen.
        if (player.channel == null) {
            // Nothing plays: the list gets the whole screen.
            list(Modifier.fillMaxSize())
        } else if (landscape) {
            Row(Modifier.fillMaxSize()) {
                list(Modifier.width(340.dp).fillMaxHeight())
                Column(Modifier.weight(1f)) {
                    picture(Modifier.fillMaxWidth().aspectRatio(16f / 9f, matchHeightConstraintsFirst = false))
                    NowPlaying(vm, fullscreen)
                }
            }
        } else {
            // Split screen and very small phones: leave the channel list room to be used.
            val height = LocalConfiguration.current.screenHeightDp
            // Same controls, drawn over the picture so they take no room from the list.
            val covered: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier) {
                    picture(Modifier.fillMaxSize())
                    Box(Modifier.align(Alignment.BottomCenter)) { OverVideo { Column(Modifier.background(Color.Black.copy(alpha = 0.6f))) { NowPlaying(vm, fullscreen, compact = true) } } }
                }
            }
            // Under 300dp no channel row fits below the search box and filters: the picture gets it all.
            if (tooShort) covered(Modifier.fillMaxSize())
            else Column(Modifier.fillMaxSize()) {
                // Posters need more room than lines.
                if (height >= if (films) 800 else 600) {
                    picture(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    NowPlaying(vm, fullscreen)
                } else {
                    covered(Modifier.fillMaxWidth().height((height / 3).dp))
                }
                list(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun rememberNowNext(vm: AppViewModel): Pair<ChannelRow?, List<Airing>> {
    val state by vm.player.collectAsStateWithLifecycle()
    val minute by vm.minute.collectAsStateWithLifecycle()
    val value by produceState<Pair<ChannelRow?, List<Airing>>>(null to emptyList(), state.channel?.id, minute) {
        val row = state.channel?.let { vm.row(it.id) }
        value = row to (row?.let { vm.nowNext(it) }.orEmpty())
    }
    return value
}

@Composable
private fun NowPlaying(vm: AppViewModel, fullscreen: () -> Unit, compact: Boolean = false) {
    val state by vm.player.collectAsStateWithLifecycle()
    val (row, airings) = rememberNowNext(vm)
    val channel = state.channel ?: return
    var playback by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<Airing?>(null) }
    if (playback) PlaybackDialog(vm) { playback = false }
    details?.let { ProgrammeDialog(vm, row, it, onPlay = { details = null }) { details = null } }
    SeekBar(vm, Modifier.padding(horizontal = 12.dp), touch = true)
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (!compact || airings.isEmpty()) Text(channel.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            airings.take(if (compact) 1 else airings.size).forEachIndexed { i, a ->
                TextButton({ details = a }) { Text("${timeText(a.start)} ${a.title}".let { if (i == 0) it else tr("Next %s", it) }, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        IconButton({ vm.engine.togglePause() }) {
            Icon(painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play), if (state.playing) tr("Pause") else tr("Play"))
        }
        IconButton({ playback = true }) { Icon(painterResource(R.drawable.ic_options), tr("Options")) }
        IconButton(fullscreen) { Icon(painterResource(R.drawable.ic_fullscreen), tr("Fullscreen")) }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FullscreenPlayer(vm: AppViewModel, exit: () -> Unit) {
    val context = LocalContext.current
    val activity = context as Activity
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val state by vm.player.collectAsStateWithLifecycle()
    var controls by remember { mutableStateOf(true) }
    var playback by remember { mutableStateOf(false) }
    val currentExit by rememberUpdatedState(exit)
    val (_, airings) = rememberNowNext(vm)

    DisposableEffect(Unit) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = -1f }
        }
    }
    // On a phone a wide picture turns the screen. It stays turned until the exit: between channels there is no picture.
    val phone = LocalConfiguration.current.smallestScreenWidthDp < 600
    var turned by remember { mutableStateOf(false) }
    if (phone && state.width > state.height) LaunchedEffect(Unit) { turned = true }
    if (turned) DisposableEffect(Unit) {
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity.requestedOrientation = before }
    }
    var used by remember { mutableIntStateOf(0) }
    // With a screen reader the controls stay: finding a button takes longer than they would last.
    val reader = remember { context.getSystemService(AccessibilityManager::class.java) }
    LaunchedEffect(controls, playback, used) {
        if (controls && !playback && !reader.isTouchExplorationEnabled) {
            kotlinx.coroutines.delay(5000)
            controls = false
        }
    }
    if (playback) OverVideo { PlaybackDialog(vm) { playback = false } }
    val status by vm.status.collectAsStateWithLifecycle()
    LaunchedEffect(status) {
        kotlinx.coroutines.delay(5000)
        status?.let { vm.status.compareAndSet(it, null) }
    }

    Box(Modifier.fillMaxSize().testTag("fullscreen")) {
        Video(vm, Modifier.fillMaxSize(), messages = false)
        // Gestures: tap shows controls; a vertical swipe on the left changes brightness, on the right volume,
        // and in the middle zaps.
        val label = if (controls) tr("Hide controls") else tr("Show controls")
        Box(
            Modifier.fillMaxSize()
                .semantics {
                    contentDescription = label
                    role = Role.Button
                    onClick { controls = !controls; true }
                }
                .pointerInput(Unit) { detectTapGestures(onTap = { controls = !controls }) }
                .pointerInput(Unit) {
                    var travelled = 0f
                    var side = 1
                    detectVerticalDragGestures(
                        onDragStart = {
                            travelled = 0f
                            side = when {
                                it.x < size.width / 3 -> 0
                                it.x > size.width * 2 / 3 -> 2
                                else -> 1
                            }
                        },
                        onDragEnd = { if (side == 1 && kotlin.math.abs(travelled) > size.height / 6) vm.zap(if (travelled < 0) 1 else -1) },
                    ) { _, delta ->
                        travelled += delta
                        val step = size.height / 20f
                        if (side == 2 && kotlin.math.abs(travelled) >= step) {
                            audio.adjustStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                if (travelled < 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                                AudioManager.FLAG_SHOW_UI,
                            )
                            travelled = 0f
                        }
                        if (side == 0) {
                            val attributes = activity.window.attributes
                            val now = if (attributes.screenBrightness < 0) 0.5f else attributes.screenBrightness
                            attributes.screenBrightness = (now - delta / size.height).coerceIn(0.01f, 1f)
                            activity.window.attributes = attributes
                        }
                    }
                },
        )
        // One column, clear of a camera cutout: the playback message and notices such as a change of version.
        Column(
            Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            state.notice?.let { OverPicture(it) }
            status?.let { OverPicture(it) }
        }
        if (controls) Box(Modifier.align(Alignment.BottomCenter)) {
            OverVideo {
                Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).safeDrawingPadding().padding(8.dp)) {
                    Text(state.channel?.name.orEmpty(), color = Color.White, style = MaterialTheme.typography.titleMedium)
                    airings.firstOrNull()?.let { Text("${timeText(it.start)} – ${timeText(it.stop)}  ${it.title}", color = Color.White) }
                    SeekBar(vm, touch = true, color = Color.White) { used++ }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (state.seekable) {
                            TextButton({ vm.engine.seekBy(-10_000); used++ }) { Text("-10 s") }
                            TextButton({ vm.engine.seekBy(10_000); used++ }) { Text("+10 s") }
                        }
                        TextButton({ vm.zap(-1); used++ }) { Text(tr("Previous")) }
                        TextButton({ vm.engine.togglePause(); used++ }) { Text(if (state.playing) tr("Pause") else tr("Play")) }
                        TextButton({ vm.engine.stop(); currentExit() }) { Text(tr("Stop")) }
                        TextButton({ vm.zap(1); used++ }) { Text(tr("Next")) }
                        TextButton({ playback = true }) { Text(tr("Options")) }
                        TextButton({ currentExit() }) { Text(tr("Exit")) }
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Guide(vm: AppViewModel, watch: (Long) -> Unit) {
    var search by remember { mutableStateOf(false) }
    if (search) GuideSearchDialog(vm, { search = false; watch(it) }) { search = false }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    Column(Modifier.fillMaxSize()) {
        val clock = rememberGuideTime()
        FlowRow {
            TextButton({ search = true }) { Text(tr("Search programmes")) }
            GuideDays(clock) { text, go -> TextButton(go) { Text(text) } }
        }
        Filters(vm)
        GuideGrid(
            vm, Modifier.fillMaxSize(), channelWidth = if (wide) 200.dp else 110.dp,
            spanSeconds = if (wide) 3 * 3600L else 3600L + 1800, rowHeight = 64.dp, clock = clock, onPlay = watch,
        )
    }
}

@Composable
private fun Favourites(vm: AppViewModel, watch: (Long) -> Unit) {
    val channels = vm.favourites.collectAsLazyPagingItems()
    var menu by remember { mutableStateOf<ChannelRow?>(null) }
    menu?.let {
        // Reordering is offered while the favourites list is the one being browsed.
        ChannelMenu(vm, it) { menu = null }
    }
    LaunchedEffect(Unit) { vm.show(Filter.FAVOURITES) }
    DisposableEffect(Unit) { onDispose { vm.show(Filter.ALL) } }
    LazyColumn(Modifier.fillMaxSize()) {
        item { Heading(if (channels.itemCount == 0) tr("No favourites yet. Tap the star next to a channel.") else tr("Favourites")) }
        items(channels.itemCount) { index ->
            val row = channels[index]
            ChannelLine(vm, row, onLongClick = { menu = row }) { row?.let { watch(it.id) } }
        }
    }
}

@Composable
private fun More(vm: AppViewModel, settings: Boolean, page: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(!settings, { page(false) }, tr("Playlists"))
            Chip(settings, { page(true) }, tr("Settings"))
        }
        if (settings) {
            val items = settingItems(vm)
            val status by vm.status.collectAsStateWithLifecycle()
            LazyColumn {
                status?.let { item { Text(it, Modifier.padding(16.dp).announced()) } }
                items(items) { SettingLine(it) }
            }
        } else {
            PlaylistsPane(vm)
        }
    }
}
