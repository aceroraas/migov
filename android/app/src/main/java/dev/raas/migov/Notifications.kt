package dev.raas.migov

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.atomic.AtomicInteger

/**
 * Local notifications (no FCM): sync service status + alerts for incoming events that need
 * a specific member's attention. Background delivery is done by [SyncService] + WorkManager.
 */
object Notifier {
    const val CHANNEL_SYNC = "migov_sync"
    const val CHANNEL_ALERTS = "migov_alerts"
    const val CHANNEL_UPDATES = "migov_updates"
    const val SERVICE_NOTIF_ID = 7001
    const val UPDATE_NOTIF_ID = 7002
    private val nextId = AtomicInteger(7100)

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val sync = NotificationChannel(
            CHANNEL_SYNC,
            "MIGOV · sincronización",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantiene MIGOV conectado para recibir datos de la familia."
            setShowBadge(false)
        }
        val alerts = NotificationChannel(
            CHANNEL_ALERTS,
            "MIGOV · avisos",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Avisos de pagos, multas, trabajos, caja y cambios del país."
        }
        val updates = NotificationChannel(
            CHANNEL_UPDATES,
            "MIGOV · actualizaciones",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Avisos de nuevas versiones aprobadas por Gobierno."
        }
        nm.createNotificationChannel(sync)
        nm.createNotificationChannel(alerts)
        nm.createNotificationChannel(updates)
    }

    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun foregroundNotification(context: Context, lang: String): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_SYNC)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("MIGOV")
            .setContentText(
                t(
                    lang,
                    "Sincronizando en segundo plano con tu familia.",
                    "Sincronizando em segundo plano com sua família."
                )
            )
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun JsonObject.s(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    private fun JsonObject.b(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.let { it.isString && it.content == "true" || it.content == "true" } ?: false

    private fun targetMinorId(state: CountryState, type: String, payload: JsonObject): String = when (type) {
        "fine.create", "payment.request" -> payload.s("minorId")
        "job.publish" -> payload.s("assigneeId")
        "fine.accept", "fine.appeal", "fine.pay", "fine.appeal.resolve", "fine.indulto" ->
            state.fines.firstOrNull { it.id == (payload.s("fineId").ifBlank { payload.s("id") }) }?.minorId.orEmpty()
        "payment.cancel", "payment.gov", "payment.bank", "payment.settle" ->
            state.paymentRequests.firstOrNull { it.id == payload.s("id") }?.minorId.orEmpty()
        "job.confirm", "job.reject", "payroll.issue" -> {
            val job = state.jobs.firstOrNull { it.id == payload.s("jobId") }
            job?.instances?.firstOrNull { it.id == payload.s("instanceId") }?.minorId
                ?: job?.assigneeId.orEmpty()
        }
        "job.cancel" -> state.jobs.firstOrNull { it.id == payload.s("jobId") }?.assigneeId.orEmpty()
        "transfer.execute", "transfer.reject" ->
            state.transfers.firstOrNull { it.id == payload.s("id") }?.fromId.orEmpty()
        else -> ""
    }

    /** Whether an event applied on this device should alert the local member's role. */
    fun shouldNotify(state: CountryState, role: String, localId: String, type: String, payload: JsonObject): Boolean {
        val targetMinor = targetMinorId(state, type, payload)
        val minorIsMe = targetMinor.isBlank() || targetMinor == localId
        return when (type) {
            "cash.move", "rate.set", "month.close", "budget.approve", "retribution.set",
            "rules.set", "inflation.set", "inflation.clear", "maintenance.adjust", "minor.settle" ->
                role == Roles.GOVERNMENT || role == Roles.BANK
            "member.added", "member.role.set", "member.update", "member.recover" ->
                role == Roles.GOVERNMENT || role == Roles.BANK || role == Roles.OBSERVER
            "job.publish" -> role == Roles.MINOR && minorIsMe
            "job.accept", "job.complete" -> role == Roles.GOVERNMENT
            "job.confirm", "job.reject", "job.cancel", "payroll.issue" -> role == Roles.MINOR && minorIsMe
            "fine.create", "fine.appeal.resolve", "fine.indulto" -> role == Roles.MINOR && minorIsMe
            "fine.accept", "fine.appeal", "fine.pay" -> role == Roles.GOVERNMENT
            "payment.request", "payment.cancel" -> role == Roles.GOVERNMENT
            "payment.gov" -> role == Roles.BANK || (role == Roles.MINOR && targetMinor == localId)
            "payment.bank", "payment.settle" -> role == Roles.MINOR && minorIsMe
            "transfer.request" -> role == Roles.BANK
            "transfer.execute", "transfer.reject" -> role == Roles.MINOR && minorIsMe
            else -> false
        }
    }

    private fun describe(lang: String, type: String, payload: JsonObject, state: CountryState): Pair<String, String> {
        val payment = state.paymentRequests.firstOrNull { it.id == payload.s("id") }
        val job = state.jobs.firstOrNull { it.id == payload.s("jobId") }
        val instance = job?.instances?.firstOrNull { it.id == payload.s("instanceId") }
        val title = when (type) {
            "cash.move" -> t(lang, "Movimiento de caja", "Movimento de caixa")
            "rate.set" -> t(lang, "Nueva tasa anunciada", "Nova taxa anunciada")
            "month.close" -> t(lang, "Cierre mensual", "Fechamento mensal")
            "budget.approve" -> t(lang, "Presupuesto del mes", "Orçamento do mês")
            "job.publish" -> t(lang, "Trabajo nuevo", "Novo trabalho")
            "job.accept" -> t(lang, "Trabajo aceptado", "Trabalho aceito")
            "job.complete" -> t(lang, "Entrega para confirmar", "Entrega para confirmar")
            "job.confirm" -> t(lang, "Entrega confirmada", "Entrega confirmada")
            "job.reject" -> t(lang, "Entrega rechazada", "Entrega recusada")
            "job.cancel" -> t(lang, "Trabajo cancelado", "Trabalho cancelado")
            "payroll.issue" -> t(lang, "Nómina pagada", "Folha paga")
            "fine.create" -> t(lang, "Multa nueva", "Nova multa")
            "fine.accept" -> t(lang, "Multa aceptada", "Multa aceita")
            "fine.appeal" -> t(lang, "Apelación de multa", "Recurso de multa")
            "fine.appeal.resolve" -> t(lang, "Apelación resuelta", "Recurso resolvido")
            "fine.indulto" -> t(lang, "Indulto", "Indulto")
            "fine.pay" -> t(lang, "Multa pagada", "Multa paga")
            "payment.request" -> t(lang, "Pago solicitado", "Pagamento solicitado")
            "payment.cancel" -> t(lang, "Pago cancelado", "Pagamento cancelado")
            "payment.gov" -> if (payload.b("approve")) t(lang, "Pago aprobado y pagado", "Pagamento aprovado e pago") else t(lang, "Pago rechazado por Gobierno", "Pagamento recusado pelo Governo")
            "payment.bank" -> if (payload.b("approve")) t(lang, "Pago aprobado por Banco", "Pagamento aprovado pelo Banco") else t(lang, "Pago rechazado por Banco", "Pagamento recusado pelo Banco")
            "payment.settle" -> if (payload.s("outcome") == "PAID") t(lang, "Pago realizado", "Pagamento realizado") else t(lang, "Pago fallido", "Pagamento falhou")
            "transfer.request" -> t(lang, "Transferencia por ejecutar", "Transferência por executar")
            "transfer.execute" -> t(lang, "Transferencia ejecutada", "Transferência executada")
            "transfer.reject" -> t(lang, "Transferencia rechazada", "Transferência recusada")
            "member.added", "member.role.set", "member.update", "member.recover" ->
                t(lang, "Miembros del país", "Membros do país")
            "rules.set", "maintenance.adjust", "inflation.set", "inflation.clear", "retribution.set" ->
                t(lang, "Reglas del país", "Regras do país")
            "minor.settle" -> t(lang, "Cuenta liquidada", "Conta liquidada")
            else -> t(lang, "Novedad en MIGOV", "Novidade no MIGOV")
        }
        val detail = when (type) {
            "job.publish", "fine.create" -> payload.s("title")
            "payment.request" -> payload.s("concept")
            "payment.gov", "payment.bank", "payment.cancel", "payment.settle" -> payment?.concept.orEmpty()
            "job.confirm" -> when {
                job?.payMode == "DIRECT" -> t(lang, "Trabajo aprobado: pago directo acreditado a tu saldo.", "Trabalho aprovado: pagamento direto creditado no seu saldo.")
                instance?.payAt ?: 0L > 0L -> t(lang, "Trabajo aprobado. La nómina se paga el ${fmtTime(instance!!.payAt).take(10)}.", "Trabalho aprovado. A folha é paga em ${fmtTime(instance!!.payAt).take(10)}.")
                else -> t(lang, "Trabajo aprobado; nómina lista para pago automático.", "Trabalho aprovado; folha pronta para pagamento automático.")
            }
            "payroll.issue" -> (job?.title ?: "") + " · " + t(lang, "nómina pagada a tu saldo", "folha paga no seu saldo")
            else -> ""
        }
        val body = if (detail.isNotBlank()) detail else t(
            lang,
            "Hay una actualización en MIGOV. Toca para abrir.",
            "Há uma atualização no MIGOV. Toque para abrir."
        )
        return title to body
    }

    fun notifyEvent(
        context: Context,
        lang: String,
        state: CountryState,
        role: String,
        localId: String,
        type: String,
        payload: JsonObject
    ) {
        if (type == "state.sync" || type == "country.create") return
        if (role.isBlank()) return
        if (!shouldNotify(state, role, localId, type, payload)) return
        try {
            ensureChannels(context)
            val (title, body) = describe(lang, type, payload, state)
            val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            val id = nextId.incrementAndGet()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                NotificationManagerCompat.from(context).notify(id, notification)
            }
        } catch (_: Exception) {
            // Notifications must never break sync.
        }
    }
}
