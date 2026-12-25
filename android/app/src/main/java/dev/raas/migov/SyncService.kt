package dev.raas.migov

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the process alive and polling the relay while MIGOV is in the background,
 * like a messenger's foreground service. It works even when the PIN lock screen is up:
 * data is applied locally and notifications alert the member; unlock only gates the UI.
 */
class SyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? MigovApp
        val lang = app?.repo?.ui?.value?.language ?: "es"
        try {
            startForeground(Notifier.SERVICE_NOTIF_ID, Notifier.foregroundNotification(this, lang))
        } catch (_: Exception) {
            // If the OS refuses foreground promotion, WorkManager still retries periodically.
        }
        if (job == null || job?.isActive != true) {
            job = scope.launch {
                while (isActive) {
                    try {
                        app?.repo?.syncOnce()
                    } catch (_: Exception) {
                    }
                    delay(8_000L)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(context: Context) {
            try {
                val intent = Intent(context.applicationContext, SyncService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
            } catch (_: Exception) {
                // Background start restrictions: WorkManager remains as fallback.
            }
        }
    }
}
