package app.quacktv.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.quacktv.core.Paired
import app.quacktv.core.PairingServer
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import android.provider.Settings as AndroidSettings
import app.quacktv.core.TvLink
import app.quacktv.cast.discover
import app.quacktv.cast.CastDevice
import app.quacktv.canStartOnBoot
import android.widget.Toast
import android.content.Context
import app.quacktv.core.UpdateCheck
import android.net.Uri
import android.content.Intent
import app.quacktv.playback.DeviceDrm

import app.quacktv.core.fold
import app.quacktv.tr
import app.quacktv.Language
import android.Manifest
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.core.app.NotificationManagerCompat
import app.quacktv.core.ReminderRules
import app.quacktv.reminderText
import android.media.MediaCodecList
import android.os.Build
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import app.quacktv.BuildConfig
import app.quacktv.data.Airing
import app.quacktv.data.ChannelRow
import app.quacktv.data.Filter
import app.quacktv.core.Kind
import app.quacktv.data.GroupInfo
import app.quacktv.data.GuideChannel
import app.quacktv.data.SearchHit
import java.util.Locale

/** A text field a remote can leave: up and down move on instead of moving the text cursor. */
@Composable
fun Field(
    value: String, label: String, modifier: Modifier = Modifier, address: Boolean = false,
    /** For a box that is the whole question: the keyboard's confirm key answers it. */
    onDone: (() -> Unit)? = null,
    /** For a box that takes a list, one per line. */
    lines: Int = 1,
    secret: Boolean = false,
    onChange: (String) -> Unit,
) {
    // A list keeps the keyboard's Enter key, to start the next line.
    val action = if (lines > 1) ImeAction.Default else if (onDone != null) ImeAction.Done else ImeAction.Next
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = lines == 1, maxLines = lines,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (secret) {
            KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = action)
        } else if (address) {
            KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = action)
        } else {
            KeyboardOptions(imeAction = action)
        },
        // The keyboard's own key moves on: on TV it is the only way out while the keyboard is open.
        keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }, onDone = { onDone?.invoke() }),
        modifier = modifier.fillMaxWidth().onPreviewKeyEvent {
            val direction = when (it.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> return@onPreviewKeyEvent false
            }
            if (it.type == KeyEventType.KeyDown) focus.moveFocus(direction)
            true
        },
    )
}

@Composable
private fun Sheet(
    title: String, onDismiss: () -> Unit, confirm: @Composable () -> Unit = {},
    close: String = tr("Close"), closeModifier: Modifier = Modifier, wide: Boolean = false, content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // The platform default is 320 dp even on a landscape screen; Material still stops at 560.
        modifier = if (wide) Modifier.padding(16.dp) else Modifier,
        properties = DialogProperties(usePlatformDefaultWidth = !wide),
        title = { Scaled { Text(title, maxLines = 2) } },
        text = { Scaled(content) },
        confirmButton = { Scaled(confirm) },
        dismissButton = { Scaled { TextButton(onDismiss, closeModifier.focusRing(20.dp)) { Text(close) } } },
    )
}

/** Asks before something that cannot be taken back; the focus is on Cancel. */
@Composable
private fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val cancel = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
    Sheet(
        title, onDismiss, close = tr("Cancel"), closeModifier = Modifier.focusRequester(cancel),
        confirm = { TextButton({ onConfirm(); onDismiss() }, Modifier.focusRing(20.dp)) { Text(action) } },
    ) { Text(text) }
}

/** Picking files needs a system file picker, which many TV boxes do not have. */
fun <T> ManagedActivityResultLauncher<T, *>.launchOr(input: T, missing: () -> Unit) {
    try {
        launch(input)
    } catch (_: ActivityNotFoundException) {
        missing()
    }
}

val noPicker get() = tr("This device has no file picker. Use a web address instead.")
/** Where a web address is no way out: backups, the log and subtitles. */
val noFiles get() = tr("This device has no file picker, so files cannot be opened or saved here.")

private val hourChoices = listOf(0, 6, 12, 24, 72)
private fun hours(value: Int) = if (value == 0) tr("Manual") else tr("Every %s h", value)
private fun nextHours(value: Int) = hourChoices[(hourChoices.indexOf(value) + 1) % hourChoices.size]

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistDialog(vm: AppViewModel, initial: PlaylistForm, onDismiss: () -> Unit) {
    var form by remember { mutableStateOf(initial) }
    var more by remember { mutableStateOf(initial.guide.isNotBlank() || initial.drmSystem.isNotEmpty()) }
    val status by vm.status.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.keepAccess(uri)
            form = form.copy(source = uri.toString())
        }
    }
    var pairing by remember { mutableStateOf(false) }
    // What is wrong with the form, to tell it from how an import is going.
    var error by remember { mutableStateOf<String?>(null) }
    fun save() {
        if (vm.save(form)) onDismiss()
        else {
            error = vm.status.value
            // What is wrong may be in there.
            if (form.guide.isNotBlank() || form.drmSystem.isNotEmpty()) more = true
        }
    }
    // Back is also how the keyboard is closed: once too often must not lose an address typed with a remote.
    var discarding by remember { mutableStateOf(false) }
    // A login the provider refused comes back filled in, and is as much typed as a new one.
    fun dismiss() {
        if (form != initial || (initial.id == 0L && initial != PlaylistForm())) discarding = true else onDismiss()
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    if (pairing) {
        PairDialog(pairName(vm), { pairing = false }) { got ->
            pairing = false
            form = form.copy(xtream = got.link.isEmpty(), source = got.link, server = got.server, user = got.user, password = got.password, name = got.name)
            save()
        }
    }
    // Not a Sheet: with the whole window to itself it can stay clear of the keyboard, so Save is always in reach.
    Dialog(::dismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 560.dp), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) { Scaled {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (initial.id == 0L) tr("Add playlist") else tr("Edit playlist"), style = MaterialTheme.typography.headlineSmall)
                    status?.let { Text(it, Modifier.announced(), color = if (it == error) MaterialTheme.colorScheme.error else Color.Unspecified) }
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((xtream, name) in listOf(false to tr("M3U address or file"), true to tr("Xtream login"))) {
                                Chip(
                                    form.xtream == xtream, { form = form.copy(xtream = xtream) }, name,
                                    (if (initial.xtream == xtream) Modifier.focusRequester(first) else Modifier).focusRing(),
                                )
                            }
                        }
                        if (initial.id == 0L) Line(pairName(vm)) { vm.status.value = null; pairing = true }
                        if (form.xtream) {
                            Field(form.server, tr("Server address"), address = true) { form = form.copy(server = it) }
                            Field(form.user, tr("Username"), address = true) { form = form.copy(user = it) }
                            Field(form.password, tr("Password"), secret = true) { form = form.copy(password = it) }
                        } else {
                            Field(form.source, tr("M3U address"), address = true) { form = form.copy(source = it) }
                            Line(tr("Pick a file instead")) { pick.launchOr(arrayOf("*/*")) { vm.status.value = noPicker } }
                        }
                        Field(form.name, tr("Name (optional)"), onDone = ::save) { form = form.copy(name = it) }
                        Line(tr("More options"), value = if (more) "▴" else "▾") { more = !more }
                        if (more) {
                            Field(form.guide, tr("Guide (XMLTV) addresses, optional, one per line"), address = true, lines = 5) { form = form.copy(guide = it) }
                            Line(tr("Refresh playlist"), value = hours(form.refreshHours)) { form = form.copy(refreshHours = nextHours(form.refreshHours)) }
                            if (initial.id != 0L) {
                                Line(tr("Refresh guide"), value = hours(form.guideHours)) { form = form.copy(guideHours = nextHours(form.guideHours)) }
                            }
                            Line(
                                tr("Protected channels (licensed playback)"),
                                value = when (form.drmSystem) { "widevine" -> "Widevine"; "playready" -> "PlayReady"; else -> tr("Not used") },
                            ) { form = form.copy(drmSystem = when (form.drmSystem) { "" -> "widevine"; "widevine" -> "playready"; else -> "" }) }
                            if (form.drmSystem.isNotEmpty()) {
                                Text(tr("Only with the license your provider gave you. Stored encrypted, and not included in backups."), style = MaterialTheme.typography.bodySmall)
                                remember { DeviceDrm.describe() }.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                                Field(form.license, tr("License server"), address = true) { form = form.copy(license = it) }
                                Field(form.licenseHeaders, tr("License headers, one per line as Name: value"), address = true, lines = 4) { form = form.copy(licenseHeaders = it) }
                            }
                        }
                    }
                    Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(::dismiss, Modifier.focusRing(20.dp)) { Text(tr("Cancel")) }
                        TextButton(::save, Modifier.focusRing(20.dp)) { Text(tr("Save")) }
                    }
                }
            } }
        }
    }
    // Last, so that it lies over the form.
    if (discarding) Confirm(tr("Discard this playlist?"), tr("What you typed will be lost."), tr("Discard"), { discarding = false }) { onDismiss() }
}

