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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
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
import java.util.Locale

@Composable
fun BankScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val currentMonth = Reducer.monthKey(now, st.timezone)
    val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
    val effectiveRate = Reducer.effectiveRatePpm(st, now)
    val coverage = Reducer.coveragePercent(st, effectiveRate)?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—"

    var rateText by remember { mutableStateOf(fmtPpm(effectiveRate)) }
    var rateReason by remember { mutableStateOf("") }
    var showRateForm by remember { mutableStateOf(false) }
    var cashDir by remember { mutableStateOf("IN") }
    var cashAmount by remember { mutableStateOf("") }
    var cashReason by remember { mutableStateOf("") }
    var showCashForm by remember { mutableStateOf(false) }
    var closeMonthText by remember { mutableStateOf(Reducer.previousMonth(currentMonth)) }
    var showCloseForm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var settleTarget by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(
                Icons.Default.AccountBalance,
                t(lang, "Banco", "Banco"),
                t(lang, "Tasa, caja, cierre mensual y mayoría de edad.", "Taxa, caixa, fechamento mensal e maioridade.")
            )
        }
        if (localError != null) {
            item { ErrorLine(localError) }
        }
        item {
            BalanceHero(
                label = t(lang, "Tasa vigente", "Taxa vigente"),
                value = "${fmtPpm(effectiveRate)} ${st.currency} / 1 real",
                note = t(lang, "Tasa base: ", "Taxa base: ") + "${fmtPpm(st.ratePpm)} ${st.currency} / 1 real",
                emphasize = true
            )
        }

        item {
            SectionCard(title = t(lang, "Tasa de cambio", "Taxa de câmbio")) {
                st.pendingRate?.let { pr ->
                    InfoRow(
                        t(lang, "Tasa anunciada", "Taxa anunciada"),
                        "${fmtPpm(pr.ratePpm)} · " + t(lang, "vigente desde ", "válida desde ") + fmtTime(pr.effectiveAt) +
                            if (pr.reason.isNotBlank()) " · ${pr.reason}" else ""
                    )
                }
                Text(
                    t(lang, "Moneda local por 1 unidad de moneda real. Un cambio rige 24 h después del anuncio.", "Moeda local por 1 unidade de moeda real. Uma mudança vale 24 h após o anúncio."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!showRateForm) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Anunciar nueva tasa", "Anunciar nova taxa"),
                        onClick = { showRateForm = true; localError = null }
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    Field(t(lang, "Nueva tasa (${st.currency} por 1 real)", "Nova taxa (${st.currency} por 1 real)"), rateText, { rateText = it; localError = null }, numeric = true)
                    Field(t(lang, "Motivo", "Motivo"), rateReason, { rateReason = it; localError = null })
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Anunciar tasa (vigente en 24 h)", "Anunciar taxa (válida em 24 h)"),
                        onClick = {
                            localError = null
                            val ppm = parseRatePpm(rateText)
                            when {
                                ppm == null -> localError = t(lang, "Tasa inválida.", "Taxa inválida.")
                                rateReason.isBlank() -> localError = t(lang, "Falta el motivo.", "Falta o motivo.")
                                else -> {
                                    repo.sendEvent("rate.set", jsonObj("ratePpm" to ppm, "reason" to rateReason.trim()))
                                    rateReason = ""
                                    showRateForm = false
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar", "Cancelar"),
                        onClick = { showRateForm = false; localError = null }
                    )
                }
            }
        }

        item {
            SectionCard(title = t(lang, "Caja real", "Caixa real")) {
                InfoRow(t(lang, "Caja real", "Caixa real"), fmtMoney(st.cajaCents, st.currency), emphasize = true)
                InfoRow(t(lang, "Obligaciones totales", "Obrigações totais"), fmtMoney(Reducer.obligationsCents(st), st.currency))
                InfoRow(t(lang, "Cobertura", "Cobertura"), coverage)
                InfoRow(t(lang, "Presupuesto disponible", "Orçamento disponível"), fmtMoney(st.budgetAvailableCents, st.currency))
                Text(
                    t(lang, "La caja real debe cubrir el 100% de las obligaciones.", "O caixa real deve cobrir 100% das obrigações."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!showCashForm) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Registrar movimiento de caja", "Registrar movimento de caixa"),
                        onClick = { showCashForm = true; localError = null }
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    SegmentedToggle(
                        options = listOf("IN" to t(lang, "Ingreso", "Entrada"), "OUT" to t(lang, "Retiro", "Retirada")),
                        selected = cashDir,
                        onSelect = { cashDir = it; localError = null }
                    )
                    Spacer(Modifier.height(4.dp))
                    Field(t(lang, "Monto real (${st.currency})", "Valor real (${st.currency})"), cashAmount, { cashAmount = it; localError = null }, numeric = true)
                    Field(t(lang, "Motivo", "Motivo"), cashReason, { cashReason = it; localError = null })
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Guardar movimiento", "Salvar movimento"),
                        onClick = {
                            localError = null
                            val cents = parseAmountCents(cashAmount)
                            when {
                                cents == null || cents <= 0 -> localError = t(lang, "Monto inválido.", "Valor inválido.")
                                cashReason.isBlank() -> localError = t(lang, "Falta el motivo.", "Falta o motivo.")
                                else -> {
                                    repo.sendEvent("cash.move", jsonObj("direction" to cashDir, "amountCents" to cents, "reason" to cashReason.trim()))
                                    cashAmount = ""; cashReason = ""; showCashForm = false
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar", "Cancelar"),
                        onClick = { showCashForm = false; localError = null }
                    )
                }
            }
        }

        item {
            SectionCard(title = t(lang, "Cierre mensual", "Fechamento mensal")) {
                InfoRow(t(lang, "Mes actual", "Mês atual"), currentMonth)
                InfoRow(t(lang, "Último mes cerrado", "Último mês fechado"), st.lastClosedMonth.ifBlank { t(lang, "ninguno", "nenhum") })
                InfoRow(
                    t(lang, "Retribución buen ciudadano", "Retribuição bom cidadão"),
                    if (st.goodCitizenEnabled) t(lang, "Activada", "Ativada") else t(lang, "Desactivada", "Desativada")
                )
                Text(
                    t(lang, "Cerrar un mes calcula los resúmenes y, si está activada, paga hasta 10% del impuesto a menores sin multas ni deuda.", "Fechar um mês calcula os resumos e, se ativada, paga até 10% do imposto a menores sem multas nem dívida."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!showCloseForm) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Cerrar un mes", "Fechar um mês"),
                        onClick = { showCloseForm = true; localError = null }
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    Field(t(lang, "Mes a cerrar (AAAA-MM)", "Mês a fechar (AAAA-MM)"), closeMonthText, { closeMonthText = it; localError = null })
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Cerrar mes", "Fechar mês"),
                        onClick = {
                            localError = null
                            val m = closeMonthText.trim()
                            if (!Regex("\\d{4}-\\d{2}").matches(m)) localError = errorText(lang, "invalid_month")
                            else {
                                repo.sendEvent("month.close", jsonObj("month" to m))
                                showCloseForm = false
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar", "Cancelar"),
                        onClick = { showCloseForm = false; localError = null }
                    )
                }
            }
        }

        item {
            SectionCard(title = t(lang, "Mayoría de edad", "Maioridade")) {
                NoticeTip(t(lang, "Liquidar una cuenta de menor es definitivo: cobra deudas con su saldo, perdona el resto y paga lo que sobra en moneda real.", "Liquidar uma conta de menor é definitivo: cobra dívidas com o saldo, perdoa o resto e paga o que sobra em moeda real."))
                Spacer(Modifier.height(8.dp))
                if (minors.isEmpty()) {
                    Text(t(lang, "No hay menores activos.", "Não há menores ativos."), style = MaterialTheme.typography.bodySmall)
                }
                minors.forEach { m ->
                    val acc = st.accounts[m.deviceId] ?: Account(m.deviceId)
                    val debt = Reducer.totalDebtCents(st, m.deviceId)
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(m.name, m.avatar, size = 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                t(lang, "Libre ", "Livre ") + fmtMoney(acc.freeCents, st.currency) +
                                    " · " + t(lang, "reservado ", "reservado ") + fmtMoney(acc.reservedCents, st.currency) +
                                    " · " + t(lang, "deuda ", "dívida ") + fmtMoney(debt, st.currency),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    SecondaryButton(
                        text = t(lang, "Liquidar a ${m.name}", "Liquidar ${m.name}"),
                        onClick = { settleTarget = m.deviceId }
                    )
                }
            }
        }

        item {
            NoticeTip(
                t(
                    lang,
                    "Nómina: paga trabajos confirmados en la pestaña Trabajos. Pagos: valida y paga en Pagos. Transferencias: ejecuta en Transferir.",
                    "Folha: pague trabalhos confirmados na aba Trabalhos. Pagamentos: valide e pague em Pagamentos. Transferências: execute em Transferir."
                )
            )
        }
    }

    settleTarget?.let { target ->
        val m = st.members.firstOrNull { it.deviceId == target }
        ConfirmDialog(
            title = t(lang, "¿Liquidar cuenta de ${m?.name ?: shortId(target)}?", "Liquidar conta de ${m?.name ?: shortId(target)}?"),
            message = t(lang, "Esta acción es definitiva: cobra deudas, perdona el resto y paga el saldo en moneda real.", "Esta ação é definitiva: cobra dívidas, perdoa o resto e paga o saldo em moeda real."),
            lang = lang,
            onDismiss = { settleTarget = null },
            onConfirm = { repo.sendEvent("minor.settle", jsonObj("minorId" to target)) }
        )
    }
}
