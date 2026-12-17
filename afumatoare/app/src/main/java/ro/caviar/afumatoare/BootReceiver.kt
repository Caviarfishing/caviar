package ro.caviar.afumatoare

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Pornește supravegherea și după repornirea telefonului. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) WatchService.start(ctx)
    }
}