/** On a phone it is another device that sends the playlist. */
@Composable
private fun pairName(vm: AppViewModel): String {
    val settings by vm.settings.collectAsStateWithLifecycle()
    return if (isTv(LocalContext.current, settings.interfaceMode)) tr("Add from phone") else tr("Add from another device")
}

/** A code for the phone to scan; what it sends back fills the form. Listens only while this is open. */
@Composable
private fun PairDialog(title: String, onDismiss: () -> Unit, onPaired: (Paired) -> Unit) {
    val got = remember { MutableStateFlow<Paired?>(null) }
    val address = remember { PairingServer.localAddress() }
    val stopped = remember { MutableStateFlow(false) }
    val expired by stopped.collectAsStateWithLifecycle()
    val server = remember { if (address == null) null else runCatching { PairingServer(::tr, { stopped.value = true }, language = Language.locale.toLanguageTag()) { got.value = it } }.getOrNull() }
    DisposableEffect(server) { onDispose { server?.close() } }
    LaunchedEffect(server) {
        delay(5 * 60_000L)
        server?.close()
        stopped.value = true
    }
    val paired by got.collectAsStateWithLifecycle()
    LaunchedEffect(paired) { paired?.let(onPaired) }
    Sheet(title, onDismiss, wide = true) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (server == null) Text(tr("Connect this device to your home network first."))
            else if (expired) Text(tr("The code has expired. Close this and try again."))
            else {
                val url = "http://$address:${server.port}/${server.code}"
                // Beside the code where there is width: a remote cannot scroll to text below it.
                FlowRow(
                    Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp),
                ) {
                    Image(remember(url) { qr(url) }, tr("QR code"), Modifier.size(180.dp), filterQuality = FilterQuality.None)
                    Column(Modifier.widthIn(max = 240.dp), Arrangement.spacedBy(8.dp)) {
                        Text(tr("Scan with your phone, on the same home network."))
                        Text(url, style = MaterialTheme.typography.titleMedium)
                        Text(tr("The login crosses your home network unencrypted."), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun qr(text: String): ImageBitmap {
    // One pixel per square, black on white with the margin scanners need, whatever the theme.
    val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(bits.width * bits.height) { if (bits[it % bits.width, it / bits.width]) -0x1000000 else -1 }
    return Bitmap.createBitmap(pixels, bits.width, bits.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Dialogs that belong to no single screen: they must show wherever the user is when an import or restore ends. */
@Composable
fun ImportDialogs(vm: AppViewModel) {
    val refused by vm.refused.collectAsStateWithLifecycle()
    refused?.let { PlaylistDialog(vm, it) { vm.refused.value = null } }
    val restored by vm.restored.collectAsStateWithLifecycle()
    restored?.let { summary ->
        Sheet(tr("Restore backup"), { vm.restored.value = null }) { Line(summary) { vm.restored.value = null } }
    }
}

/** Picks a backup file and restores it. */
@Composable
private fun rememberRestore(vm: AppViewModel): () -> Unit {
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.import(it) }
    return { import.launchOr(arrayOf("*/*")) { vm.status.value = noFiles } }
}

/** What Home shows while there is no playlist. */
@Composable
fun FirstRun(vm: AppViewModel, remote: Boolean = false) {
    var adding by remember { mutableStateOf(false) }
    val restore = rememberRestore(vm)
    // On a TV the focus starts here, not on the menu. The database is asked: the list is empty until it has loaded.
    val add = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (remote && vm.noPlaylists()) {
            repeat(2) { withFrameNanos {} }
            runCatching { add.requestFocus() }
        }
    }
    if (adding) PlaylistDialog(vm, PlaylistForm()) { adding = false }
    // Room around each button, so the focus ring is not lost against its edge.
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("QuackTV has no channels. Add the playlist or login from your provider."), style = MaterialTheme.typography.titleMedium)
        val label: @Composable () -> Unit = { Text(tr("Add playlist")) }
        val start = { vm.status.value = null; adding = true }
        // A filled button looks focused to someone holding a remote.
        if (remote) OutlinedButton(start, Modifier.focusRequester(add).focusRing(28.dp).padding(5.dp)) { label() }
        else Button(start, Modifier.focusRing(28.dp).padding(5.dp)) { label() }
        OutlinedButton(restore, Modifier.focusRing(28.dp).padding(5.dp)) { Text(tr("Restore backup")) }
    }
}

/** One of a list, opened on the current one. */
@Composable
fun Chooser(title: String, names: List<String>, selected: Int, onDismiss: () -> Unit, onChoose: (Int) -> Unit) {
    val at = selected.coerceAtLeast(0)
    val current = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { current.requestFocus() } }
    Sheet(title, onDismiss) {
        LazyColumn(Modifier.heightIn(max = 360.dp), state = rememberLazyListState((at - 2).coerceAtLeast(0))) {
            items(names.size) { Line(names[it], if (it == at) Modifier.focusRequester(current) else Modifier, selected = it == selected) { onChoose(it) } }
        }
    }
}

/** What the lists can be narrowed to; hidden last, so that what was hidden can be brought back. */
fun filters(groups: List<GroupInfo>): List<Pair<Filter, String>> =
    listOf(Filter.ALL to "", Filter.FAVOURITES to "", Filter.RECENT to "") + groups.filter { !it.hidden }.map { Filter.GROUP to it.grp } + (Filter.HIDDEN to "")

fun filterName(filter: Filter, group: String, kind: Int) = when (filter) {
    Filter.ALL -> allName(kind)
    Filter.FAVOURITES -> tr("Favourites")
    Filter.RECENT -> tr("Recently watched")
    Filter.HIDDEN -> tr("Hidden")
    Filter.GROUP -> group
}

/**
 * The categories of the section being browsed, opened on the current one, with a box to find one by name.
 * [groups] come from the screen, which has them by now: read here they would arrive after the focus is placed.
 */
@Composable
fun FilterChooser(vm: AppViewModel, groups: List<GroupInfo>, onDismiss: () -> Unit) {
    val browse by vm.browse.collectAsStateWithLifecycle()
    var search by remember { mutableStateOf("") }
    val all = remember(groups, browse.kind) { filters(groups).map { it to filterName(it.first, it.second, browse.kind) } }
    val shown = remember(all, search) { fold(search.trim()).let { text -> all.filter { text in fold(it.second) } } }
    val selected = all.indexOfFirst { it.first == browse.filter to browse.group }
    val at = selected.coerceAtLeast(0)
    val current = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { current.requestFocus() } }
    Sheet(tr("Category"), onDismiss) {
        Column {
            Field(search, tr("Search categories")) { search = it }
            if (shown.isEmpty()) Text(tr("Nothing here"), Modifier.padding(16.dp))
            LazyColumn(Modifier.heightIn(max = 300.dp), state = rememberLazyListState((at - 2).coerceAtLeast(0))) {
                items(shown) { item ->
                    val (filter, name) = item
                    Line(name, if (item == all[at]) Modifier.focusRequester(current) else Modifier, selected = item == all.getOrNull(selected)) {
                        vm.show(filter.first, filter.second)
                        onDismiss()
                    }
                }
            }
        }
    }
}

