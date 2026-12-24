package dev.raas.migov

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private fun paymentTone(status: String): Tone = when (status) {
    PaymentStatus.PAID -> Tone.SUCCESS
    PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY -> Tone.PRIMARY
    PaymentStatus.REJECTED, PaymentStatus.BLOCKED, PaymentStatus.FAILED -> Tone.DANGER
    else -> Tone.NEUTRAL
}

@Composable
fun PaymentsScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId }
    val role = me?.role ?: Roles.OBSERVER
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    val activeMethods = st.paymentMethods.filter { it.active }.map { it.name }

    var showForm by remember { mutableStateOf(false) }
    var amountText by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(activeMethods.firstOrNull() ?: "Pix") }
    var concept by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }

    LaunchedEffect(activeMethods) {
        if (activeMethods.isNotEmpty() && activeMethods.none { it == method }) method = activeMethods.first()
    }

    val myAcc = st.accounts[myId] ?: Account(myId)
    val blocking = Reducer.hasBlockingFine(st, myId)

    val subtitle = when (role) {
        Roles.MINOR -> t(lang, "Pide un pago; Gobierno aprueba y Banco paga.", "Peça um pagamento; Governo aprova e Banco paga.")
        Roles.GOVERNMENT -> t(lang, "Revisa y aprueba solicitudes de pago.", "Revise e aprove solicitações de pagamento.")
        Roles.BANK -> t(lang, "Valida y paga las solicitudes aprobadas.", "Valide e pague as solicitações aprovadas.")
        else -> t(lang, "Solicitudes de pago y su avance.", "Solicitações de pagamento e seu andamento.")
    }

    val ordered = st.paymentRequests.sortedWith(
        compareBy(
            { req ->
                when (role) {
                    Roles.GOVERNMENT -> if (req.status == PaymentStatus.REQUESTED) 0 else 1
                    Roles.BANK -> if (req.status == PaymentStatus.GOV_APPROVED || req.status == PaymentStatus.READY) 0 else 1
                    Roles.MINOR -> if (req.minorId == myId) 0 else 1
                    else -> 1
                }
            },
            { -it.createdAt }
        )
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(Icons.AutoMirrored.Filled.Send, t(lang, "Pagos", "Pagamentos"), subtitle)
        }
        if (localError != null) {
            item { ErrorLine(localError) }
        }

        if (role == Roles.MINOR && me?.settled != true) {
            item {
                BalanceHero(
                    label = t(lang, "Saldo libre", "Saldo livre"),
                    value = fmtMoney(myAcc.freeCents, st.currency),
                    note = t(lang, "Reservado: ", "Reservado: ") + fmtMoney(myAcc.reservedCents, st.currency),
                    emphasize = true
                )
            }
            if (blocking) {
                item {
                    NoticeTip(t(lang, "Tienes una multa pendiente o en apelación: no puedes pedir pagos hasta regularizarla.", "Você tem uma multa pendente ou em recurso: não pode pedir pagamentos até regularizar."))
                }
            }
            item {
                if (!showForm) {
                    PrimaryButton(
                        text = t(lang, "Pedir un pago", "Pedir um pagamento"),
                        enabled = !blocking,
                        onClick = { showForm = true; localError = null }
                    )
                } else {
                    SectionCard(title = t(lang, "Nuevo pago", "Novo pagamento")) {
                        Field(t(lang, "Monto (${st.currency})", "Valor (${st.currency})"), amountText, { amountText = it; localError = null }, numeric = true)
                        Text(t(lang, "Método", "Método"), style = MaterialTheme.typography.labelMedium)
                        if (activeMethods.isNotEmpty()) {
                            ChipPicker(activeMethods.map { it to it }, method, { method = it; localError = null })
                        } else {
                            Field(t(lang, "Método", "Método"), method, { method = it; localError = null })
                        }
                        Spacer(Modifier.height(4.dp))
                        Field(t(lang, "Concepto", "Conceito"), concept, { concept = it; localError = null })
                        Field(t(lang, "Detalles (opcional)", "Detalhes (opcional)"), details, { details = it; localError = null })
                        Spacer(Modifier.height(6.dp))
                        PrimaryButton(
                            text = t(lang, "Reservar y solicitar", "Reservar e solicitar"),
                            onClick = {
                                localError = null
                                val cents = parseAmountCents(amountText)
                                when {
                                    cents == null || cents <= 0 -> localError = t(lang, "Monto inválido.", "Valor inválido.")
                                    method.isBlank() -> localError = t(lang, "Falta el método.", "Falta o método.")
                                    concept.isBlank() -> localError = t(lang, "Falta el concepto.", "Falta o conceito.")
                                    else -> {
                                        repo.sendEvent(
                                            "payment.request",
                                            jsonObj(
                                                "id" to newEventId(),
                                                "amountCents" to cents,
                                                "method" to method.trim(),
                                                "concept" to concept.trim(),
                                                "details" to details.trim()
                                            )
                                        )
                                        amountText = ""; concept = ""; details = ""
                                        showForm = false
                                    }
                                }
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Cancelar", "Cancelar"),
                            onClick = { showForm = false; localError = null }
                        )
                    }
                }
            }
            item {
                NoticeTip(t(lang, "El monto queda reservado. Gobierno aprueba, Banco valida y luego paga.", "O valor fica reservado. Governo aprova, Banco valida e depois paga."))
            }
        } else if (role == Roles.MINOR) {
            item {
                NoticeTip(t(lang, "Tu cuenta ya fue liquidada al cumplir la mayoría de edad.", "Sua conta já foi liquidada ao completar a maioridade."))
            }
        }

        if (st.paymentRequests.isEmpty()) {
            item {
                EmptyState(
                    lang,
                    if (role == Roles.MINOR) "Todavía no pediste pagos." else "No hay solicitudes de pago.",
                    if (role == Roles.MINOR) "Você ainda não pediu pagamentos." else "Não há solicitações de pagamento."
                )
            }
        }

        items(ordered, key = { it.id }) { req ->
            val isOwner = role == Roles.MINOR && req.minorId == myId && me?.settled != true
            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        req.concept,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(statusName(lang, req.status), paymentTone(req.status))
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "${nameOf(req.minorId)} · ${fmtTime(req.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    fmtMoney(req.amountCents, st.currency),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                InfoRow(t(lang, "Método", "Método"), req.method)
                if (req.details.isNotBlank()) {
                    Text(req.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (req.govBy.isNotBlank()) {
                    InfoRow(t(lang, "Gobierno", "Governo"), nameOf(req.govBy) + if (req.govReason.isNotBlank()) " · ${req.govReason}" else "")
                }
                if (req.bankBy.isNotBlank()) {
                    InfoRow(t(lang, "Banco", "Banco"), nameOf(req.bankBy) + if (req.bankReason.isNotBlank()) " · ${req.bankReason}" else "")
                }
                if (req.status == PaymentStatus.PAID) {
                    InfoRow(t(lang, "Pagado real", "Pago real"), fmtMoney(req.realAmountCents, t(lang, "real", "real")))
                    InfoRow(t(lang, "Tasa usada", "Taxa usada"), fmtPpm(req.rateUsedPpm))
                    if (req.reference.isNotBlank()) InfoRow(t(lang, "Referencia", "Referência"), req.reference)
                }

                if (isOwner && req.status in listOf(PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY)) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar solicitud", "Cancelar solicitação"),
                        onClick = { repo.sendEvent("payment.cancel", jsonObj("id" to req.id)) }
                    )
                }
                if (role == Roles.GOVERNMENT && req.status == PaymentStatus.REQUESTED) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Aprobar", "Aprovar"),
                        onClick = { repo.sendEvent("payment.gov", jsonObj("id" to req.id, "approve" to true, "reason" to "")) }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Rechazar", "Recusar"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Rechazar pago (Gobierno)", "Recusar pagamento (Governo)"),
                                fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                confirmLabel = t(lang, "Rechazar", "Recusar")
                            ) { vals ->
                                prompt = null
                                repo.sendEvent("payment.gov", jsonObj("id" to req.id, "approve" to false, "reason" to vals.getOrElse(0) { "" }.trim()))
                            }
                        }
                    )
                }
                if (role == Roles.BANK && req.status == PaymentStatus.GOV_APPROVED) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Validar", "Validar"),
                        onClick = { repo.sendEvent("payment.bank", jsonObj("id" to req.id, "approve" to true, "reason" to "")) }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Rechazar", "Recusar"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Bloquear/rechazar pago (Banco)", "Bloquear/recusar pagamento (Banco)"),
                                fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                confirmLabel = t(lang, "Rechazar", "Recusar")
                            ) { vals ->
                                prompt = null
                                repo.sendEvent("payment.bank", jsonObj("id" to req.id, "approve" to false, "reason" to vals.getOrElse(0) { "" }.trim()))
                            }
                        }
                    )
                }
                if (role == Roles.BANK && req.status == PaymentStatus.READY) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Confirmar pago realizado", "Confirmar pagamento realizado"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Confirmar pago realizado", "Confirmar pagamento realizado"),
                                fields = listOf(t(lang, "Referencia", "Referência") to "pago-${shortId(req.id)}"),
                                confirmLabel = t(lang, "Marcar pagado", "Marcar pago")
                            ) { vals ->
                                prompt = null
                                repo.sendEvent(
                                    "payment.settle",
                                    jsonObj("id" to req.id, "outcome" to "PAID", "reference" to vals.getOrElse(0) { "" }.trim())
                                )
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Marcar pago fallido", "Marcar pagamento falho"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Marcar pago fallido (libera reserva)", "Marcar pagamento falho (libera reserva)"),
                                fields = listOf(t(lang, "Referencia / motivo", "Referência / motivo") to ""),
                                confirmLabel = t(lang, "Marcar fallido", "Marcar falho")
                            ) { vals ->
                                prompt = null
                                repo.sendEvent(
                                    "payment.settle",
                                    jsonObj("id" to req.id, "outcome" to "FAILED", "reference" to vals.getOrElse(0) { "" }.trim())
                                )
                            }
                        }
                    )
                }
            }
        }
    }
    prompt?.let { spec -> InputDialog(spec = spec, lang = lang, onDismiss = { prompt = null }) }
}
