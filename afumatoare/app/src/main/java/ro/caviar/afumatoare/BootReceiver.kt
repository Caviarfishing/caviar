package ro.caviar.afumatoare

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** După repornirea telefonului, reia programul de afumare dacă era în curs. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && Prefs.p(ctx).getBoolean(Prefs.RUNNING, false)) {
            try { SmokeService.resume(ctx) } catch (_: Exception) { }
        }
    }
}
