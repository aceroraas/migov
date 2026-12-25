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
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private fun finesGuide(lang: String): List<String> = listOf(
    t(
        lang,
        "Gobierno emite multas con motivo y monto. Una multa pendiente o en apelación bloquea los pagos y transferencias del menor hasta que la acepte, apele o reciba indulto.",
        "Governo emite multas com motivo e valor. Uma multa pendente ou em recurso bloqueia os pagamentos e transferências do menor até que ele aceite, recorra ou receba indulto."
    ),
    t(
        lang,
        "El menor puede aceptar (se cobra hasta 80% de su saldo libre y el resto queda como deuda) o apelar (paga un costo de apelación y Gobierno decide). También puede hacer pagos voluntarios de su deuda.",
        "O menor pode aceitar (cobra-se até 80% do saldo livre e o resto fica como dívida) ou recorrer (paga um custo de recurso e Governo decide). Também pode fazer pagamentos voluntários da dívida."
    ),
    t(
        lang,
        "Gobierno resuelve apelaciones: aceptar anula la multa; reducir cobra solo un porcentaje; rechazar cobra 90%. El indulto (total o parcial) perdona o baja la deuda en cualquier estado.",
        "Governo resolve recursos: aceitar anula a multa; reduzir cobra só uma porcentagem; recusar cobra 90%. O indulto (total ou parcial) perdoa ou reduz a dívida em qualquer estado."
    ),
    t(
        lang,
        "Lo pagado por multas entra al presupuesto disponible del país. Cada acción pide confirmación con su impacto.",
        "O pago de multas entra no orçamento disponível do país. Cada ação pede confirmação com seu impacto."
    )
)

private fun fineTone(status: String): Tone = when (status) {
    FineStatus.PENDING, FineStatus.APPEAL_PENDING -> Tone.WARNING
    FineStatus.ACCEPTED -> Tone.PRIMARY
    FineStatus.DECIDED, FineStatus.CLOSED -> Tone.SUCCESS
    else -> Tone.NEUTRAL
}

