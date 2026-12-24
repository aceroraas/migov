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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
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

@Composable
fun GovernmentScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val currentMonth = Reducer.monthKey(now, st.timezone)
    val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }

    var taxText by remember { mutableStateOf(bpsInput(st.taxBps)) }
    var maintText by remember { mutableStateOf(bpsInput(st.maintenanceBps)) }
    var showRulesForm by remember { mutableStateOf(false) }
    var adjustMinor by remember { mutableStateOf<String?>(null) }
    var extraText by remember { mutableStateOf("0") }
    var adjustReason by remember { mutableStateOf("") }
    var showAdjustForm by remember { mutableStateOf(false) }
    var inflText by remember { mutableStateOf(bpsInput(st.inflationBps)) }
    var inflReason by remember { mutableStateOf("") }
    var reviewDays by remember { mutableStateOf("7") }
    var showInflationForm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val budgetApproved = st.approvedMonth == currentMonth

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(
                Icons.Default.AccountBalanceWallet,
                t(lang, "Gobierno", "Governo"),
                t(lang, "Presupuesto, reglas e inflación del país.", "Orçamento, regras e inflação do país.")
            )
        }
        if (localError != null) {
            item { ErrorLine(localError) }
        }

        item {
            SectionCard(title = t(lang, "Presupuesto de $currentMonth", "Orçamento de $currentMonth")) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (budgetApproved) t(lang, "Aprobado", "Aprovado") else t(lang, "Sin aprobar", "Não aprovado"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(
                        if (budgetApproved) t(lang, "Listo", "Pronto") else t(lang, "Pendiente", "Pendente"),
                        if (budgetApproved) Tone.SUCCESS else Tone.WARNING
                    )
                }
                Spacer(Modifier.height(6.dp))
                InfoRow(t(lang, "Disponible", "Disponível"), fmtMoney(st.budgetAvailableCents, st.currency), emphasize = true)
                InfoRow(t(lang, "Comprometido", "Comprometido"), fmtMoney(st.budgetCommittedCents, st.currency))
                InfoRow(t(lang, "Último mes aprobado", "Último mês aprovado"), st.approvedMonth.ifBlank { t(lang, "ninguno", "nenhum") })
                if (!budgetApproved) {
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        text = t(lang, "Aprobar presupuesto de $currentMonth", "Aprovar orçamento de $currentMonth"),
                        onClick = { repo.sendEvent("budget.approve", jsonObj("month" to currentMonth)) }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    t(lang, "Aprobar no mueve dinero: habilita publicar trabajos este mes.", "Aprovar não move dinheiro: habilita publicar trabalhos neste mês."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                InfoRow(
                    t(lang, "Retribución buen ciudadano", "Retribuição bom cidadão"),
                    if (st.goodCitizenEnabled) t(lang, "Activada", "Ativada") else t(lang, "Desactivada", "Desativada")
                )
                Spacer(Modifier.height(4.dp))
                SecondaryButton(
                    text = if (st.goodCitizenEnabled) {
                        t(lang, "Desactivar retribución", "Desativar retribuição")
                    } else {
                        t(lang, "Activar retribución (hasta 10%)", "Ativar retribuição (até 10%)")
                    },
                    onClick = { repo.sendEvent("retribution.set", jsonObj("enabled" to !st.goodCitizenEnabled)) }
                )
            }
        }

        item {
            SectionCard(title = t(lang, "Impuesto y manutención", "Imposto e manutenção")) {
                InfoRow(t(lang, "Impuesto", "Imposto"), fmtPctBps(st.taxBps), emphasize = true)
                InfoRow(t(lang, "Manutención base", "Manutenção base"), fmtPctBps(st.maintenanceBps), emphasize = true)
                Text(
                    t(lang, "Se descuentan de cada pago. La suma no puede pasar 100%.", "São descontados de cada pagamento. A soma não pode passar 100%."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!showRulesForm) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Editar impuesto y manutención", "Editar imposto e manutenção"),
                        onClick = {
                            taxText = bpsInput(st.taxBps)
                            maintText = bpsInput(st.maintenanceBps)
                            showRulesForm = true
                            localError = null
                        }
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    Field(t(lang, "Impuesto (%)", "Imposto (%)"), taxText, { taxText = it; localError = null }, numeric = true)
                    Field(t(lang, "Manutención base (%)", "Manutenção base (%)"), maintText, { maintText = it; localError = null }, numeric = true)
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Guardar reglas", "Salvar regras"),
                        onClick = {
                            localError = null
                            val tax = parsePercentBps(taxText)
                            val maint = parsePercentBps(maintText)
                            when {
                                tax == null || maint == null -> localError = t(lang, "Porcentajes inválidos.", "Percentuais inválidos.")
                                tax > 10000 || maint > 10000 || tax + maint > 10000 -> localError = t(lang, "Impuesto + manutención no puede pasar 100%.", "Imposto + manutenção não pode passar 100%.")
                                else -> {
                                    repo.sendEvent("rules.set", jsonObj("taxBps" to tax, "maintenanceBps" to maint))
                                    showRulesForm = false
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar", "Cancelar"),
                        onClick = { showRulesForm = false; localError = null }
                    )
                }
            }
        }

        item {
            SectionCard(title = t(lang, "Ajustes de manutención", "Ajustes de manutenção")) {
                if (st.maintenanceAdjustments.isNotEmpty()) {
                    st.maintenanceAdjustments.forEach { (id, bps) ->
                        InfoRow(nameOf(id), fmtPctBps(bps))
                    }
                } else {
                    Text(
                        t(lang, "Sin ajustes individuales.", "Sem ajustes individuais."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    t(lang, "Se suma o resta a la manutención base de un menor al confirmar su trabajo.", "Soma ou subtrai da manutenção base de um menor ao confirmar o trabalho."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!showAdjustForm) {
                    if (minors.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(
                            text = t(lang, "Ajustar a un menor", "Ajustar um menor"),
                            onClick = { showAdjustForm = true; localError = null }
                        )
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Text(t(lang, "Menor", "Menor"), style = MaterialTheme.typography.labelMedium)
                    ChipPicker(minors.map { it.deviceId to it.name }, adjustMinor, { adjustMinor = it; localError = null })
                    Spacer(Modifier.height(4.dp))
                    Field(t(lang, "Ajuste extra (%) · 0 lo elimina", "Ajuste extra (%) · 0 remove"), extraText, { extraText = it; localError = null }, numeric = true)
                    Field(t(lang, "Motivo", "Motivo"), adjustReason, { adjustReason = it; localError = null })
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Aplicar ajuste", "Aplicar ajuste"),
                        onClick = {
                            localError = null
                            val extra = parsePercentBps(extraText)
                            when {
                                adjustMinor == null -> localError = t(lang, "Elige un menor.", "Escolha um menor.")
                                extra == null -> localError = t(lang, "Porcentaje inválido.", "Percentual inválido.")
                                st.taxBps + st.maintenanceBps + extra > 10000 -> localError = errorText(lang, "adjustment_exceeds_limit")
                                adjustReason.isBlank() -> localError = t(lang, "Falta el motivo.", "Falta o motivo.")
                                else -> {
                                    repo.sendEvent(
                                        "maintenance.adjust",
                                        jsonObj("minorId" to adjustMinor, "extraBps" to extra, "reason" to adjustReason.trim())
                                    )
                                    adjustReason = ""
                                    showAdjustForm = false
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar", "Cancelar"),
                        onClick = { showAdjustForm = false; localError = null }
                    )
                }
            }
        }

        item {
            SectionCard(title = t(lang, "Inflación", "Inflação")) {
                InfoRow(t(lang, "Vigente", "Vigente"), fmtPctBps(st.inflationBps), emphasize = st.inflationBps > 0)
                if (st.inflationReason.isNotBlank()) InfoRow(t(lang, "Motivo", "Motivo"), st.inflationReason)
                if (st.inflationReviewAt > 0) InfoRow(t(lang, "Revisión", "Revisão"), fmtTime(st.inflationReviewAt))
                Text(
                    t(lang, "Ajusta el valor de los pagos nuevos mientras esté vigente.", "Ajusta o valor dos pagamentos novos enquanto estiver vigente."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!showInflationForm) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Fijar inflación", "Fixar inflação"),
                        onClick = { showInflationForm = true; localError = null }
                    )
                    if (st.inflationBps > 0) {
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Quitar inflación (0%)", "Remover inflação (0%)"),
                            onClick = { repo.sendEvent("inflation.clear", jsonObj()) }
                        )
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Field(t(lang, "Inflación (%)", "Inflação (%)"), inflText, { inflText = it; localError = null }, numeric = true)
                    Field(t(lang, "Motivo", "Motivo"), inflReason, { inflReason = it; localError = null })
                    Field(t(lang, "Revisar en (días)", "Revisar em (dias)"), reviewDays, { reviewDays = it; localError = null }, numeric = true)
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Fijar inflación", "Fixar inflação"),
                        onClick = {
                            localError = null
                            val bps = parsePercentBps(inflText)
                            val days = reviewDays.trim().toLongOrNull() ?: 0L
                            when {
                                bps == null || bps > 10000 -> localError = t(lang, "Porcentaje inválido.", "Percentual inválido.")
                                inflReason.isBlank() -> localError = t(lang, "Falta el motivo.", "Falta o motivo.")
                                else -> {
                                    repo.sendEvent(
                                        "inflation.set",
                                        jsonObj("bps" to bps, "reason" to inflReason.trim(), "reviewAt" to (System.currentTimeMillis() + days.coerceAtLeast(0) * 86_400_000L))
                                    )
                                    inflReason = ""
                                    showInflationForm = false
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar", "Cancelar"),
                        onClick = { showInflationForm = false; localError = null }
                    )
                }
            }
        }
    }
}
