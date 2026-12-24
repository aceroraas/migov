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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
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

private fun transferTone(status: String): Tone = when (status) {
    "DONE" -> Tone.SUCCESS
    "REQUESTED" -> Tone.PRIMARY
    "REJECTED" -> Tone.DANGER
    else -> Tone.NEUTRAL
}

@Composable
fun TransfersScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId }
    val role = me?.role ?: Roles.OBSERVER
    val recipients = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled && it.deviceId != myId }
    val memberOf = { id: String -> st.members.firstOrNull { it.deviceId == id } }
    val myAcc = st.accounts[myId] ?: Account(myId)
    val blocking = Reducer.hasBlockingFine(st, myId)

    var showForm by remember { mutableStateOf(false) }
    var toId by remember { mutableStateOf<String?>(null) }
    var amountText by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }

    val subtitle = when (role) {
        Roles.MINOR -> t(lang, "Envía saldo a otro menor; Banco lo ejecuta.", "Envie saldo para outro menor; Banco executa.")
        Roles.BANK -> t(lang, "Ejecuta o rechaza transferencias solicitadas.", "Execute ou recuse transferências solicitadas.")
        else -> t(lang, "Transferencias entre menores y su estado.", "Transferências entre menores e seu estado.")
    }

    val ordered = st.transfers.sortedWith(
        compareBy(
            { tr -> if (role == Roles.BANK && tr.status == "REQUESTED") 0 else 1 },
            { -it.createdAt }
        )
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(Icons.Default.SwapHoriz, t(lang, "Transferir", "Transferir"), subtitle)
        }
        if (localError != null) {
            item { ErrorLine(localError) }
        }

        if (role == Roles.MINOR && me?.settled != true) {
            item {
                BalanceHero(
                    label = t(lang, "Saldo libre", "Saldo livre"),
                    value = fmtMoney(myAcc.freeCents, st.currency),
                    emphasize = true
                )
            }
            if (blocking) {
                item {
                    NoticeTip(t(lang, "Tienes una multa pendiente o en apelación: las transferencias están bloqueadas.", "Você tem uma multa pendente ou em recurso: as transferências estão bloqueadas."))
                }
            } else if (recipients.isEmpty()) {
                item {
                    NoticeTip(t(lang, "No hay otros menores activos para transferir.", "Não há outros menores ativos para transferir."))
                }
            } else {
                item {
                    if (!showForm) {
                        PrimaryButton(
                            text = t(lang, "Nueva transferencia", "Nova transferência"),
                            onClick = { showForm = true; localError = null }
                        )
                    } else {
                        SectionCard(title = t(lang, "Transferir a otro menor", "Transferir para outro menor")) {
                            Text(t(lang, "Destinatario", "Destinatário"), style = MaterialTheme.typography.labelMedium)
                            ChipPicker(recipients.map { it.deviceId to it.name }, toId, { toId = it; localError = null })
                            Spacer(Modifier.height(4.dp))
                            Field(t(lang, "Monto (${st.currency})", "Valor (${st.currency})"), amountText, { amountText = it; localError = null }, numeric = true)
                            Spacer(Modifier.height(6.dp))
                            PrimaryButton(
                                text = t(lang, "Solicitar transferencia", "Solicitar transferência"),
                                onClick = {
                                    localError = null
                                    val cents = parseAmountCents(amountText)
                                    when {
                                        toId == null -> localError = t(lang, "Elige destinatario.", "Escolha o destinatário.")
                                        cents == null || cents <= 0 -> localError = t(lang, "Monto inválido.", "Valor inválido.")
                                        else -> {
                                            repo.sendEvent(
                                                "transfer.request",
                                                jsonObj("id" to newEventId(), "toId" to toId, "amountCents" to cents)
                                            )
                                            amountText = ""
                                            toId = null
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
                    NoticeTip(t(lang, "Banco ejecuta la transferencia. Si el destinatario debe multas, se descuenta hasta 80% de lo recibido.", "Banco executa a transferência. Se o destinatário deve multas, desconta até 80% do recebido."))
                }
            }
        }

        if (st.transfers.isEmpty()) {
            item {
                EmptyState(
                    lang,
                    if (role == Roles.MINOR) "Todavía no hiciste transferencias." else "No hay transferencias.",
                    if (role == Roles.MINOR) "Você ainda não fez transferências." else "Não há transferências."
                )
            }
        }

        items(ordered, key = { it.id }) { tr ->
            val from = memberOf(tr.fromId)
            val to = memberOf(tr.toId)
            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(from?.name ?: "?", from?.avatar.orEmpty(), size = 36.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(
                            "${from?.name ?: shortId(tr.fromId)} → ${to?.name ?: shortId(tr.toId)}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(fmtTime(tr.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusPill(statusName(lang, tr.status), transferTone(tr.status))
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    fmtMoney(tr.amountCents, st.currency),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                if (tr.executedAt > 0) InfoRow(t(lang, "Ejecutada", "Executada"), fmtTime(tr.executedAt))
                if (tr.reason.isNotBlank()) InfoRow(t(lang, "Motivo", "Motivo"), tr.reason)
                if (role == Roles.BANK && tr.status == "REQUESTED") {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Ejecutar transferencia", "Executar transferência"),
                        onClick = { repo.sendEvent("transfer.execute", jsonObj("id" to tr.id)) }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Rechazar", "Recusar"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Rechazar transferencia", "Recusar transferência"),
                                fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                confirmLabel = t(lang, "Rechazar", "Recusar")
                            ) { vals ->
                                prompt = null
                                repo.sendEvent("transfer.reject", jsonObj("id" to tr.id, "reason" to vals.getOrElse(0) { "" }.trim()))
                            }
                        }
                    )
                }
            }
        }
    }
    prompt?.let { spec -> InputDialog(spec = spec, lang = lang, onDismiss = { prompt = null }) }
}
