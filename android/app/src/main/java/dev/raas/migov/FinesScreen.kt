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
    val me = st.members.firstOrNull { it.deviceId == myId }
    val role = me?.role ?: Roles.OBSERVER
    val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }

    var showCreate by remember { mutableStateOf(false) }
    var createMinor by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }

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
            ModuleHeader(Icons.Default.Warning, t(lang, "Multas", "Multas"), subtitle)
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
                                        repo.sendEvent(
                                            "fine.create",
                                            jsonObj(
                                                "id" to newEventId(),
                                                "minorId" to createMinor,
                                                "title" to title.trim(),
                                                "reason" to reason.trim(),
                                                "amountCents" to amount
                                            )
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
                        onClick = { repo.sendEvent("fine.accept", jsonObj("fineId" to fine.id)) }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Apelar", "Recorrer"),
                        onClick = { repo.sendEvent("fine.appeal", jsonObj("fineId" to fine.id)) }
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
                                    repo.sendEvent("fine.pay", jsonObj("fineId" to fine.id, "amountCents" to cents))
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
                                repo.sendEvent(
                                    "fine.appeal.resolve",
                                    jsonObj("fineId" to fine.id, "outcome" to "ACCEPT", "extraBps" to 0L, "reason" to vals.getOrElse(0) { "" }.trim())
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
                                    repo.sendEvent(
                                        "fine.appeal.resolve",
                                        jsonObj("fineId" to fine.id, "outcome" to "REDUCE", "extraBps" to bps, "reason" to vals.getOrElse(1) { "" }.trim())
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
                                repo.sendEvent(
                                    "fine.appeal.resolve",
                                    jsonObj("fineId" to fine.id, "outcome" to "DENY", "extraBps" to 9000L, "reason" to vals.getOrElse(0) { "" }.trim())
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
                                repo.sendEvent("fine.indulto", jsonObj("fineId" to fine.id, "full" to true, "reason" to vals.getOrElse(0) { "" }.trim()))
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
                                        repo.sendEvent(
                                            "fine.indulto",
                                            jsonObj("fineId" to fine.id, "full" to false, "newAmountCents" to cents, "reason" to vals.getOrElse(1) { "" }.trim())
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
}
