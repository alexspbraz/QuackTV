package app.quacktv.ui

import app.quacktv.tr
import app.quacktv.Language
import android.view.LayoutInflater
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.runtime.key
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.LayoutDirection
import app.quacktv.R
import app.quacktv.core.Kind
import app.quacktv.data.Airing
import app.quacktv.playback.PlayerState
import app.quacktv.data.ChannelRow
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Each accent as a shade for the dark theme and one for the light theme. The desktop app has the same list. */
val ACCENTS: Map<String, Pair<Color, Color>> = linkedMapOf(
    "Gold" to (Color(0xFFFFC83D) to Color(0xFF8A5A00)),
    "Blue" to (Color(0xFF6CB6FF) to Color(0xFF0A5CAD)),
    "Green" to (Color(0xFF6FD68A) to Color(0xFF1B6E34)),
    "Teal" to (Color(0xFF4FD1C5) to Color(0xFF00695C)),
    "Purple" to (Color(0xFFC3A6FF) to Color(0xFF6A3FB5)),
    "Pink" to (Color(0xFFFF8FB3) to Color(0xFFA8285C)),
)

/** The chosen accent, in the shade that suits the current theme. */
val Accent: Color @Composable get() = MaterialTheme.colorScheme.primary

private val LocalAccentName = staticCompositionLocalOf { "Gold" }

private fun colours(light: Boolean, name: String): ColorScheme {
    val shades = ACCENTS[name] ?: ACCENTS.getValue("Gold")
    return if (light) {
        // Lighter than this and a selected row cannot be told from the grey page; darker and its small text drops below 4.5:1.
        val tint = lerp(shades.second, Color.White, 0.6f)
        lightColorScheme(
            primary = shades.second, onPrimary = Color.White, secondaryContainer = tint, onSecondaryContainer = Color(0xFF16181D),
            primaryContainer = tint, onPrimaryContainer = Color(0xFF16181D),
            // A soft grey: the Material defaults are close to white.
            background = Color(0xFFDFE1E5), onBackground = Color(0xFF16181D),
            surface = Color(0xFFDFE1E5), onSurface = Color(0xFF16181D),
            surfaceVariant = Color(0xFFD1D4DA), onSurfaceVariant = Color(0xFF444A55),
            surfaceContainer = Color(0xFFE6E7EB), surfaceContainerHigh = Color(0xFFE9EAEE),
            secondary = shades.second, outlineVariant = Color(0xFFAEB3BD),
        )
    } else {
        val tint = lerp(shades.first, Color(0xFF0E1116), 0.8f)
        darkColorScheme(
            primary = shades.first, onPrimary = Color.Black, secondaryContainer = tint, onSecondaryContainer = Color.White,
            primaryContainer = tint, onPrimaryContainer = Color.White,
            background = Color(0xFF0E1116), onBackground = Color(0xFFE8EAED),
            surface = Color(0xFF0E1116), onSurface = Color(0xFFE8EAED),
            surfaceVariant = Color(0xFF1B2029), onSurfaceVariant = Color(0xFFB4BAC4),
            surfaceContainer = Color(0xFF161A22), surfaceContainerHigh = Color(0xFF1B2029),
            secondary = shades.first, outlineVariant = Color(0xFF2A2F3A),
        )
    }
}

@Composable
fun QuackTheme(lightTheme: Boolean, accent: String, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAccentName provides accent) {
        MaterialTheme(colorScheme = colours(lightTheme, accent)) {
            Surface(color = MaterialTheme.colorScheme.background, content = content)
        }
    }
}

/** How much larger than usual the text is: a television is read from the sofa. */
val LocalTextScale = staticCompositionLocalOf { 1f }

/** Applies [LocalTextScale]. A dialog has a window of its own, which starts again from the device's text size. */
@Composable
fun Scaled(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * LocalTextScale.current), content = content)
}

/** A screen reader reads this text out when it appears or changes. */
fun Modifier.announced() = semantics { liveRegion = LiveRegionMode.Polite }

/** Behind a progress bar: Material's own is the tint of a selected row, on which it cannot be seen. */
private val track: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)

@Composable
fun ProgressLine(modifier: Modifier, progress: () -> Float) = LinearProgressIndicator(progress, modifier, trackColor = track, drawStopIndicator = {})

/** Panels drawn over the picture are dark in both themes. */
@Composable
fun OverVideo(content: @Composable () -> Unit) {
    val scheme = colours(false, LocalAccentName.current)
    MaterialTheme(colorScheme = scheme) { CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content) }
}

fun sectionName(kind: Int) = when (kind) { Kind.VOD -> tr("Films & series"); Kind.RADIO -> tr("Radio & Music"); else -> tr("Live TV") }
fun allName(kind: Int) = when (kind) { Kind.VOD -> tr("All films & series"); Kind.RADIO -> tr("All radio & music"); else -> tr("All channels") }

private val clock: DateTimeFormatter get() = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Language.locale)
private val day: DateTimeFormatter get() = DateTimeFormatter.ofPattern("EEE d MMM", Language.locale)

