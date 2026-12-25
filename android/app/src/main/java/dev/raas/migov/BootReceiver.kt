package dev.raas.migov

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts background sync after reboot when this device already has a MIGOV identity. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val appContext = context.applicationContext
        val data = runCatching { LocalStore(appContext).load() }.getOrNull() ?: return
        if (data.identity != null) SyncService.start(appContext)
    }
}