/** Channels, or films and shows, by name: for the TV lists, where Left and Right are taken. */
@Composable
fun SearchDialog(vm: AppViewModel, kind: Int, onOpen: (ChannelRow) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val hits by produceState<List<ChannelRow>?>(null, text) {
        kotlinx.coroutines.delay(250) // wait for typing to pause
        value = vm.search(text, kind)
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Sheet(searchName(kind), onDismiss) {
        Column {
            Field(text, tr("Name"), Modifier.focusRequester(first)) { text = it }
            if (text.isNotBlank() && hits?.isEmpty() == true) Text(tr("Nothing here"), Modifier.padding(16.dp))
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(hits.orEmpty(), key = { it.id }) { row -> Line(if (row.grp.isEmpty()) row.name else "${row.name}\n${row.grp}") { onOpen(row) } }
            }
        }
    }
}

fun searchName(kind: Int) = if (kind == Kind.LIVE) tr("Search channels") else tr("Search %s", sectionName(kind).lowercase())

/** Everything that can be done with one channel. */
@Composable
fun ChannelMenu(vm: AppViewModel, row: ChannelRow, onSearch: (() -> Unit)? = null, onCategory: (() -> Unit)? = null, onDismiss: () -> Unit) {
    var mapping by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    if (moving) {
        NameDialog(vm, tr("Move to category"), row.grp, offerCategories = true, onDismiss) { vm.moveChannel(row, it) }
        return
    }
    val query by vm.query.collectAsStateWithLifecycle()
    val groups by vm.allGroups.collectAsStateWithLifecycle()
    // [ChannelRow.hidden] is also true when only the category is hidden; unhiding the channel would then do nothing.
    val groupHidden = groups.any { it.grp == row.grp && it.hidden }
    val next by produceState(emptyList<Airing>(), row) { value = vm.nowNext(row) }
    if (mapping) {
        MappingDialog(vm, row, onDismiss)
        return
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Sheet(row.name, onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            next.forEach { Text("${timeText(it.start)}  ${it.title}", style = MaterialTheme.typography.bodySmall) }
            Line(if (row.favourite) tr("Remove from favourites") else tr("Add to favourites"), Modifier.focusRequester(first)) {
                vm.toggleFavourite(row); onDismiss()
            }
            if (row.favourite && query.filter == Filter.FAVOURITES) {
                Line(tr("Move up")) { vm.moveFavourite(row, -1); onDismiss() }
                Line(tr("Move down")) { vm.moveFavourite(row, 1); onDismiss() }
            }
            onSearch?.let { Line(searchName(row.kind)) { onDismiss(); it() } }
            onCategory?.let { Line(tr("Category")) { onDismiss(); it() } }
            if (!groupHidden) Line(if (row.hidden) tr("Unhide channel") else tr("Hide channel")) { vm.toggleHidden(row); onDismiss() }
            if (row.grp.isNotEmpty()) {
                Line(if (groupHidden) tr("Unhide category %s", row.grp) else tr("Hide category %s", row.grp)) {
                    vm.setGroupHidden(row.grp, !groupHidden); onDismiss()
                }
            }
            Line(tr("Choose guide channel")) { mapping = true }
            Line(tr("Move to category")) { moving = true }
            for (kind in listOf(Kind.LIVE, Kind.VOD, Kind.RADIO)) {
                if (kind != row.kind) Line(tr("Move to %s", sectionName(kind))) { vm.setChannelKind(row, kind); onDismiss() }
            }
            Line(tr("Undo changes to this channel")) { vm.resetChannel(row); onDismiss() }
        }
    }
}

@Composable
private fun MappingDialog(vm: AppViewModel, row: ChannelRow, onDismiss: () -> Unit) {
    var search by remember { mutableStateOf("") }
    val all by produceState(emptyList<GuideChannel>(), row.playlistId) { value = vm.guideChannels(row.playlistId) }
    val shown = remember(all, search) {
        all.filter { search.isBlank() || it.names.contains(search, true) || it.xmltvId.contains(search, true) }.take(200)
    }
    Sheet(tr("Guide for %s", row.name), onDismiss) {
        Column {
            Field(search, tr("Search the guide")) { search = it }
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item { Line(tr("Automatic")) { vm.setMapping(row, null); onDismiss() } }
                item { Line(tr("No guide")) { vm.setMapping(row, ""); onDismiss() } }
                items(shown, key = { it.xmltvId }) { g ->
                    Line(g.names.substringBefore('\n').ifEmpty { g.xmltvId }, selected = g.xmltvId == row.epgId) {
                        vm.setMapping(row, g.xmltvId); onDismiss()
                    }
                }
            }
        }
    }
}