fun timeText(seconds: Long): String = clock.format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))
fun dayText(seconds: Long): String = day.format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))
fun progress(airing: Airing, now: Long): Float =
    if (airing.stop <= airing.start) 0f else ((now - airing.start).toFloat() / (airing.stop - airing.start)).coerceIn(0f, 1f)

/** A bright outline on whatever the remote or keyboard is pointing at. */
@Composable
fun Modifier.focusRing(radius: Dp = 8.dp): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }
        .border(if (focused) 3.dp else 0.dp, if (focused) Accent else Color.Transparent, RoundedCornerShape(radius))
        .background(if (focused) Accent.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(radius))
}

/** Symbols in front of a title that a screen reader should not spell out; ticks are announced as "selected". */
private val glyphs = charArrayOf('‹', '▶', '✎', '＋', '☑', '☐', ' ')

/** One clickable, focusable line: used by lists and dialogs on both platforms. */
@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun Line(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    /** For an on/off line: a screen reader calls it a switch. */
    checked: Boolean? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().focusRing().clip(RoundedCornerShape(8.dp))
            // A fill, not coloured text: accent on the focus tint is too faint to read in the light theme.
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .markedIf(selected, Accent)
            .semantics {
                if (selected) this.selected = true
                if (checked != null) {
                    role = Role.Switch
                    toggleableState = ToggleableState(checked)
                }
            }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            title, Modifier.weight(1f).semantics { contentDescription = title.trimStart(*glyphs) }, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
        if (value != null) Text(
            value, color = MaterialTheme.colorScheme.onSurfaceVariant,
            // A value that is only arrows is a hint for the eye.
            modifier = Modifier.padding(start = 12.dp).then(if (value.any(Char::isLetterOrDigit)) Modifier else Modifier.clearAndSetSemantics {}),
        )
    }
}

@Composable
fun StarButton(vm: AppViewModel, row: ChannelRow) = IconButton({ vm.toggleFavourite(row) }) {
    Icon(
        painterResource(if (row.favourite) R.drawable.ic_favourites else R.drawable.ic_favourite_add),
        if (row.favourite) tr("Remove from favourites") else tr("Add to favourites"), tint = Accent,
    )
}

