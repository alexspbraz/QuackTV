package app.quacktv

import android.content.Intent
import android.os.SystemClock
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** With nothing playing and no key pressed, the app closes itself after the chosen time. Takes over two minutes. */
@RunWith(AndroidJUnit4::class)
class IdleCloseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as QuackApp

    @Test fun closesAfterTheChosenTime() = runBlocking {
        app.prefs.update { it.copy(closeIdleMinutes = 2, startOnLastChannel = false, checkForUpdates = false) }
        val screen = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.runOnMainSync { screen.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        try {
            Thread.sleep(100_000)
            assertFalse("closed too early", screen.isFinishing)
            val end = SystemClock.elapsedRealtime() + 60_000
            while (!screen.isFinishing && SystemClock.elapsedRealtime() < end) Thread.sleep(1_000)
            assertTrue("still open", screen.isFinishing)
        } finally {
            app.prefs.update { it.copy(closeIdleMinutes = 0) }
        }
    }
}