@Composable
fun ProgrammeDialog(vm: AppViewModel, row: ChannelRow?, airing: Airing, onPlay: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val context = LocalContext.current
    val reminders by vm.reminders.collectAsStateWithLifecycle()
    val set = row != null && reminders.any { it.playlistId == row.playlistId && it.key == row.key && it.start == airing.start }
    var allowed by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    // Televisions show no notifications, so there is nothing to ask for.
    val television = context.getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Sheet(
        airing.title, onDismiss,
        confirm = { TextButton(onPlay, Modifier.focusRequester(first).focusRing(20.dp)) { Text(tr("Watch channel")) } },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("${dayText(airing.start)}, ${timeText(airing.start)} – ${timeText(airing.stop)}")
            listOfNotNull(airing.subTitle, airing.episode, airing.category).takeIf { it.isNotEmpty() }?.let {
                Text(it.joinToString(" · "), color = MaterialTheme.colorScheme.primary)
            }
            airing.description?.let { Text(it, Modifier.padding(top = 8.dp)) }
            if (row != null && (set || airing.start - ReminderRules.LEAD > System.currentTimeMillis() / 1000)) {
                Line(if (set) tr("Remove reminder") else tr("Remind me"), Modifier.padding(top = 8.dp)) {
                    if (!set && !television && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    vm.toggleReminder(row, airing)
                }
                if (set && (television || !allowed)) {
                    Text(tr("This reminder shows only while QuackTV is open."), color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** The announcement over whatever is on screen. [watch] opens the channel the way this interface does. */
@Composable
fun ReminderBanner(vm: AppViewModel, watch: (Long) -> Unit) {
    val banners by vm.reminderBanners.collectAsStateWithLifecycle()
    val request by vm.watchRequest.collectAsStateWithLifecycle()
    LaunchedEffect(request) {
        request?.let {
            vm.watchRequest.value = null
            watch(it)
        }
    }
    val r = banners.firstOrNull() ?: return
    // Left over from before the app was put away.
    if (ReminderRules.isPast(r.start, System.currentTimeMillis() / 1000)) {
        LaunchedEffect(r) { vm.dismissReminder(r) }
        return
    }
    val first = remember(r) { FocusRequester() }
    LaunchedEffect(r) { runCatching { first.requestFocus() } }
    AlertDialog(
        onDismissRequest = { vm.dismissReminder(r) },
        text = { Scaled { Text(reminderText(r), style = MaterialTheme.typography.titleMedium) } },
        confirmButton = {
            Scaled {
                TextButton({ vm.dismissReminder(r); vm.watchChannel(r.playlistId, r.key) }, Modifier.focusRequester(first).focusRing(20.dp)) { Text(tr("Watch")) }
            }
        },
        dismissButton = { Scaled { TextButton({ vm.dismissReminder(r) }, Modifier.focusRing(20.dp)) { Text(tr("Dismiss")) } } },
    )
}

/** What is waiting to be announced; choosing one cancels it. */
@Composable
private fun RemindersDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val reminders by vm.reminders.collectAsStateWithLifecycle()
    Sheet(tr("Reminders"), onDismiss) {
        if (reminders.isEmpty()) {
            Text(tr("No reminders. Choose a programme in the guide to set one."))
        } else {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(reminders) { r ->
                    Line("${r.title}\n${dayText(r.start)} ${timeText(r.start)} · ${r.channel.orEmpty()}", value = tr("Remove")) {
                        vm.removeReminder(r)
                    }
                }
            }
        }
    }
}

@Composable
fun GuideSearchDialog(vm: AppViewModel, onPlay: (Long) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val hits by produceState(emptyList<SearchHit>(), text) {
        kotlinx.coroutines.delay(250) // wait for typing to pause
        value = vm.searchGuide(text)
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Sheet(tr("Search programmes"), onDismiss) {
        Column {
            Field(text, tr("Title"), Modifier.focusRequester(first)) { text = it }
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(hits) { hit ->
                    Line("${hit.title}\n${dayText(hit.start)} ${timeText(hit.start)} · ${hit.channelName}") { onPlay(hit.channelId) }
                }
            }
        }
    }
}

/** The usual name of an audio codec; null for subtitles and the rest. */
private fun codecName(mime: String?) = when (mime) {
    "audio/mp4a-latm" -> "AAC"
    "audio/ac3" -> "AC-3"
    "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
    "audio/mpeg" -> "MP3"
    "audio/mpeg-L2" -> "MP2"
    "audio/opus" -> "Opus"
    else -> null
}

/** Audio, subtitle, aspect, speed and volume choices for what is playing. */
@Composable
fun PlaybackDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.engine.addSubtitle(uri)
            onDismiss()
        }
    }
    val context = LocalContext.current
    val onTv = isTv(context, settings.interfaceMode)
    var picture by remember { mutableStateOf(false) }
    if (picture) {
        PictureChooser(vm) { picture = false }
        return
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    // Null for a single address, which belongs to no playlist.
    val row by produceState<ChannelRow?>(null, state.channel?.id) {
        value = state.channel?.takeIf { it.playlistId != 0L }?.let { vm.row(it.id) }
    }
    val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    Sheet(tr("Playback"), onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // First, so a stuck picture is two presses away.
            Line(tr("Reload channel"), Modifier.focusRequester(first)) { vm.engine.reload(); onDismiss() }
            // Near the top: further down nothing showed that there was more.
            for ((type, heading) in listOf(C.TRACK_TYPE_AUDIO to tr("Audio"), C.TRACK_TYPE_TEXT to tr("Subtitles"))) {
                val groups = state.tracks.groups.filter { it.type == type }
                if (groups.isEmpty()) continue
                Text(heading, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.primary)
                if (type == C.TRACK_TYPE_TEXT) {
                    Line(tr("Off"), selected = groups.none { it.isSelected }) { vm.engine.selectTrack(groups.first(), null) }
                }
                var number = 0
                for (group in groups) for (i in 0 until group.length) {
                    number++
                    val format = group.getTrackFormat(i)
                    val named = listOfNotNull(format.label, format.language).joinToString(" · ").ifEmpty { tr("Track %s", number) }
                    val name = named + codecName(format.sampleMimeType)?.let { " · $it" }.orEmpty()
                    val channels = if (format.channelCount > 2) " (${format.channelCount} ch)" else ""
                    Line(name + channels + if (group.isTrackSupported(i)) "" else " (${tr("not supported")})", selected = group.isTrackSelected(i)) {
                        vm.engine.selectTrack(group, i)
                    }
                }
            }
            Line(tr("Load a subtitle file")) { pick.launchOr(arrayOf("*/*")) { vm.status.value = noFiles } }
            row?.let { Line(if (it.favourite) tr("Remove from favourites") else tr("Add to favourites")) { vm.toggleFavourite(it); onDismiss() } }
            if (!onTv) Line(tr("Play on TV")) { vm.pickingTv = true; onDismiss() }
            Line(tr("Picture"), value = aspectName(settings.aspect)) { picture = true }
            Line(if (state.volume == 0f) tr("Unmute") else tr("Mute")) { vm.engine.setVolume(if (state.volume == 0f) 1f else 0f) }
            Line(tr("Volume up"), value = "${(state.volume * 100).toInt()}%") { vm.engine.setVolume(state.volume + 0.1f) }
            Line(tr("Volume down")) { vm.engine.setVolume(state.volume - 0.1f) }
            Line(tr("Last channel")) { vm.playLastChannel(); onDismiss() }
            val sleep by vm.engine.sleepMinutes.collectAsStateWithLifecycle()
            Line(tr("Sleep timer"), value = if (sleep == 0) tr("Off") else tr("%s min", sleep)) {
                val choices = listOf(0, 30, 60, 90)
                vm.engine.sleepAfter(choices[(choices.indexOf(sleep) + 1) % choices.size])
            }
            if (state.seekable) Line(tr("Start from the beginning")) { vm.engine.seekTo(0); onDismiss() }
            if (!state.live) {
                Line(tr("Speed"), value = "${state.speed}×") {
                    vm.engine.setSpeed(speeds[(speeds.indexOf(state.speed) + 1) % speeds.size])
                }
            }
            val showInfo by vm.engine.showInfo.collectAsStateWithLifecycle()
            Line(tr("Stream information"), value = if (showInfo) tr("On") else tr("Off"), checked = showInfo) { vm.engine.showInfo(!showInfo) }
            if (state.width > 0) Text(tr("Video %s", "${state.width}×${state.height}"), Modifier.padding(top = 8.dp))
        }
    }
}

const val ASPECTS = 6
/** Opens the system's switch for it. False on the many televisions that have no such screen. */
private fun askToDrawOverApps(context: Context): Boolean {
    val screen = Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
    return runCatching { context.startActivity(screen) }.isSuccess
}

private fun minutesOrOff(minutes: Int) = if (minutes == 0) tr("Off") else tr("%s min", minutes)

fun aspectName(value: Int) = when (value) { 1 -> tr("Stretch"); 2 -> tr("Zoom"); 3 -> "16:9"; 4 -> "4:3"; 5 -> "21:9"; else -> tr("Fit") }

@Composable
private fun PictureChooser(vm: AppViewModel, onDismiss: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    Chooser(tr("Picture"), List(ASPECTS, ::aspectName), settings.aspect, onDismiss) { at ->
        vm.update { it.copy(aspect = at) }
        onDismiss()
    }
}

private val languages = listOf("", "en", "pt", "es", "fr", "de", "it")

/** A language in the app's own language. A restored backup may hold a list, which is shown as it is. */
private fun languageName(tag: String): String {
    if (tag.isEmpty()) return tr("Stream default")
    val locale = Locale.forLanguageTag(tag)
    if (locale.language.isEmpty()) return tag
    return locale.getDisplayName(Language.locale).replaceFirstChar { it.uppercase(Language.locale) }
}

private fun diagnostics(): List<String> {
    val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        .flatMap { info -> info.supportedTypes.map { type -> type to (Build.VERSION.SDK_INT < 29 || info.isHardwareAccelerated) } }
        .filter { it.first.startsWith("video/") || it.first.startsWith("audio/") }
        .groupBy({ it.first }, { it.second })
        .toSortedMap()
        .map { (type, hardware) -> type + "  (" + (if (hardware.any { it }) tr("hardware") else tr("software")) + ")" }
    return listOf(
        "QuackTV ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        tr("Protected playback on this device:"),
    ) + DeviceDrm.describe() + tr("Decoders on this device:") + decoders
}

@Composable
fun DiagnosticsDialog(onDismiss: () -> Unit) {
    val lines = remember { diagnostics() }
    Sheet(tr("Diagnostics"), onDismiss) {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            // Each line is focusable so a remote can scroll the list.
            items(lines) { Line(it) {} }
        }
    }
}

