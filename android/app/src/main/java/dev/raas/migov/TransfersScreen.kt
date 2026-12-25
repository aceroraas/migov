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

private fun transfersGuide(lang: String): List<String> = listOf(
    t(
        lang,
        "Un menor pide transferir saldo a otro menor activo. Al pedirlo, el monto queda reservado y sale de su saldo libre; si se rechaza, vuelve.",
        "Um menor pede para transferir saldo a outro menor ativo. Ao pedir, o valor fica reservado e sai do saldo livre; se for recusado, volta."
    ),
    t(
        lang,
        "Banco ejecuta o rechaza. Al ejecutar, el monto pasa al destinatario; si el destinatario debe multas, hasta 80% de lo recibido se descuenta para pagar esa deuda.",
        "Banco executa ou recusa. Ao executar, o valor passa ao destinatário; se o destinatário deve multas, até 80% do recebido é descontado para pagar essa dívida."
    ),
    t(
        lang,
        "Las transferencias internas no cambian la caja real ni el presupuesto: solo mueven saldo entre menores. Exigen que el remitente no tenga multas bloqueantes.",
        "As transferências internas não mudam o caixa real nem o orçamento: só movem saldo entre menores. Exigem que o remetente não tenha multas bloqueantes."
    )
)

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
    val me = st.members.firstOrNull { it.deviceId == myId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    val isBank = me?.hasRole(Roles.BANK) == true
    val isMinor = me?.hasRole(Roles.MINOR) == true
    if (!Roles.canSeeModule(role, "transfers")) return
    val recipients = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled && it.deviceId != myId }
    val memberOf = { id: String -> st.members.firstOrNull { it.deviceId == id } }
    val myAcc = st.accounts[myId] ?: Account(myId)
    val blocking = Reducer.hasBlockingFine(st, myId)

    var showForm by remember { mutableStateOf(false) }
    var toId by remember { mutableStateOf<String?>(null) }
    var amountText by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }
    var showGuide by remember { mutableStateOf(false) }

    val subtitle = when (role) {
        Roles.MINOR -> t(lang, "Envía saldo a otro menor; Banco lo ejecuta.", "Envie saldo para outro menor; Banco executa.")
        Roles.BANK -> t(lang, "Ejecuta o rechaza transferencias solicitadas.", "Execute ou recuse transferências solicitadas.")
        else -> t(lang, "Transferencias entre menores y su estado.", "Transferências entre menores e seu estado.")
    }

    val ordered = st.transfers.sortedWith(
        compareBy(
            { tr -> if (isBank && tr.status == "REQUESTED") 0 else 1 },
            { -it.createdAt }
        )
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(Icons.Default.SwapHoriz, t(lang, "Transferir", "Transferir"), subtitle, onHelp = { showGuide = true })
        }
        item {
            FirstTimeGuide(
                title = t(lang, "Cómo funcionan las transferencias", "Como funcionam as transferências"),
                lines = transfersGuide(lang).take(3),
                lang = lang,
                seen = "transfers" in ui.data.seenGuides,
                onSeen = { repo.markGuideSeen("transfers") }
            )
        }
        if (localError != null) {
            item { ErrorLine(localError) }
        }

        if (isMinor && me?.settled != true) {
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
                                            val toName = memberOf(toId ?: "")?.name ?: shortId(toId ?: "")
                                            repo.proposeChange(
                                                type = "transfer.request",
                                                payload = jsonObj("id" to newEventId(), "toId" to toId, "amountCents" to cents),
                                                title = t(lang, "Transferir a $toName", "Transferir para $toName"),
                                                impacts = listOf(
                                                    t(
                                                        lang,
                                                        "Envías ${fmtMoney(cents, st.currency)} a $toName y se reservan de tu saldo libre (${fmtMoney(myAcc.freeCents, st.currency)} → ${fmtMoney((myAcc.freeCents - cents).coerceAtLeast(0L), st.currency)}).",
                                                        "Você envia ${fmtMoney(cents, st.currency)} para $toName e eles ficam reservados do seu saldo livre (${fmtMoney(myAcc.freeCents, st.currency)} → ${fmtMoney((myAcc.freeCents - cents).coerceAtLeast(0L), st.currency)})."
                                                    ),
                                                    t(lang, "Banco debe ejecutarla; si la rechaza, el monto vuelve a tu saldo libre.", "Banco precisa executá-la; se recusar, o valor volta ao seu saldo livre."),
                                                    t(lang, "No mueve dinero todavía. Si $toName debe multas, al ejecutarse se descuenta hasta 80% de lo recibido para esa deuda.", "Não move dinheiro ainda. Se $toName deve multas, ao executar desconta-se até 80% do recebido para essa dívida."),
                                                    t(lang, "Queda firmada en el Historial.", "Fica assinada no Histórico.")
                                                ),
                                                confirmLabel = t(lang, "Solicitar transferencia", "Solicitar transferência")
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
                    if (isMinor) "Todavía no hiciste transferencias." else "No hay transferencias.",
                    if (isMinor) "Você ainda não fez transferências." else "Não há transferências."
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
                if (isBank && tr.status == "REQUESTED") {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Ejecutar transferencia", "Executar transferência"),
                        onClick = {
                            val toName = to?.name ?: shortId(tr.toId)
                            val toDebt = Reducer.totalDebtCents(st, tr.toId)
                            repo.proposeChange(
                                type = "transfer.execute",
                                payload = jsonObj("id" to tr.id),
                                title = t(lang, "Ejecutar transferencia a $toName", "Executar transferência para $toName"),
                                impacts = listOf(
                                    t(lang, "Se transfieren ${fmtMoney(tr.amountCents, st.currency)} de ${from?.name ?: shortId(tr.fromId)} a $toName; se consume la reserva del remitente.", "Transferem-se ${fmtMoney(tr.amountCents, st.currency)} de ${from?.name ?: shortId(tr.fromId)} para $toName; consome-se a reserva do remetente."),
                                    if (toDebt > 0) {
                                        t(lang, "$toName debe ${fmtMoney(toDebt, st.currency)} en multas: se descontará hasta 80% de lo recibido (${fmtMoney(minOf(tr.amountCents * 80 / 100, toDebt), st.currency)}) para pagar esa deuda.", "$toName deve ${fmtMoney(toDebt, st.currency)} em multas: será descontado até 80% do recebido (${fmtMoney(minOf(tr.amountCents * 80 / 100, toDebt), st.currency)}) para pagar essa dívida.")
                                    } else {
                                        t(lang, "$toName no tiene deuda de multas: recibe el monto completo en su saldo libre.", "$toName não tem dívida de multas: recebe o valor completo no saldo livre.")
                                    },
                                    t(lang, "No cambia la caja real ni el presupuesto. Si el remitente tiene multa bloqueante, se rechaza y la reserva vuelve a él.", "Não muda o caixa real nem o orçamento. Se o remetente tiver multa bloqueante, é recusada e a reserva volta a ele."),
                                    t(lang, "Queda firmada en el Historial.", "Fica assinada no Histórico.")
                                ),
                                confirmLabel = t(lang, "Ejecutar transferencia", "Executar transferência")
                            )
                        }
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
                                val reason = vals.getOrElse(0) { "" }.trim()
                                repo.proposeChange(
                                    type = "transfer.reject",
                                    payload = jsonObj("id" to tr.id, "reason" to reason),
                                    title = t(lang, "Rechazar transferencia", "Recusar transferência"),
                                    impacts = listOf(
                                        t(lang, "Rechazas la transferencia de ${fmtMoney(tr.amountCents, st.currency)} de ${from?.name ?: shortId(tr.fromId)} a ${to?.name ?: shortId(tr.toId)}.", "Você recusa a transferência de ${fmtMoney(tr.amountCents, st.currency)} de ${from?.name ?: shortId(tr.fromId)} para ${to?.name ?: shortId(tr.toId)}."),
                                        t(lang, "La reserva de ${fmtMoney(tr.amountCents, st.currency)} vuelve al saldo libre del remitente.", "A reserva de ${fmtMoney(tr.amountCents, st.currency)} volta ao saldo livre do remetente."),
                                        t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Rechazar transferencia", "Recusar transferência")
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
            title = t(lang, "Guía de transferencias", "Guia de transferências"),
            lines = transfersGuide(lang),
            lang = lang,
            onDismiss = { showGuide = false }
        )
    }
}