@Composable
fun FinesScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    if (!Roles.canSeeModule(role, "fines")) return
    val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }

    var showCreate by remember { mutableStateOf(false) }
    var createMinor by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }
    var showGuide by remember { mutableStateOf(false) }

    val subtitle = when (role) {
        Roles.GOVERNMENT -> t(lang, "Emite multas y resuelve apelaciones con motivo.", "Emita multas e resolva recursos com motivo.")
        Roles.MINOR -> t(lang, "Revisa tus multas: puedes pagar o apelar.", "Veja suas multas: você pode pagar ou recorrer.")
        else -> t(lang, "Multas del país y su estado de resolución.", "Multas do país e seu estado de resolução.")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(Icons.Default.Warning, t(lang, "Multas", "Multas"), subtitle, onHelp = { showGuide = true })
        }
        item {
            FirstTimeGuide(
                title = t(lang, "Cómo funcionan las multas", "Como funcionam as multas"),
                lines = finesGuide(lang).take(3),
                lang = lang,
                seen = "fines" in ui.data.seenGuides,
                onSeen = { repo.markGuideSeen("fines") }
            )
        }
        if (role == Roles.MINOR) {
            item {
                NoticeTip(t(lang, "Una multa pendiente o en apelación bloquea nuevos pagos y transferencias.", "Uma multa pendente ou em recurso bloqueia novos pagamentos e transferências."))
            }
        }
        if (localError != null) {
            item { ErrorLine(localError) }
        }

        if (role == Roles.GOVERNMENT) {
            item {
                if (!showCreate) {
                    PrimaryButton(
                        text = t(lang, "Crear multa", "Criar multa"),
                        onClick = { showCreate = true; localError = null }
                    )
                } else {
                    SectionCard(title = t(lang, "Nueva multa", "Nova multa")) {
                        Text(t(lang, "Menor", "Menor"), style = MaterialTheme.typography.labelMedium)
                        if (minors.isEmpty()) {
                            Text(t(lang, "No hay menores activos.", "Não há menores ativos."), style = MaterialTheme.typography.bodySmall)
                        } else {
                            ChipPicker(minors.map { it.deviceId to it.name }, createMinor, { createMinor = it; localError = null })
                        }
                        Field(t(lang, "Título", "Título"), title, { title = it; localError = null })
                        Field(t(lang, "Motivo", "Motivo"), reason, { reason = it; localError = null }, singleLine = false)
                        Field(t(lang, "Monto (${st.currency})", "Valor (${st.currency})"), amountText, { amountText = it; localError = null }, numeric = true)
                        Spacer(Modifier.height(6.dp))
                        PrimaryButton(
                            text = t(lang, "Emitir multa", "Emitir multa"),
                            onClick = {
                                localError = null
                                val amount = parseAmountCents(amountText)
                                when {
                                    title.isBlank() || reason.isBlank() -> localError = t(lang, "Faltan título o motivo.", "Faltam título ou motivo.")
                                    createMinor == null -> localError = t(lang, "Elige un menor.", "Escolha um menor.")
                                    amount == null || amount <= 0 -> localError = t(lang, "Monto inválido.", "Valor inválido.")
                                    else -> {
                                        val minorName = nameOf(createMinor ?: "")
                                        repo.proposeChange(
                                            type = "fine.create",
                                            payload = jsonObj(
                                                "id" to newEventId(),
                                                "minorId" to createMinor,
                                                "title" to title.trim(),
                                                "reason" to reason.trim(),
                                                "amountCents" to amount
                                            ),
                                            title = t(lang, "Emitir multa a $minorName", "Emitir multa a $minorName"),
                                            impacts = listOf(
                                                t(
                                                    lang,
                                                    "Multa «${title.trim()}» de ${fmtMoney(amount, st.currency)} para $minorName. Motivo: ${reason.trim()}",
                                                    "Multa «${title.trim()}» de ${fmtMoney(amount, st.currency)} para $minorName. Motivo: ${reason.trim()}"
                                                ),
                                                t(lang, "Mientras esté pendiente o en apelación, $minorName no podrá pedir pagos ni transferir.", "Enquanto estiver pendente ou em recurso, $minorName não poderá pedir pagamentos nem transferir."),
                                                t(lang, "No mueve dinero todavía; queda firmado en el Historial.", "Não move dinheiro ainda; fica assinado no Histórico.")
                                            ),
                                            confirmLabel = t(lang, "Emitir multa", "Emitir multa")
                                        )
                                        title = ""; reason = ""; amountText = ""; createMinor = null; showCreate = false
                                    }
                                }
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Cancelar", "Cancelar"),
                            onClick = { showCreate = false; localError = null }
                        )
                    }
                }
            }
        }

        if (st.fines.isEmpty()) {
            item {
                EmptyState(
                    lang,
                    if (role == Roles.MINOR) "No tienes multas." else "No hay multas.",
                    if (role == Roles.MINOR) "Você não tem multas." else "Não há multas."
                )
            }
        }

        items(st.fines.reversed(), key = { it.id }) { fine ->
            val isOwner = role == Roles.MINOR && fine.minorId == myId && me?.settled != true
            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        fine.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(statusName(lang, fine.status), fineTone(fine.status))
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "${nameOf(fine.minorId)} · ${fmtTime(fine.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (fine.reason.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(fine.reason, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            t(lang, "Monto", "Valor"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            fmtMoney(fine.amountCents, st.currency),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            t(lang, "Pagado ", "Pago ") + fmtMoney(fine.paidCents, st.currency),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            t(lang, "Deuda ", "Dívida ") + fmtMoney(fine.debtCents, st.currency),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (fine.debtCents > 0) FontWeight.Bold else FontWeight.Normal,
                            color = if (fine.debtCents > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (fine.appealCostCents > 0) {
                    InfoRow(t(lang, "Costo de apelación", "Custo do recurso"), fmtMoney(fine.appealCostCents, st.currency))
                }
                if (fine.resolution.isNotBlank()) {
                    InfoRow(t(lang, "Resolución", "Resolução"), statusName(lang, fine.resolution))
                }

                if (isOwner && fine.status == FineStatus.PENDING) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Aceptar y pagar", "Aceitar e pagar"),
                        onClick = {
                            repo.proposeChange(
                                type = "fine.accept",
                                payload = jsonObj("fineId" to fine.id),
                                title = t(lang, "Aceptar multa «${fine.title}»", "Aceitar multa «${fine.title}»"),
                                impacts = listOf(
                                    t(lang, "Se cobra de tu saldo libre hasta el 80% disponible para cubrir la multa de ${fmtMoney(fine.amountCents, st.currency)}; lo que no alcance queda como deuda.", "Cobra-se do seu saldo livre até 80% disponível para cobrir a multa de ${fmtMoney(fine.amountCents, st.currency)}; o que faltar fica como dívida."),
                                    t(lang, "Lo pagado entra al presupuesto del país; la multa deja de estar pendiente y se desbloquean pagos y transferencias si no queda deuda con otras multas.", "O pago entra no orçamento do país; a multa deixa de estar pendente e libera pagamentos e transferências se não restar dívida com outras multas."),
                                    t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                ),
                                confirmLabel = t(lang, "Aceptar y pagar", "Aceitar e pagar")
                            )
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Apelar", "Recorrer"),
                        onClick = {
                            val cost = fine.amountCents * st.taxBps / 20000
                            repo.proposeChange(
                                type = "fine.appeal",
                                payload = jsonObj("fineId" to fine.id),
                                title = t(lang, "Apelar multa «${fine.title}»", "Recorrer multa «${fine.title}»"),
                                impacts = listOf(
                                    t(lang, "Se cobra un costo de apelación estimado de ${fmtMoney(cost, st.currency)} desde tu saldo libre (según el impuesto vigente ${fmtPctBps(st.taxBps)}).", "Cobra-se um custo de recurso estimado de ${fmtMoney(cost, st.currency)} do seu saldo livre (conforme o imposto vigente ${fmtPctBps(st.taxBps)})."),
                                    t(lang, "Gobierno resolverá: puede anularla, reducirla o rechazarla (rechazo cobra 90% del monto). Mientras tanto la multa sigue bloqueando pagos y transferencias.", "Governo vai resolver: pode anulá-la, reduzi-la ou recusá-la (recusa cobra 90% do valor). Enquanto isso a multa continua bloqueando pagamentos e transferências."),
                                    t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                ),
                                confirmLabel = t(lang, "Apelar", "Recorrer")
                            )
                        }
                    )
                }
                if (isOwner && fine.debtCents > 0) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Pago voluntario", "Pagamento voluntário"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Pagar multa", "Pagar multa"),
                                fields = listOf(t(lang, "Monto (${st.currency})", "Valor (${st.currency})") to amountInput(fine.debtCents)),
                                confirmLabel = t(lang, "Pagar", "Pagar")
                            ) { vals ->
                                prompt = null
                                val cents = parseAmountCents(vals.getOrElse(0) { "" })
                                if (cents == null || cents <= 0) {
                                    localError = errorText(lang, "invalid_amount")
                                } else {
                                    localError = null
                                    val pay = minOf(cents, fine.debtCents)
                                    repo.proposeChange(
                                        type = "fine.pay",
                                        payload = jsonObj("fineId" to fine.id, "amountCents" to cents),
                                        title = t(lang, "Pagar multa «${fine.title}»", "Pagar multa «${fine.title}»"),
                                        impacts = listOf(
                                            t(lang, "Se descuentan hasta ${fmtMoney(pay, st.currency)} de tu saldo libre (si alcanza; si no, lo disponible) y la deuda baja en la misma cantidad.", "Descontam-se até ${fmtMoney(pay, st.currency)} do seu saldo livre (se der; se não, o disponível) e a dívida cai na mesma quantidade."),
                                            t(lang, "Lo pagado entra al presupuesto del país; si la deuda llega a 0, la multa se cierra.", "O pago entra no orçamento do país; se a dívida chegar a 0, a multa é fechada."),
                                            t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                        ),
                                        confirmLabel = t(lang, "Pagar", "Pagar")
                                    )
                                }
                            }
                        }
                    )
                }

                if (role == Roles.GOVERNMENT && fine.status == FineStatus.APPEAL_PENDING) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        t(lang, "Resolver apelación", "Resolver recurso"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Aceptar apelación", "Aceitar recurso"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Aceptar apelación", "Aceitar recurso"),
                                fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                confirmLabel = t(lang, "Aceptar", "Aceitar")
                            ) { vals ->
                                prompt = null
                                val reason = vals.getOrElse(0) { "" }.trim()
                                repo.proposeChange(
                                    type = "fine.appeal.resolve",
                                    payload = jsonObj("fineId" to fine.id, "outcome" to "ACCEPT", "extraBps" to 0L, "reason" to reason),
                                    title = t(lang, "Aceptar apelación de «${fine.title}»", "Aceitar recurso de «${fine.title}»"),
                                    impacts = listOf(
                                        t(lang, "Se anula la multa: no se cobra nada más y la deuda pendiente queda en 0; la multa se cierra.", "A multa é anulada: não se cobra nada mais e a dívida pendente fica em 0; a multa é fechada."),
                                        t(lang, "Se desbloquean pagos y transferencias del menor si no tiene otras multas pendientes.", "Libera pagamentos e transferências do menor se ele não tiver outras multas pendentes."),
                                        t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Aceptar apelación", "Aceitar recurso")
                                )
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Reducir multa", "Reduzir multa"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Reducir multa", "Reduzir multa"),
                                fields = listOf(
                                    t(lang, "% del monto a cobrar (0-89)", "% do valor a cobrar (0-89)") to "50",
                                    t(lang, "Motivo", "Motivo") to ""
                                ),
                                confirmLabel = t(lang, "Aplicar", "Aplicar")
                            ) { vals ->
                                prompt = null
                                val bps = parsePercentBps(vals.getOrElse(0) { "" })
                                if (bps == null || bps !in 0..8900) {
                                    localError = t(lang, "Porcentaje fuera de rango (0 a 89).", "Percentual fora da faixa (0 a 89).")
                                } else {
                                    localError = null
                                    val reason = vals.getOrElse(1) { "" }.trim()
                                    val newAmount = fine.amountCents * bps / 10000L
                                    repo.proposeChange(
                                        type = "fine.appeal.resolve",
                                        payload = jsonObj("fineId" to fine.id, "outcome" to "REDUCE", "extraBps" to bps, "reason" to reason),
                                        title = t(lang, "Reducir multa «${fine.title}»", "Reduzir multa «${fine.title}»"),
                                        impacts = listOf(
                                            t(lang, "La multa baja a ${fmtPctBps(bps)} del monto original: ${fmtMoney(fine.amountCents, st.currency)} → ${fmtMoney(newAmount, st.currency)}.", "A multa cai para ${fmtPctBps(bps)} do valor original: ${fmtMoney(fine.amountCents, st.currency)} → ${fmtMoney(newAmount, st.currency)}."),
                                            t(lang, "Se cobra ese nuevo monto del saldo libre del menor hasta donde alcance; lo que no alcance queda como deuda.", "Cobra-se esse novo valor do saldo livre do menor até onde der; o que faltar fica como dívida."),
                                            t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                        ),
                                        confirmLabel = t(lang, "Aplicar reducción", "Aplicar redução")
                                    )
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Rechazar apelación", "Recusar recurso"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Rechazar apelación (cobra 90%)", "Recusar recurso (cobra 90%)"),
                                fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                confirmLabel = t(lang, "Rechazar", "Recusar")
                            ) { vals ->
                                prompt = null
                                val reason = vals.getOrElse(0) { "" }.trim()
                                val newAmount = fine.amountCents * 9000L / 10000L
                                repo.proposeChange(
                                    type = "fine.appeal.resolve",
                                    payload = jsonObj("fineId" to fine.id, "outcome" to "DENY", "extraBps" to 9000L, "reason" to reason),
                                    title = t(lang, "Rechazar apelación de «${fine.title}»", "Recusar recurso de «${fine.title}»"),
                                    impacts = listOf(
                                        t(lang, "Al rechazar la apelación se cobra el 90% del monto: ${fmtMoney(newAmount, st.currency)}. Se descuenta del saldo libre y lo que no alcance queda como deuda.", "Ao recusar o recurso cobra-se 90% do valor: ${fmtMoney(newAmount, st.currency)}. Desconta-se do saldo livre e o que faltar fica como dívida."),
                                        t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Rechazar apelación", "Recusar recurso")
                                )
                            }
                        }
                    )
                }
                if (role == Roles.GOVERNMENT) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        t(lang, "Indulto", "Indulto"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Indulto total", "Indulto total"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Indulto total", "Indulto total"),
                                fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                confirmLabel = t(lang, "Indultar", "Indultar")
                            ) { vals ->
                                prompt = null
                                val reason = vals.getOrElse(0) { "" }.trim()
                                repo.proposeChange(
                                    type = "fine.indulto",
                                    payload = jsonObj("fineId" to fine.id, "full" to true, "reason" to reason),
                                    title = t(lang, "Indulto total de «${fine.title}»", "Indulto total de «${fine.title}»"),
                                    impacts = listOf(
                                        t(lang, "Se perdona toda la deuda pendiente (${fmtMoney(fine.debtCents, st.currency)}) y la multa se cierra.", "Perdoa-se toda a dívida pendente (${fmtMoney(fine.debtCents, st.currency)}) e a multa é fechada."),
                                        t(lang, "No mueve dinero; el menor se desbloquea si no tiene otras multas pendientes. Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}.", "Não move dinheiro; o menor é desbloqueado se não tiver outras multas pendentes. Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}."),
                                        t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Indultar", "Indultar")
                                )
                            }
                        }
                    )
                    if (fine.status != FineStatus.CLOSED) {
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Indulto parcial", "Indulto parcial"),
                            onClick = {
                                prompt = PromptSpec(
                                    title = t(lang, "Indulto parcial", "Indulto parcial"),
                                    fields = listOf(
                                        t(lang, "Nuevo monto (${st.currency})", "Novo valor (${st.currency})") to amountInput(fine.amountCents),
                                        t(lang, "Motivo", "Motivo") to ""
                                    ),
                                    confirmLabel = t(lang, "Aplicar", "Aplicar")
                                ) { vals ->
                                    prompt = null
                                    val cents = parseAmountCents(vals.getOrElse(0) { "" })
                                    if (cents == null || cents <= 0 || cents > fine.amountCents) {
                                        localError = t(lang, "Monto inválido (debe ser 1..monto original).", "Valor inválido (deve ser 1..valor original).")
                                    } else {
                                        localError = null
                                        val reason = vals.getOrElse(1) { "" }.trim()
                                        repo.proposeChange(
                                            type = "fine.indulto",
                                            payload = jsonObj("fineId" to fine.id, "full" to false, "newAmountCents" to cents, "reason" to reason),
                                            title = t(lang, "Indulto parcial de «${fine.title}»", "Indulto parcial de «${fine.title}»"),
                                            impacts = listOf(
                                                t(lang, "Monto de la multa: ${fmtMoney(fine.amountCents, st.currency)} → ${fmtMoney(cents, st.currency)}.", "Valor da multa: ${fmtMoney(fine.amountCents, st.currency)} → ${fmtMoney(cents, st.currency)}."),
                                                t(lang, "Se ajusta la deuda pendiente al nuevo monto según lo ya pagado; si no queda deuda, la multa se cierra.", "A dívida pendente é ajustada ao novo valor conforme o já pago; se não restar dívida, a multa é fechada."),
                                                t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                            ),
                                            confirmLabel = t(lang, "Aplicar indulto parcial", "Aplicar indulto parcial")
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
    prompt?.let { spec -> InputDialog(spec = spec, lang = lang, onDismiss = { prompt = null }) }
    if (showGuide) {
        GuideDialog(
            title = t(lang, "Guía de multas", "Guia de multas"),
            lines = finesGuide(lang),
            lang = lang,
            onDismiss = { showGuide = false }
        )
    }
}