/** Offers the newer version, with GitHub as the way out when that fails; its address is in text for devices with no browser. */
@Composable
fun UpdateDialog(vm: AppViewModel) {
    val version by vm.newVersion.collectAsStateWithLifecycle()
    val newer = version ?: return
    val note by vm.updateNote.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Sheet(
        tr("New version"), vm::closeUpdate,
        confirm = {
            TextButton({
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateCheck.PAGE))) }
            }, Modifier.focusRing(20.dp)) { Text(tr("Open GitHub")) }
            TextButton(vm::updateNow, Modifier.focusRequester(first).focusRing(20.dp)) { Text(tr("Update now")) }
        },
    ) {
        Column {
            Text(tr("QuackTV %s is available.", newer))
            note?.let { Text(it) }
            Text(UpdateCheck.PAGE)
        }
    }
}

@Composable
fun AboutDialog(onDismiss: () -> Unit) = Sheet(tr("About QuackTV"), onDismiss) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(
            tr("A player for your own playlists. It contains no channels, has no accounts and sends no telemetry.\n\n" +
                "Free software under the GPL 3.0.\nUses AndroidX Media3, FFmpeg through NextLib (GPL 3.0), OkHttp, Coil and Room."),
        )
    }
}

/** A name to type, or one of the categories to pick. */
@Composable
private fun NameDialog(vm: AppViewModel, title: String, initial: String, offerCategories: Boolean, onDismiss: () -> Unit, onName: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val groups by vm.allGroups.collectAsStateWithLifecycle()
    fun choose(name: String) {
        if (name.isNotBlank()) onName(name.trim())
        onDismiss()
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Sheet(title, onDismiss, confirm = { TextButton({ choose(text) }, Modifier.focusRing(20.dp)) { Text(tr("Save")) } }) {
        Column {
            Field(text, tr("Name"), Modifier.focusRequester(first), onDone = { choose(text) }) { text = it }
            if (offerCategories) {
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(groups.map { it.grp }.distinct()) { name -> Line(name) { choose(name) } }
                }
            }
        }
    }
}

