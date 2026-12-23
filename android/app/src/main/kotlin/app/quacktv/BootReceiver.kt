package app.quacktv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Whether Android lets the app open itself after a start: from version 10 that needs "draw over other apps". */
fun canStartOnBoot(context: Context) = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(context)

/** Opens the app once the device has started, if the user asked for that. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as QuackApp
        val pending = goAsync()
        app.scope.launch {
            try {
                if (app.prefs.flow.first().startOnBoot && canStartOnBoot(app)) {
                    app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } finally {
                pending.finish()
            }
        }
    }
}
