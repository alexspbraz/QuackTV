package app.quacktv.ui

import app.quacktv.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.paging.LoadState
import app.quacktv.data.Filter
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import app.quacktv.core.GuideCursor
import app.quacktv.core.Slot
import app.quacktv.data.Airing
import app.quacktv.data.ChannelRow
import android.view.KeyEvent as Keys

private const val HALF_HOUR = 1800L

/** The moment the guide's cursor is on, and where its timeline starts. */
class GuideTime(time: Long, start: Long) {
    var time by mutableLongStateOf(time)
    var start by mutableLongStateOf(start)

    fun now() {
        time = System.currentTimeMillis() / 1000
        start = time - time % HALF_HOUR
    }

    fun day(days: Int) {
        start = GuideCursor.day(start, days, System.currentTimeMillis() / 1000)
        time = start
    }
}

@Composable
fun rememberGuideTime(): GuideTime =
    rememberSaveable(saver = listSaver({ listOf(it.time, it.start) }, { GuideTime(it[0], it[1]) })) { GuideTime(0, 0).apply { now() } }

/** Now and the days around, drawn with each interface's own [button]. */
@Composable
fun GuideDays(clock: GuideTime, button: @Composable (String, () -> Unit) -> Unit) {
    button(tr("Now")) { clock.now() }
    button(tr("Previous day")) { clock.day(-1) }
    button(tr("Next day")) { clock.day(1) }
}

/**
 * The timeline guide: channels down, time across. One focus target for the whole grid with its own cursor,
 * which keeps D-pad movement predictable at any list size. Touch drags the time and taps programmes.
 */