/** Every category of the current playlist; choosing one offers to hide, rename or move it. */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoriesDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val groups by vm.allGroups.collectAsStateWithLifecycle()
    var chosen by remember { mutableStateOf<GroupInfo?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    // Null unless several categories are being picked to change together.
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    var search by remember { mutableStateOf("") }
    // The sections to move to are listed only when asked for: they would push the categories away.
    var moving by remember { mutableStateOf(false) }
    // What is listed; the buttons for all act on these.
    val listed = groups.filter { fold(search.trim()) in fold(it.grp) }
    var undoing by remember { mutableStateOf(false) }
    // Show all (false) or hide all (true) waiting for a yes, with the categories it would act on.
    var all by remember { mutableStateOf<Pair<Boolean, Set<String>>?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(groups.isNotEmpty(), chosen, renaming, undoing, all) { runCatching { first.requestFocus() } }
    // One press must not undo many choices made one by one.
    fun setAll(hidden: Boolean, names: Set<String>) {
        val changing = listed.filter { it.grp in names && it.hidden != hidden }.map { it.grp }.toSet()
        if (changing.size > 5) all = hidden to changing else vm.setGroups(names, hidden)
    }
    all?.let { (hidden, names) ->
        val title = if (hidden) tr("Hide all") else tr("Show all")
        Confirm(title, tr("%s categories change at once.", names.size), title, { all = null }) { vm.setGroups(names, hidden) }
        return
    }

    renaming?.let { group ->
        NameDialog(vm, tr("Rename category"), group, offerCategories = false, { renaming = null }) { vm.renameGroup(group, it) }
        return
    }
    if (undoing) {
        Confirm(
            tr("Undo all changes"), tr("Categories and channels you renamed or moved go back to how the playlist has them."), tr("Undo"),
            { undoing = false },
        ) { vm.resetCategories(); onDismiss() }
        return
    }
    chosen?.let { g ->
        Sheet(g.grp, { chosen = null }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Line(if (g.hidden) tr("Unhide category %s", g.grp) else tr("Hide category %s", g.grp), Modifier.focusRequester(first)) {
                    vm.setGroupHidden(g.grp, !g.hidden); chosen = null
                }
                Line(tr("Rename category")) { renaming = g.grp; chosen = null }
                for (kind in listOf(Kind.LIVE, Kind.VOD, Kind.RADIO)) {
                    if (kind != g.kind) Line(tr("Move to %s", sectionName(kind))) { vm.setGroupKind(g.grp, kind); chosen = null }
                }
            }
        }
        return
    }
    Sheet(tr("Edit categories"), onDismiss) {
        if (groups.isEmpty()) {
            Text(tr("This playlist has no categories."))
        } else {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                // Everything scrolls together: on a short screen fixed parts would leave no room for the categories.
                item {
                    Column {
                    Field(search, tr("Search categories")) { search = it }
                    // Compact buttons so the ticked categories stay close.
                    FlowRow {
                        @Composable
                        fun action(text: String, run: () -> Unit) {
                            TextButton(run, Modifier.focusRing(20.dp)) { Text(text) }
                        }
                        action(if (picked == null) tr("Select several") else tr("Done")) { picked = if (picked == null) emptySet() else null }
                        // While picking they tick the listed categories; otherwise they show or hide them.
                        action(if (picked == null) tr("Show all") else tr("Select all")) {
                            val names = listed.map { it.grp }.toSet()
                            picked?.let { picked = it + names } ?: setAll(false, names)
                        }
                        action(if (picked == null) tr("Hide all") else tr("Unselect all")) {
                            val names = listed.map { it.grp }.toSet()
                            picked?.let { picked = it - names } ?: setAll(true, names)
                        }
                        picked?.takeIf { it.isNotEmpty() }?.let { names ->
                            action(tr("Show selected")) { vm.setGroups(names, false); picked = null }
                            action(tr("Hide selected")) { vm.setGroups(names, true); picked = null }
                            action(tr("Move selected…")) { moving = !moving }
                            if (moving) {
                                for (kind in listOf(Kind.LIVE, Kind.VOD, Kind.RADIO)) {
                                    action(tr("Move selected to %s", sectionName(kind))) { vm.moveGroups(names, kind); picked = null; moving = false }
                                }
                            }
                        }
                    }
                    picked?.let { Text(tr("%s selected", it.size), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                items(listed, key = { "${it.kind}/${it.grp}" }) { g ->
                    // A heading over the first category of each section.
                    if (listed.first { it.kind == g.kind } == g) {
                        Text(sectionName(g.kind), Modifier.padding(16.dp, 12.dp), color = MaterialTheme.colorScheme.primary)
                    }
                    // A box in front of the name while picking: colour alone did not show what was chosen.
                    val box = picked?.let { if (g.grp in it) "☑  " else "☐  " }.orEmpty()
                    Line(
                        "$box${g.grp} (${g.count})",
                        if (g == listed.first()) Modifier.focusRequester(first) else Modifier,
                        value = if (g.hidden) tr("Not shown") else tr("Shown"),
                        selected = picked?.contains(g.grp) == true,
                    ) {
                        val names = picked
                        if (names == null) chosen = g else picked = if (g.grp in names) names - g.grp else names + g.grp
                    }
                }
                item { Line(tr("Undo all changes")) { undoing = true } }
            }
        }
    }
}

/** One stream or video, without adding a playlist. */
@Composable
private fun AddressDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val status by vm.status.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    fun play() {
        if (vm.playAddress(text)) onDismiss()
    }
    Sheet(tr("Play an address"), onDismiss, confirm = { TextButton({ play() }, Modifier.focusRing(20.dp)) { Text(tr("Play")) } }) {
        Column {
            Field(text, tr("Address"), Modifier.focusRequester(first), address = true, onDone = { play() }) { text = it }
            status?.let { Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Where to send what is on. See [app.quacktv.reportStatus]. */
@Composable
private fun ReportDialog(vm: AppViewModel, now: String, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(now) }
    var wrong by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    fun save() {
        val address = text.trim()
        wrong = address.isNotEmpty() && !app.quacktv.core.UrlPolicy.isRemote(address)
        if (wrong) return
        vm.update { it.copy(statusAddress = address) }
        onDismiss()
    }
    Sheet(tr("Report to your server"), onDismiss, confirm = { TextButton({ save() }, Modifier.focusRing(20.dp)) { Text(tr("Save")) } }) {
        Column {
            Text(tr("Your server receives the device name, a random ID, the app version, the time and what is playing: channel, group, programme, state and any problem. Playlist addresses are never sent."))
            Field(text, tr("Server address"), Modifier.focusRequester(first), address = true, onDone = { save() }) { text = it }
            if (wrong) Text(tr("The address must start with http:// or https://."), Modifier.announced(), color = MaterialTheme.colorScheme.error)
            else Text(tr("Leave it empty to send nothing."))
        }
    }
}

/** One line of the settings screen, or without [onClick] a heading; both interfaces draw the same list. */
class SettingItem(val title: String, val value: String? = null, val checked: Boolean? = null, val onClick: (() -> Unit)? = null)

@Composable
fun SettingLine(item: SettingItem, modifier: Modifier = Modifier) {
    if (item.onClick != null) Line(item.title, modifier, value = item.value, checked = item.checked, onClick = item.onClick)
    else Text(
        item.title, Modifier.padding(16.dp, 20.dp, 16.dp, 4.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium,
    )
}

private fun isTv(context: android.content.Context, interfaceMode: Int) = interfaceMode == 1 ||
        context.getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

@Composable
fun settingItems(vm: AppViewModel): List<SettingItem> {
    val s by vm.settings.collectAsStateWithLifecycle()
    val pending by vm.reminders.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    var includeAddresses by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) vm.export(it, includeAddresses)
    }
    val restore = rememberRestore(vm)
    val log = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        if (it != null) vm.exportLog(it)
    }

    /** One of [choices]; what is set now is offered too, as a restored backup may hold something else. */
    @Composable
    fun <T> Choice(title: String, choices: List<T>, now: T, name: (T) -> String, set: (app.quacktv.data.Settings, T) -> app.quacktv.data.Settings) {
        val all = if (now in choices) choices else choices + now
        Chooser(title, all.map(name), all.indexOf(now), { dialog = null }) { at ->
            vm.update { set(it, all[at]) }
            dialog = null
        }
    }

    when (dialog) {
        "language" -> Sheet(tr("Language"), { dialog = null }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // Each language is shown under its own name; only "System default" is translated.
                (listOf("" to tr("System default")) + Language.choices).forEach { (tag, name) ->
                    Line(name, selected = s.language == tag) {
                        vm.status.value = null // it holds text already translated
                        vm.update { it.copy(language = tag) }
                        dialog = null
                    }
                }
            }
        }
        "categories" -> CategoriesDialog(vm) { dialog = null }
        "reminders" -> RemindersDialog(vm) { dialog = null }
        "address" -> AddressDialog(vm) { dialog = null }
        "report" -> ReportDialog(vm, s.statusAddress) { dialog = null }
        "overlay" -> Sheet(tr("Permission needed"), { dialog = null }) {
            Text(tr("This device has no screen for this permission. From a computer, run: %s", "adb shell appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow"))
        }
        "clear" -> Confirm(
            tr("Clear cache and history"), tr("Recently watched channels and the places where you stopped in films are forgotten."), tr("Clear"),
            { dialog = null },
        ) { vm.clearCache() }
        "offset" -> Choice(tr("Guide time correction"), (-12..12).toList(), s.guideOffsetHours, ::hoursText) { old, v -> old.copy(guideOffsetHours = v) }
        "buffer" -> Choice(tr("Network buffer"), listOf(2, 5, 10, 20, 30, 60), s.bufferSeconds, { "$it s" }) { old, v -> old.copy(bufferSeconds = v) }
        "picture" -> PictureChooser(vm) { dialog = null }
        "idle" -> Choice(tr("Close when nothing is playing"), listOf(0, 2, 5, 10, 30), s.closeIdleMinutes, ::minutesOrOff) { old, v -> old.copy(closeIdleMinutes = v) }
        "audio" -> Choice(tr("Audio language"), languages, s.audioLanguage, ::languageName) { old, v -> old.copy(audioLanguage = v) }
        "subtitles" -> Choice(tr("Subtitle language"), languages, s.subtitleLanguage, ::languageName) { old, v -> old.copy(subtitleLanguage = v) }
        "diagnostics" -> DiagnosticsDialog { dialog = null }
        "about" -> AboutDialog { dialog = null }
        "accent" -> Sheet(tr("Accent colour"), { dialog = null }) {
            val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
            Column {
                for ((name, shades) in ACCENTS) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(20.dp).background(if (light) shades.second else shades.first, CircleShape))
                    Line(accentName(name), selected = name == s.accent) { vm.update { it.copy(accent = name) }; dialog = null }
                }
            }
        }
        "export" -> Sheet(tr("Export backup"), { dialog = null }) {
            Column {
                Text(tr("Playlist addresses often contain your password."))
                Line(tr("Without addresses")) { includeAddresses = false; dialog = null; export.launchOr("quacktv-backup.json") { vm.status.value = noFiles } }
                Line(tr("With addresses (keep the file private)")) { includeAddresses = true; dialog = null; export.launchOr("quacktv-backup.json") { vm.status.value = noFiles } }
            }
        }
    }

    fun <T> cycle(list: List<T>, current: T) = list[(list.indexOf(current) + 1) % list.size]
    fun onOff(value: Boolean) = if (value) tr("On") else tr("Off")
    fun toggle(title: String, value: Boolean, change: (Boolean) -> app.quacktv.data.Settings) =
        SettingItem(title, onOff(value), value) { vm.update { change(!value) } }

    // Offered where it applies: on a television, or with the TV interface.
    val onTv = isTv(context, s.interfaceMode)

    return listOfNotNull(
        SettingItem(tr("Playback")),
        SettingItem(tr("Play an address")) { vm.status.value = null; dialog = "address" },
        SettingItem(tr("Network buffer"), "${s.bufferSeconds} s") { dialog = "buffer" },
        SettingItem(tr("Audio decoder"), if (s.preferFfmpeg) tr("FFmpeg first") else tr("Device first")) { vm.update { it.copy(preferFfmpeg = !it.preferFfmpeg) } },
        toggle(tr("Audio passthrough to TV/receiver"), s.passthrough) { v -> s.copy(passthrough = v) },
        SettingItem(tr("Video surface"), if (s.textureView) "TextureView" else tr("Standard")) { vm.update { it.copy(textureView = !it.textureView) } },
        toggle(tr("Reconnect automatically"), s.autoReconnect) { v -> s.copy(autoReconnect = v) },
        toggle(tr("Try another version of a channel that fails"), s.switchVersions) { v -> s.copy(switchVersions = v) },
        SettingItem(tr("Picture"), aspectName(s.aspect)) { dialog = "picture" },
        SettingItem(
            tr("Open when the device starts"),
            if (s.startOnBoot && !canStartOnBoot(context)) tr("Permission needed") else onOff(s.startOnBoot),
        ) {
            // On but not allowed: choosing it again asks for the permission again.
            val on = !s.startOnBoot || !canStartOnBoot(context)
            vm.update { it.copy(startOnBoot = on) }
            if (on && !canStartOnBoot(context) && !askToDrawOverApps(context)) dialog = "overlay"
        },
        toggle(tr("Resume last channel at start"), s.startOnLastChannel) { v -> s.copy(startOnLastChannel = v) },
        toggle(tr("Keep audio playing in background"), s.backgroundAudio) { v -> s.copy(backgroundAudio = v) },
        if (onTv) toggle(tr("Picture-in-picture on TV"), s.tvPictureInPicture) { v -> s.copy(tvPictureInPicture = v) } else null,
        if (onTv && s.interfaceMode != 2) SettingItem(tr("Let phones play on this TV"), if (s.castReceiver) tr("Code: %s", vm.castCodes.own().chunked(4).joinToString("-")) else onOff(false)) {
            if (s.castReceiver) vm.castCodes.forgetOwn()
            vm.update { it.copy(castReceiver = !it.castReceiver) }
        } else null,
        if (onTv) SettingItem(tr("Close when nothing is playing"), minutesOrOff(s.closeIdleMinutes)) { dialog = "idle" } else null,
        SettingItem(tr("Languages and subtitles")),
        SettingItem(tr("Language"), Language.name(s.language) ?: tr("System default")) { dialog = "language" },
        SettingItem(tr("Audio language"), languageName(s.audioLanguage)) { dialog = "audio" },
        SettingItem(tr("Subtitle language"), languageName(s.subtitleLanguage)) { dialog = "subtitles" },
        SettingItem(tr("Subtitle size"), "${s.subtitlePercent}%") { vm.update { it.copy(subtitlePercent = cycle(listOf(75, 100, 125, 150), it.subtitlePercent)) } },
        SettingItem(tr("Appearance")),
        SettingItem(tr("Theme"), themeName(s.theme)) { vm.update { it.copy(theme = cycle(listOf("Dark", "Light", "System"), it.theme)) } },
        SettingItem(tr("Accent colour"), accentName(s.accent)) { dialog = "accent" },
        toggle(tr("Channel logos"), s.showLogos) { v -> s.copy(showLogos = v) },
        toggle(tr("Poster grid for films and series"), s.posterGrid) { v -> s.copy(posterGrid = v) },
        SettingItem(tr("Interface"), listOf(tr("Automatic"), tr("TV"), tr("Phone/tablet"))[s.interfaceMode]) { vm.update { it.copy(interfaceMode = (it.interfaceMode + 1) % 3) } },
        if (onTv) toggle(tr("TV edge margin (overscan)"), s.overscan) { v -> s.copy(overscan = v) } else null,
        SettingItem(tr("Guide and playlists")),
        SettingItem(tr("Edit categories")) { dialog = "categories" },
        toggle(tr("Sort channels by name"), s.sortByName) { v -> s.copy(sortByName = v) },
        SettingItem(tr("Reminders"), pending.size.takeIf { it > 0 }?.toString()) { dialog = "reminders" },
        SettingItem(tr("Guide time correction"), hoursText(s.guideOffsetHours)) { dialog = "offset" },
        SettingItem(tr("Backup")),
        SettingItem(tr("Export backup")) { dialog = "export" },
        SettingItem(tr("Restore backup"), onClick = restore),
        SettingItem(tr("Help")),
        SettingItem(tr("Export log")) { log.launchOr("quacktv-log.txt") { vm.status.value = noFiles } },
        SettingItem(tr("Clear cache and history")) { dialog = "clear" },
        SettingItem(tr("Report to your server"), onOff(s.statusAddress.isNotEmpty())) { dialog = "report" },
        SettingItem(tr("Diagnostics")) { dialog = "diagnostics" },
        toggle(tr("Check for new versions on start (asks GitHub)"), s.checkForUpdates) { v -> s.copy(checkForUpdates = v) },
        SettingItem(tr("About"), BuildConfig.VERSION_NAME) { dialog = "about" },
    )
}

