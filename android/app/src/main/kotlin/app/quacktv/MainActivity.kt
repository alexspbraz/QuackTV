package app.quacktv

import app.quacktv.cast.receiveFromPhones
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ViewCompat
import android.os.SystemClock
import app.quacktv.ui.UpdateDialog
import app.quacktv.core.UrlSource
import androidx.lifecycle.ViewModelProvider
import app.quacktv.tr
import app.quacktv.Language
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.quacktv.playback.PlaybackService
import app.quacktv.ui.AppViewModel
import app.quacktv.ui.LocalTextScale
import app.quacktv.ui.MobileRoot
import app.quacktv.ui.QuackTheme
import androidx.compose.foundation.isSystemInDarkTheme
import app.quacktv.ui.TvRoot
import app.quacktv.ui.Video
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val PIP_ACTION = "app.quacktv.PIP"

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var inPip by mutableStateOf(false)
    private var startOnLive by mutableStateOf<Boolean?>(null)
    private var videoVisible = false
    private var resumeOnReturn = false
    private var controller: ListenableFuture<MediaController>? = null

    private val television by lazy {
        getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }
    private val canPip by lazy { Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }

    /** A television (or the TV interface) only gets picture-in-picture when the user has switched it on. */
    private val pipAllowed: Boolean
        get() {
            val settings = vm.settings.value
            return canPip && (settings.tvPictureInPicture || !(television || settings.interfaceMode == 1))
        }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra("step", 0)) {
                0 -> vm.engine.togglePause()
                else -> vm.zap(intent.getIntExtra("step", 0))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(PIP_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        val app = application as QuackApp
        // The service refuses a connection made before there is a player, so connect each time one appears.
        lifecycleScope.launch {
            app.engine.player.map { it != null }.distinctUntilChanged().collect { on ->
                controller?.let(MediaController::releaseFuture)
                controller = if (on) {
                    MediaController.Builder(this@MainActivity, SessionToken(this@MainActivity, ComponentName(this@MainActivity, PlaybackService::class.java))).buildAsync()
                } else null
            }
        }
        lifecycleScope.launch {
            val saved = app.prefs.flow.first()
            Language.set(saved.language) // before the first screen is drawn
            val resume = saved.startOnLastChannel && savedInstanceState == null && intent?.action != WATCH_REMINDER &&
                // Not over what another app handed over, nor again to a TV that is still playing.
                intent?.action != Intent.ACTION_VIEW && vm.casting.value == null
            val last = if (resume) app.repository.dao.lastWatched().first() else null
            if (last != null) vm.play(last)
            startOnLive = last != null
        }
        lifecycleScope.launch {
            vm.player.map { it.playing }.distinctUntilChanged().collect { updatePip() }
        }
        // Switching the setting (or the interface) must reach Android at once: it enters by itself from version 12.
        lifecycleScope.launch {
            vm.settings.map { it.tvPictureInPicture to it.interfaceMode }.distinctUntilChanged().collect { updatePip() }
        }

        closeWhenIdle()
        takeFromPhones()
        if (savedInstanceState == null) openFrom(intent)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val tv = when (settings.interfaceMode) { 1 -> true; 2 -> false; else -> television }
            val light = settings.theme == "Light" || (settings.theme == "System" && !isSystemInDarkTheme())
            // The system bar icons must follow the app's theme, not the device's.
            // After a rotation edge-to-edge goes back to the style of its first call, so this must run again.
            LocalConfiguration.current
            SideEffect {
                val bars = if (light) {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(bars, bars)
            }
            QuackTheme(lightTheme = light, accent = settings.accent) {
                val start = startOnLive ?: return@QuackTheme
                // The PiP window replaces the interface; this keeps which screen was open for the way back.
                val screens = rememberSaveableStateHolder()
                // Larger text on a television, for reading from the sofa.
                CompositionLocalProvider(LocalTextScale provides if (tv) 1.15f else 1f) {
                    if (!inPip) UpdateDialog(vm)
                    if (inPip) {
                        Video(vm, Modifier.fillMaxSize())
                    } else {
                        screens.SaveableStateProvider("ui") {
                            if (tv) TvRoot(vm, start, ::onVideoVisible) else MobileRoot(vm, start, ::onVideoVisible)
                        }
                    }
                }
            }
        }
    }

    /** A television with the setting on takes channels from paired phones while the app is on screen. */
    private fun takeFromPhones() = lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.settings.map { it.castReceiver && (it.interfaceMode == 1 || (it.interfaceMode == 0 && television)) }
                .distinctUntilChanged().collectLatest { on ->
                    if (!on) return@collectLatest
                    val log = (application as QuackApp).log
                    runCatching { receiveFromPhones(this@MainActivity, vm.castCodes, log::write, vm::fromPhone) }
                        .onFailure { if (it is kotlin.coroutines.cancellation.CancellationException) throw it else log.write("play on TV ${it.javaClass.simpleName}") }
                }
        }
    }

    private var lastActive = 0L

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastActive = SystemClock.elapsedRealtime()
    }

    /** Gets out of the way after a while with nothing on, so the TV's home screen (or a boot app) takes over. */
    private fun closeWhenIdle() = lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            lastActive = SystemClock.elapsedRealtime()
            while (true) {
                delay(5_000)
                val now = SystemClock.elapsedRealtime()
                val state = vm.player.value
                val minutes = vm.settings.value.closeIdleMinutes
                // A dialog or the on-screen keyboard takes the keys, so none reach this window.
                val typing = !hasWindowFocus() ||
                    ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
                if (state.playing || state.buffering || state.retrying || vm.busy.value || typing) {
                    lastActive = now
                } else if (minutes > 0 && now - lastActive >= minutes * 60_000L) {
                    vm.engine.stop()
                    finishAndRemoveTask()
                }
            }
        }
    }

    /** Nothing is decoded while no screen shows the picture. */
    private fun onVideoVisible(visible: Boolean) {
        // The PiP window replaces the whole interface; that is not leaving the video.
        if (inPip || visible == videoVisible) return
        videoVisible = visible
        if (visible) vm.engine.resume() else vm.engine.suspend()
        updatePip()
    }

    @RequiresApi(26)
    private fun pipParams(): PictureInPictureParams {
        fun action(step: Int, icon: Int, title: String) = RemoteAction(
            Icon.createWithResource(this, icon), title, title,
            PendingIntent.getBroadcast(
                this, step + 1, Intent(PIP_ACTION).setPackage(packageName).putExtra("step", step),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        val playing = vm.player.value.playing
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(
                listOf(
                    action(-1, android.R.drawable.ic_media_previous, tr("Previous channel")),
                    action(0, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, tr("Play or pause")),
                    action(1, android.R.drawable.ic_media_next, tr("Next channel")),
                ),
            )
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(pipAllowed && videoVisible && playing)
        return builder.build()
    }

    private fun updatePip() {
        if (Build.VERSION.SDK_INT >= 26 && canPip) runCatching { setPictureInPictureParams(pipParams()) }
    }

    // A stream or video handed over by another app. Network addresses only: never a file or content of this device.
    private fun openFrom(intent: Intent?) {
        if (intent?.action == WATCH_REMINDER) {
            // The Watch button of a reminder's notification.
            (application as QuackApp).reminders.dismiss(intent.getIntExtra("id", 0))
            ViewModelProvider(this)[AppViewModel::class.java]
                .watchChannel(intent.getLongExtra("playlist", 0), intent.getStringExtra("key").orEmpty())
        }
        if (intent?.action != Intent.ACTION_VIEW) return
        intent.dataString?.let { ViewModelProvider(this)[AppViewModel::class.java].playAddress(it, UrlSource.REMOTE_PLAYLIST) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12 and later enter by themselves (see setAutoEnterEnabled).
        if (Build.VERSION.SDK_INT in 26..30 && pipAllowed && videoVisible && vm.player.value.playing) {
            runCatching { enterPictureInPictureMode(pipParams()) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onStart() {
        super.onStart()
        (application as QuackApp).reminders.foreground.value = true
        if (resumeOnReturn && videoVisible) vm.engine.resume()
        resumeOnReturn = false
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        val app = application as QuackApp
        app.reminders.foreground.value = false
        // An alarm ignored while the app was open must be set again now the timer is off.
        app.scope.launch { app.reminders.arm() }
        val state = vm.player.value
        // A message means a reconnect may be pending; it must not start playing behind the user's back.
        val active = state.playing || state.buffering || state.message != null
        if (state.channel != null && !(vm.settings.value.backgroundAudio && state.playing)) {
            resumeOnReturn = active
            vm.engine.suspend()
        }
    }

    override fun onDestroy() {
        unregisterReceiver(pipReceiver)
        controller?.let(MediaController::releaseFuture)
        if (isFinishing && !vm.settings.value.backgroundAudio) vm.engine.release()
        super.onDestroy()
    }
}