@Composable
fun Logo(url: String?, name: String, show: Boolean, size: Dp = 48.dp) {
    if (!show) return
    Box(
        Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        var loaded by remember(url) { mutableStateOf(false) }
        // Initials stand in until the picture arrives; logos are often transparent.
        if (!loaded) Text(name.take(2).uppercase(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (url != null) {
            AsyncImage(url, contentDescription = null, Modifier.size(size), contentScale = ContentScale.Fit, onSuccess = { loaded = true })
        }
    }
}

/** A bar at the start of the chosen or playing line: its tint alone is faint. */
private fun Modifier.markedIf(on: Boolean, colour: Color) = if (!on) this else drawBehind {
    val width = 4.dp.toPx()
    drawRect(colour, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f, 0f), Size(width, size.height))
}

private fun Modifier.rowDivider(colour: Color) = drawBehind {
    drawLine(colour, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
}

/** A channel with what is on now. A null row is a placeholder that Paging has not loaded yet. */
@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChannelLine(
    vm: AppViewModel,
    row: ChannelRow?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
    height: Dp = 72.dp,
    onClick: () -> Unit,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val minute by vm.minute.collectAsStateWithLifecycle()
    val playing by vm.playingId.collectAsStateWithLifecycle()
    val now by produceState<Airing?>(null, row, minute, settings.guideOffsetHours) {
        value = row?.let { vm.nowNext(it).firstOrNull() }?.takeIf { it.start <= minute }
    }
    val current = row != null && playing == row.id
    Row(
        modifier.fillMaxWidth().height(height).rowDivider(MaterialTheme.colorScheme.outlineVariant).focusRing().clip(RoundedCornerShape(8.dp))
            .background(if (current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .markedIf(current, Accent)
            // Placeholders stay focusable, so a held D-pad key never loses its place.
            .combinedClickable(
                onClick = { if (row != null) onClick() }, onLongClick = onLongClick,
                onLongClickLabel = if (onLongClick != null && row?.show == false) tr("Channel menu") else null,
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row == null) {
            Text("…")
            return@Row
        }
        // Wide enough for five digits.
        Text("${row.number}", Modifier.width(56.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
        Logo(row.logo, row.name, settings.showLogos)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                (if (row.favourite) "★ " else "") + row.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
            )
            now?.let {
                Text(
                    "${timeText(it.start)} ${it.title}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ProgressLine(Modifier.fillMaxWidth().padding(top = 3.dp).height(3.dp)) { progress(it, minute) }
            }
        }
        trailing()
    }
}

fun durationText(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Whether what plays has a length to move around in. */
val PlayerState.seekable get() = channel?.kind == Kind.VOD && !live

/**
 * Position and length of a film. With [touch] it can be dragged to jump; without, it only shows (a remote
 * skips with Left and Right).
 */
@Composable
fun SeekBar(vm: AppViewModel, modifier: Modifier = Modifier, touch: Boolean, color: Color = Color.Unspecified, onUse: () -> Unit = {}) {
    val state by vm.player.collectAsStateWithLifecycle()
    if (!state.seekable) return
    val progress by produceState(vm.engine.progress(), state.channel?.id) {
        while (true) {
            value = vm.engine.progress()
            kotlinx.coroutines.delay(500)
        }
    }
    val (position, duration) = progress
    if (duration <= 0) return
    var drag by remember(state.channel?.id) { mutableStateOf<Float?>(null) }
    val fraction = drag ?: (position.toFloat() / duration).coerceIn(0f, 1f)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(durationText(drag?.let { (it * duration).toLong() } ?: position), color = color)
        if (touch) {
            Slider(
                fraction,
                { drag = it; onUse() },
                Modifier.weight(1f).padding(horizontal = 12.dp).testTag("seek"),
                onValueChangeFinished = {
                    drag?.let { vm.engine.seekTo((it * duration).toLong()) }
                    drag = null
                },
            )
        } else {
            ProgressLine(Modifier.weight(1f).padding(horizontal = 12.dp).height(6.dp)) { fraction }
        }
        Text(durationText(duration), color = color)
    }
}

/** A filter chip whose chosen state also has an outline: the tint alone is faint. */
@Composable
fun Chip(selected: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier) = FilterChip(
    selected, onClick, { Text(label) }, modifier,
    border = FilterChipDefaults.filterChipBorder(enabled = true, selected = selected, // Not the accent: that is what the remote's focus looks like.
    selectedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant, selectedBorderWidth = 2.dp),
)

/** A line of text on the picture, read out by a screen reader. */
@Composable
fun OverPicture(text: String, modifier: Modifier = Modifier) = Text(
    text, color = Color.White,
    modifier = modifier.announced().background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(8.dp)).padding(12.dp),
)

/**
 * The video picture with subtitles, buffering spinner and status message. Controls are drawn by each interface.
 * [hint]: say to choose a channel when nothing plays.
 */
@OptIn(UnstableApi::class)
@Composable
fun Video(vm: AppViewModel, modifier: Modifier = Modifier, hint: Boolean = true, messages: Boolean = true) {
    val state by vm.player.collectAsStateWithLifecycle()
    val player by vm.engine.player.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    OverVideo {
        Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
            // A new surface when the player asks for one, or the kind chosen in Settings changes.
            val renewals by vm.engine.surfaces.collectAsStateWithLifecycle()
            val texture = settings.textureView && !state.licensed
            key(renewals, texture) {
                AndroidView(
                    factory = { context ->
                        // The view has no parent yet, so there are no layout params to inherit.
                        @Suppress("InflateParams")
                        (if (texture) LayoutInflater.from(context).inflate(R.layout.player_texture, null) as PlayerView else PlayerView(context)).apply {
                            useController = false
                            // The surface must not take the remote's focus.
                            isFocusable = false
                            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                        }
                    },
                    update = { view ->
                        view.player = player
                        view.keepScreenOn = state.playing || state.buffering || state.retrying
                        view.resizeMode = when (settings.aspect) {
                            1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                        // A forced shape: the frame takes it and the picture fills the frame. Posted, so it follows
                        // the view's own update from the video size.
                        view.post {
                            val frame = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
                            val forced = when (settings.aspect) { 3 -> 16f / 9f; 4 -> 4f / 3f; 5 -> 21f / 9f; else -> null }
                            val natural = if (state.width > 0 && state.height > 0) state.width.toFloat() / state.height else 0f
                            frame?.setAspectRatio(forced ?: natural)
                        }
                        view.subtitleView?.setFractionalTextSize(0.0533f * settings.subtitlePercent / 100f)
                    },
                    onRelease = { it.player = null },
                    modifier = Modifier.matchParentSize(),
                )
            }
            if (state.buffering) CircularProgressIndicator(color = Accent)
            val showInfo by vm.engine.showInfo.collectAsStateWithLifecycle()
            if (showInfo && (state.playing || state.buffering)) {
                var rows by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
                LaunchedEffect(Unit) {
                    while (true) {
                        rows = vm.engine.info()
                        kotlinx.coroutines.delay(1000)
                    }
                }
                if (rows.isNotEmpty()) {
                    val style = MaterialTheme.typography.bodySmall
                    Row(
                        Modifier.align(Alignment.TopStart).padding(12.dp)
                            .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Two columns of single lines, so label and value stay level.
                        Column {
                            rows.forEach { Text(it.first, color = Color.LightGray, style = style, maxLines = 1) }
                        }
                        Column(Modifier.weight(1f, fill = false)) {
                            rows.forEach { Text(it.second, color = Color.White, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
            // At the top: the banner, the channel list and the phone's controls all come from below or the side.
            if (messages) state.notice?.let { OverPicture(it, Modifier.align(Alignment.TopCenter).padding(24.dp)) }
            if (hint && state.channel == null) Text(tr("Choose a channel"), color = Color.Gray)
            // Radio has no picture; show what is on instead of a black screen.
            state.channel?.takeIf { it.kind == Kind.RADIO && state.width == 0 }?.let {
                Text("♫  ${it.name}", color = Accent, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(24.dp))
            }
        }
    }
}