private fun hoursText(hours: Int) = "${if (hours > 0) "+" else ""}$hours h"

/** Playlists with their actions. */
@Composable
fun PlaylistsPane(vm: AppViewModel, modifier: Modifier = Modifier) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val current by vm.playlistId.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<PlaylistForm?>(null) }
    var actions by remember { mutableStateOf<Long?>(null) }
    var removing by remember { mutableStateOf<Long?>(null) }
    editing?.let { PlaylistDialog(vm, it) { editing = null } }
    playlists.firstOrNull { it.id == removing }?.let { p ->
        Confirm(p.name, tr("Remove this playlist? Its favourites, reminders and your changes to its channels are deleted too."), tr("Remove"), { removing = null }) { vm.delete(p.id) }
    }
    playlists.firstOrNull { it.id == actions }?.let { p ->
        Sheet(p.name, { actions = null }) {
            Column {
                Line(tr("Use this playlist")) { vm.selectPlaylist(p.id); actions = null }
                Line(tr("Refresh now")) { vm.refresh(p.id); actions = null }
                Line(tr("Refresh guide now")) { vm.refreshGuide(p.id); actions = null }
                Line(tr("Edit")) { vm.status.value = null; editing = vm.form(p); actions = null }
                Line(tr("Remove")) { removing = p.id; actions = null }
            }
        }
    }
    LazyColumn(modifier) {
        item { Line(tr("＋ Add playlist")) { vm.status.value = null; editing = PlaylistForm() } }
        items(playlists, key = { it.id }) { p ->
            Line(
                p.name, selected = p.id == current,
                value = if (p.refreshed == 0L) tr("Not imported") else "${dayText(p.refreshed)} ${timeText(p.refreshed)}",
            ) { actions = p.id }
        }
        status?.let { item { Text(it, Modifier.padding(16.dp).announced(), color = MaterialTheme.colorScheme.primary) } }
    }
}