@Composable
fun GuideGrid(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    channelWidth: Dp,
    spanSeconds: Long,
    rowHeight: Dp,
    clock: GuideTime,
    focus: FocusRequester = remember { FocusRequester() },
    onPlay: (Long) -> Unit,
) {
    val channels = vm.channels.collectAsLazyPagingItems()
    val minute by vm.minute.collectAsStateWithLifecycle()
    // Larger text from the device needs more room. The TV's own enlargement is already in the sizes given.
    val scale = (LocalDensity.current.fontScale / LocalTextScale.current).coerceAtLeast(1f)
    val rowSize = rowHeight * scale
    val nameWidth = (channelWidth * scale).coerceAtMost(maxOf(channelWidth, (LocalConfiguration.current.screenWidthDp * 0.4f).dp))
    val empty = channels.itemCount == 0 && channels.loadState.refresh is LoadState.NotLoading
    // Set when "show all" was chosen: its line goes away and the grid takes the focus.
    var refill by remember { mutableStateOf(false) }
    LaunchedEffect(empty) {
        if (!empty && refill) {
            withFrameNanos {}
            runCatching { focus.requestFocus() }
            refill = false
        }
    }
    val list = rememberLazyListState()
    var row by rememberSaveable { mutableIntStateOf(0) }
    var time by clock::time
    var start by clock::start
    var focused by remember { mutableStateOf(false) }
    var longPress by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<Pair<ChannelRow, Airing>?>(null) }
    val loaded = remember { mutableStateMapOf<Long, List<Airing>>() }

    details?.let { (channel, airing) ->
        ProgrammeDialog(vm, channel, airing, onPlay = { details = null; onPlay(channel.id) }) { details = null }
    }

    fun current(): ChannelRow? = if (row in 0 until channels.itemCount) channels[row] else null
    fun slots() = current()?.let { loaded[it.id] }.orEmpty().map { Slot(it.start, it.stop) }
    fun airingAtCursor() = current()?.let { c -> loaded[c.id]?.firstOrNull { time >= it.start && time < it.stop }?.let { c to it } }

    fun moveTime(to: Long) {
        val now = System.currentTimeMillis() / 1000
        time = to.coerceIn(now - 86_400, now + 7 * 86_400)
        if (time < start) start = time - time % HALF_HOUR
        if (time >= start + spanSeconds - HALF_HOUR) start = time - time % HALF_HOUR - spanSeconds / 2
    }

    // Another category may be shorter than the row the cursor was on.
    LaunchedEffect(channels.itemCount) { if (channels.itemCount in 1..row) row = channels.itemCount - 1 }
    LaunchedEffect(row, channels.itemCount > 0) {
        // Coming back to the guide, the rows are not laid out yet.
        if (list.layoutInfo.visibleItemsInfo.isEmpty()) withFrameNanos {}
        val visible = list.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull()?.index ?: 0
        val full = (visible.size - 1).coerceAtLeast(1)
        if (row <= first) list.scrollToItem((row - 1).coerceAtLeast(0))
        else if (row >= first + full - 1) list.scrollToItem((row - full + 2).coerceAtLeast(0))
    }

    Column(
        modifier
            .testTag("guide")
            .focusRequester(focus)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                // The "show all" line has the focus then, and the remote must be able to leave it.
                if (empty) return@onKeyEvent false
                val code = event.key.nativeKeyCode
                val down = event.type == KeyEventType.KeyDown
                val ok = code == Keys.KEYCODE_DPAD_CENTER || code == Keys.KEYCODE_ENTER
                if (ok) {
                    // Short press plays what is on, or shows a programme still to come; holding always shows it.
                    if (down && event.nativeKeyEvent.repeatCount == 0) longPress = false
                    else if (down && !longPress) {
                        longPress = true
                        details = airingAtCursor()
                    } else if (!down && !longPress) {
                        val coming = airingAtCursor()?.takeIf { it.second.start > System.currentTimeMillis() / 1000 }
                        if (coming != null) details = coming else current()?.let { onPlay(it.id) }
                    }
                    return@onKeyEvent true
                }
                if (!down) return@onKeyEvent false
                when (code) {
                    // At the top, let focus leave the grid upwards.
                    Keys.KEYCODE_DPAD_UP -> if (row == 0) false else { row--; true }
                    Keys.KEYCODE_DPAD_DOWN -> { row = (row + 1).coerceAtMost((channels.itemCount - 1).coerceAtLeast(0)); true }
                    Keys.KEYCODE_CHANNEL_UP, Keys.KEYCODE_PAGE_UP -> { row = (row - 8).coerceAtLeast(0); true }
                    Keys.KEYCODE_CHANNEL_DOWN, Keys.KEYCODE_PAGE_DOWN -> { row = (row + 8).coerceAtMost((channels.itemCount - 1).coerceAtLeast(0)); true }
                    Keys.KEYCODE_DPAD_RIGHT -> { moveTime(GuideCursor.right(slots(), time)); true }
                    Keys.KEYCODE_DPAD_LEFT -> {
                        // Nothing earlier to see: let focus move left, to the menu.
                        val to = GuideCursor.back(slots(), time, start, System.currentTimeMillis() / 1000)
                        if (to != null) moveTime(to)
                        to != null
                    }
                    Keys.KEYCODE_INFO, Keys.KEYCODE_MENU -> { details = airingAtCursor(); true }
                    else -> false
                }
            }
            // With no rows there is nothing to point at, and the line below must get the focus.
            .focusable(!empty),
    ) {
        // Where the remote's cursor is, for a screen reader: moving it changes only colours.
        if (focused) current()?.let { channel ->
            val at = airingAtCursor()?.second
            val said = if (at == null) "${channel.name}, ${timeText(time)}, ${tr("No guide")}"
            else "${channel.name}, ${timeText(at.start)} – ${timeText(at.stop)}, ${at.title}"
            Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = said })
        }
        // Time header
        Row(Modifier.fillMaxWidth().height(32.dp * scale), verticalAlignment = Alignment.CenterVertically) {
            Text(
                dayText(start), Modifier.width(nameWidth).padding(start = 8.dp), color = MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            )
            val steps = (spanSeconds / HALF_HOUR).toInt()
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.align(Alignment.CenterStart)) {
                    repeat(steps) { Text(timeText(start + it * HALF_HOUR), Modifier.weight(1f), maxLines = 1) }
                }
                // Where now is. Kept out of the rows, where a line would run through the titles.
                if (minute >= start && minute < start + spanSeconds) {
                    Box(Modifier.align(Alignment.BottomStart).offset(x = maxWidth * ((minute - start).toFloat() / spanSeconds)).width(2.dp).height(6.dp).background(Color.Red))
                }
            }
        }
        if (empty) Line(tr("Nothing here: show all channels")) { refill = true; vm.show(Filter.ALL) }
        var drag by remember { mutableFloatStateOf(0f) }
        val stepPixels = with(LocalDensity.current) { 80.dp.toPx() }
        LazyColumn(
            Modifier.fillMaxSize().draggable(
                rememberDraggableState { delta ->
                    drag += delta
                    while (drag > stepPixels) { start -= HALF_HOUR; drag -= stepPixels }
                    while (drag < -stepPixels) { start += HALF_HOUR; drag += stepPixels }
                },
                Orientation.Horizontal,
            ),
            state = list,
        ) {
            items(channels.itemCount) { index ->
                val channel = channels[index]
                // Programmes are fetched in six-hour blocks, so scrolling in time does not query on every step.
                val block = start - start % (6 * 3600)
                val airings by produceState(emptyList<Airing>(), channel, block) {
                    if (channel != null) {
                        value = vm.schedule(channel, block - 3600, block + 18 * 3600)
                        // Only the rows around the cursor are ever looked up here.
                        if (loaded.size > 100) loaded.clear()
                        loaded[channel.id] = value
                    }
                }
                Row(Modifier.fillMaxWidth().height(rowSize).padding(vertical = 1.dp)) {
                    Box(
                        Modifier.width(nameWidth).fillMaxHeight()
                            .background(if (focused && index == row) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(enabled = channel != null) { channel?.let { onPlay(it.id) } }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(channel?.let { "${it.number}  ${it.name}" } ?: "…", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                        val perSecond = maxWidth / spanSeconds.toFloat()
                        val selected = focused && index == row
                        var covered = false
                        for (a in airings) {
                            if (a.stop <= start || a.start >= start + spanSeconds) continue
                            val on = selected && time >= a.start && time < a.stop
                            if (on) covered = true
                            val from = maxOf(a.start, start)
                            val live = minute >= a.start && minute < a.stop
                            val width = (perSecond * (minOf(a.stop, start + spanSeconds) - from).toFloat() - 2.dp).coerceAtLeast(1.dp)
                            val said = "${a.title}, ${timeText(a.start)} – ${timeText(a.stop)}, ${channel?.name.orEmpty()}" +
                                if (live) ", " + tr("On now") else ""
                            Box(
                                Modifier.offset(x = perSecond * (from - start).toFloat())
                                    .width(width)
                                    .fillMaxHeight()
                                    .background(
                                        when {
                                            on -> Accent
                                            live -> MaterialTheme.colorScheme.secondaryContainer
                                            else -> MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        RoundedCornerShape(4.dp),
                                    )
                                    .clickable { if (channel != null) details = channel to a }
                                    // A sliver too narrow for its title still has a name for a screen reader.
                                    .semantics { contentDescription = said }
                                    // Besides the tint, which alone is faint: what is on now has an outline.
                                    .border(if (live && !on) 1.dp else 0.dp, if (live && !on) MaterialTheme.colorScheme.onSurfaceVariant else Color.Transparent, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    a.title, maxLines = if (width < 96.dp) 1 else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        if (airings.none { it.stop > start && it.start < start + spanSeconds }) {
                            Text(tr("No guide"), Modifier.align(Alignment.CenterStart).padding(start = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (selected && !covered) Box(Modifier.fillMaxSize().border(2.dp, Accent))
                        // How far the programme on air has got, under its title.
                        airings.firstOrNull { minute >= it.start && minute < it.stop }?.takeIf { minute > start && it.start < start + spanSeconds }?.let {
                            val from = maxOf(it.start, start)
                            val to = minOf(minute, start + spanSeconds)
                            Box(
                                Modifier.align(Alignment.BottomStart).offset(x = perSecond * (from - start).toFloat())
                                    .width(perSecond * (to - from).toFloat()).height(2.dp).background(Color.Red),
                            )
                        }
                    }
                }
            }
        }
    }
}
