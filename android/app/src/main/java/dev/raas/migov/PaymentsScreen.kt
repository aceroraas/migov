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

private fun paymentsGuide(lang: String): List<String> = listOf(
    t(
        lang,
        "El menor pide un pago con monto, método y concepto. Al pedirlo, ese monto queda reservado y sale de su saldo libre (no puede gastarlo en otra cosa mientras tanto).",
        "O menor pede um pagamento com valor, método e conceito. Ao pedir, esse valor fica reservado e sai do saldo livre (não pode gastá-lo em outra coisa enquanto isso)."
    ),
    t(
        lang,
        "Gobierno revisa y aprueba o rechaza la solicitud. Si aprueba, Banco valida; si alguno rechaza o el menor cancela, el monto reservado vuelve a su saldo libre.",
        "Governo revisa e aprova ou recusa a solicitação. Se aprovar, Banco valida; se algum recusar ou o menor cancelar, o valor reservado volta ao saldo livre."
    ),
    t(
        lang,
        "Banco confirma el pago real: se descuenta la caja real convertida a la tasa vigente (exige cobertura ≥ 100% y que el menor no tenga multa bloqueante) y se consume la reserva. Si marca fallido, la reserva vuelve al menor.",
        "Banco confirma o pagamento real: desconta-se do caixa real convertido pela taxa vigente (exige cobertura ≥ 100% e que o menor não tenha multa bloqueante) e consome-se a reserva. Se marcar falho, a reserva volta ao menor."
    ),
    t(
        lang,
        "Pagar un pago externo no cambia el presupuesto disponible (el saldo del menor ya estaba respaldado). Cada acción pide confirmación con su impacto.",
        "Pagar um pagamento externo não muda o orçamento disponível (o saldo do menor já estava respaldado). Cada ação pede confirmação com seu impacto."
    )
)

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
    val me = st.members.firstOrNull { it.deviceId == myId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    if (!Roles.canSeeModule(role, "payments")) return
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    val activeMethods = st.paymentMethods.filter { it.active }.map { it.name }

    var showForm by remember { mutableStateOf(false) }
    var amountText by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(activeMethods.firstOrNull() ?: "Pix") }
    var concept by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }
    var showGuide by remember { mutableStateOf(false) }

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
            ModuleHeader(Icons.AutoMirrored.Filled.Send, t(lang, "Pagos", "Pagamentos"), subtitle, onHelp = { showGuide = true })
        }
        item {
            FirstTimeGuide(
                title = t(lang, "Cómo funcionan los pagos", "Como funcionam os pagamentos"),
                lines = paymentsGuide(lang).take(3),
                lang = lang,
                seen = "payments" in ui.data.seenGuides,
                onSeen = { repo.markGuideSeen("payments") }
            )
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
                                        val newFree = (myAcc.freeCents - cents).coerceAtLeast(0L)
                                        repo.proposeChange(
                                            type = "payment.request",
                                            payload = jsonObj(
                                                "id" to newEventId(),
                                                "amountCents" to cents,
                                                "method" to method.trim(),
                                                "concept" to concept.trim(),
                                                "details" to details.trim()
                                            ),
                                            title = t(lang, "Pedir pago: ${concept.trim()}", "Pedir pagamento: ${concept.trim()}"),
                                            impacts = listOf(
                                                t(
                                                    lang,
                                                    "Monto ${fmtMoney(cents, st.currency)} por ${method.trim()}" + if (details.trim().isNotBlank()) " · ${details.trim()}" else "",
                                                    "Valor ${fmtMoney(cents, st.currency)} por ${method.trim()}" + if (details.trim().isNotBlank()) " · ${details.trim()}" else ""
                                                ),
                                                t(
                                                    lang,
                                                    "Se reserva ese monto: saldo libre ${fmtMoney(myAcc.freeCents, st.currency)} → ${fmtMoney(newFree, st.currency)}; reservado ${fmtMoney(myAcc.reservedCents, st.currency)} → ${fmtMoney(myAcc.reservedCents + cents, st.currency)}.",
                                                    "Esse valor fica reservado: saldo livre ${fmtMoney(myAcc.freeCents, st.currency)} → ${fmtMoney(newFree, st.currency)}; reservado ${fmtMoney(myAcc.reservedCents, st.currency)} → ${fmtMoney(myAcc.reservedCents + cents, st.currency)}."
                                                ),
                                                t(lang, "No sale dinero todavía: Gobierno aprueba y Banco valida y paga. Si se rechaza o cancelas, vuelve a tu saldo libre.", "Ainda não sai dinheiro: Governo aprova e Banco valida e paga. Se for recusado ou você cancelar, volta ao seu saldo livre."),
                                                t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                            ),
                                            confirmLabel = t(lang, "Reservar y solicitar", "Reservar e solicitar")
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
                        onClick = {
                            repo.proposeChange(
                                type = "payment.cancel",
                                payload = jsonObj("id" to req.id),
                                title = t(lang, "Cancelar solicitud de pago", "Cancelar solicitação de pagamento"),
                                impacts = listOf(
                                    t(lang, "La solicitud «${req.concept}» se cancela y ya no se pagará.", "A solicitação «${req.concept}» é cancelada e não será mais paga."),
                                    t(lang, "Se libera la reserva de ${fmtMoney(req.amountCents, st.currency)} y vuelve a tu saldo libre.", "A reserva de ${fmtMoney(req.amountCents, st.currency)} é liberada e volta ao seu saldo livre."),
                                    t(lang, "Queda en el Historial.", "Fica no Histórico.")
                                ),
                                confirmLabel = t(lang, "Cancelar solicitud", "Cancelar solicitação")
                            )
                        }
                    )
                }
                if (role == Roles.GOVERNMENT && req.status == PaymentStatus.REQUESTED) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Aprobar", "Aprovar"),
                        onClick = {
                            repo.proposeChange(
                                type = "payment.gov",
                                payload = jsonObj("id" to req.id, "approve" to true, "reason" to ""),
                                title = t(lang, "Aprobar pago «${req.concept}»", "Aprovar pagamento «${req.concept}»"),
                                impacts = listOf(
                                    t(lang, "Apruebas la solicitud de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)} (${req.method}).", "Você aprova a solicitação de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)} (${req.method})."),
                                    t(lang, "Pasa a Banco para validar y pagar. Aprobar no mueve dinero todavía; el monto sigue reservado.", "Passa ao Banco para validar e pagar. Aprovar não move dinheiro ainda; o valor continua reservado."),
                                    t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                ),
                                confirmLabel = t(lang, "Aprobar pago", "Aprovar pagamento")
                            )
                        }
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
                                val reason = vals.getOrElse(0) { "" }.trim()
                                repo.proposeChange(
                                    type = "payment.gov",
                                    payload = jsonObj("id" to req.id, "approve" to false, "reason" to reason),
                                    title = t(lang, "Rechazar pago «${req.concept}»", "Recusar pagamento «${req.concept}»"),
                                    impacts = listOf(
                                        t(lang, "Rechazas la solicitud de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)}.", "Você recusa a solicitação de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)}."),
                                        t(lang, "Se libera la reserva y el monto vuelve al saldo libre del menor.", "A reserva é liberada e o valor volta ao saldo livre do menor."),
                                        t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Rechazar pago", "Recusar pagamento")
                                )
                            }
                        }
                    )
                }
                if (role == Roles.BANK && req.status == PaymentStatus.GOV_APPROVED) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Validar", "Validar"),
                        onClick = {
                            repo.proposeChange(
                                type = "payment.bank",
                                payload = jsonObj("id" to req.id, "approve" to true, "reason" to ""),
                                title = t(lang, "Validar pago «${req.concept}»", "Validar pagamento «${req.concept}»"),
                                impacts = listOf(
                                    t(lang, "Validas la solicitud aprobada de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)} (${req.method}).", "Você valida a solicitação aprovada de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)} (${req.method})."),
                                    t(lang, "Queda lista para confirmar el pago real. Validar no mueve dinero todavía; el monto sigue reservado.", "Fica pronta para confirmar o pagamento real. Validar não move dinheiro ainda; o valor continua reservado."),
                                    t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                ),
                                confirmLabel = t(lang, "Validar pago", "Validar pagamento")
                            )
                        }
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
                                val reason = vals.getOrElse(0) { "" }.trim()
                                repo.proposeChange(
                                    type = "payment.bank",
                                    payload = jsonObj("id" to req.id, "approve" to false, "reason" to reason),
                                    title = t(lang, "Bloquear pago «${req.concept}»", "Bloquear pagamento «${req.concept}»"),
                                    impacts = listOf(
                                        t(lang, "Bloqueas la solicitud de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)}.", "Você bloqueia a solicitação de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)}."),
                                        t(lang, "Se libera la reserva y el monto vuelve al saldo libre del menor.", "A reserva é liberada e o valor volta ao saldo livre do menor."),
                                        t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Rechazar pago", "Recusar pagamento")
                                )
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
                                val reference = vals.getOrElse(0) { "" }.trim()
                                val rate = Reducer.effectiveRatePpm(st, System.currentTimeMillis())
                                val real = if (rate > 0) req.amountCents * 1_000_000L / rate else 0L
                                repo.proposeChange(
                                    type = "payment.settle",
                                    payload = jsonObj("id" to req.id, "outcome" to "PAID", "reference" to reference),
                                    title = t(lang, "Confirmar pago real de «${req.concept}»", "Confirmar pagamento real de «${req.concept}»"),
                                    impacts = listOf(
                                        t(lang, "Marcas como pagado el pago de ${fmtMoney(req.amountCents, st.currency)} a ${nameOf(req.minorId)} (${req.method}). Referencia: ${reference.ifBlank { "—" }}.", "Você marca como pago o pagamento de ${fmtMoney(req.amountCents, st.currency)} a ${nameOf(req.minorId)} (${req.method}). Referência: ${reference.ifBlank { "—" }}."),
                                        t(lang, "Se descuentan ~${fmtMoney(real, "real")} de la caja real a la tasa vigente (${fmtPpm(rate)}) y se consume la reserva del menor; no cambia el presupuesto disponible.", "Descontam-se ~${fmtMoney(real, "real")} do caixa real pela taxa vigente (${fmtPpm(rate)}) e consome-se a reserva do menor; não muda o orçamento disponível."),
                                        t(lang, "Exige cobertura ≥ 100% y que el menor no tenga multa bloqueante; si no, se rechaza.", "Exige cobertura ≥ 100% e que o menor não tenha multa bloqueante; se não, é recusado."),
                                        t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Marcar pagado", "Marcar pago")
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
                                val reference = vals.getOrElse(0) { "" }.trim()
                                repo.proposeChange(
                                    type = "payment.settle",
                                    payload = jsonObj("id" to req.id, "outcome" to "FAILED", "reference" to reference),
                                    title = t(lang, "Marcar pago fallido", "Marcar pagamento falho"),
                                    impacts = listOf(
                                        t(lang, "El pago de ${fmtMoney(req.amountCents, st.currency)} a ${nameOf(req.minorId)} se marca como fallido" + if (reference.isNotBlank()) " · referencia/motivo: $reference" else ".", "O pagamento de ${fmtMoney(req.amountCents, st.currency)} a ${nameOf(req.minorId)} é marcado como falho" + if (reference.isNotBlank()) " · referência/motivo: $reference" else "."),
                                        t(lang, "Se libera la reserva de ${fmtMoney(req.amountCents, st.currency)} y vuelve al saldo libre del menor. No se toca la caja real.", "A reserva de ${fmtMoney(req.amountCents, st.currency)} é liberada e volta ao saldo livre do menor. O caixa real não é tocado."),
                                        t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Marcar fallido", "Marcar falho")
                                )
                            }
                        }
                    )
                }
            }
        }
    }
    prompt?.let { spec -> InputDialog(spec = spec, lang = lang, onDismiss = { prompt = null }) }
    if (showGuide) {
        GuideDialog(
            title = t(lang, "Guía de pagos", "Guia de pagamentos"),
            lines = paymentsGuide(lang),
            lang = lang,
            onDismiss = { showGuide = false }
        )
    }
}