private fun themeName(theme: String) = when (theme) { "Light" -> tr("Light"); "System" -> tr("Same as device"); else -> tr("Dark") }

private fun accentName(accent: String) = when (accent) {
    "Blue" -> tr("Blue"); "Green" -> tr("Green"); "Teal" -> tr("Teal"); "Purple" -> tr("Purple"); "Pink" -> tr("Pink"); else -> tr("Gold")
}

/** The TVs found on the network; a QuackTV asks for its code once. */
@Composable
fun CastDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val radio = state.channel?.kind == Kind.RADIO
    val context = LocalContext.current
    val found by remember { discover(context) }.collectAsStateWithLifecycle(emptyList())
    var pairing by remember { mutableStateOf<CastDevice?>(null) }
    var code by remember { mutableStateOf("") }
    val tv = pairing
    if (tv != null) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        fun play() {
            val typed = TvLink.normalise(code) ?: return
            vm.castCodes.keep(tv.key, typed)
            vm.refusedCodes.remove(tv.key)
            vm.castTo(tv)
            onDismiss()
        }
        Sheet(
            tv.name, onDismiss, close = tr("Cancel"),
            confirm = {
                TextButton(
                    { play() },
                    Modifier.focusRing(20.dp), enabled = TvLink.normalise(code) != null,
                ) { Text(tr("Play")) }
            },
        ) {
            Column {
                Field(code, tr("Code shown on the TV"), Modifier.focusRequester(first), address = true, onDone = { play() }) { code = it }
                // The likely slips when copying it from the screen.
                if (code.uppercase().any { it in "01IO" }) Text(tr("The code never uses 0, 1, I or O."), Modifier.announced())
            }
        }
        return
    }
    Sheet(tr("Play on TV"), onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // Speakers are only of use for radio.
            val shown = found.filter { it.screen || radio }
            if (shown.isEmpty()) Text(tr("Looking for TVs… Both must be on the same Wi-Fi."), Modifier.announced())
            shown.forEach { device ->
                Line(device.name, value = if (device.google) "Google Cast" else "QuackTV") {
                    if (!device.google && (vm.castCodes.of(device.key) == null || device.key in vm.refusedCodes)) pairing = device
                    else { vm.castTo(device); onDismiss() }
                }
            }
            if (shown.any { it.google }) {
                Text(tr("With Google Cast, the stream address, with any login in it, is sent to the chosen device."), style = MaterialTheme.typography.bodySmall)
            }
            Text(
                tr("QuackTV on a TV appears when it is open and “Let phones play on this TV” is on in its Settings."),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
