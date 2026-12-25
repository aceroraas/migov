package dev.raas.migov

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun govGuide(lang: String): List<String> = listOf(
    t(
        lang,
        "Presupuesto: el Banco registra primero el dinero real (caja). Cada ingreso real se convierte y se suma al presupuesto disponible del mes en curso; no hay una bolsa de 'próximo mes'. Lo no gastado queda disponible y arrastra al mes siguiente.",
        "Orçamento: o Banco registra primeiro o dinheiro real (caixa). Cada entrada real é convertida e somada ao orçamento disponível do mês atual; não há uma bolsa de 'próximo mês'. O que não for gasto fica disponível e passa para o mês seguinte."
    ),
    t(
        lang,
        "Gobierno aprueba el plan del mes (ingresos previstos + nota). Aprobar no mueve dinero ni crea saldo: solo habilita publicar trabajos y asumir compromisos nuevos durante ese mes.",
        "Governo aprova o plano do mês (entradas previstas + nota). Aprovar não move dinheiro nem cria saldo: só habilita publicar trabalhos e assumir compromissos novos durante esse mês."
    ),
    t(
        lang,
        "Cierre mensual: al empezar el día 1 (hora del país), el mes anterior queda terminado. El Banco lo cierra automáticamente al conectarse, sin voto extra; también puede hacerlo a mano. Cerrar calcula resúmenes, paga la retribución si está activa y guarda una foto de caja y presupuesto.",
        "Fechamento mensal: ao começar o dia 1 (hora do país), o mês anterior fica terminado. O Banco fecha automaticamente ao conectar, sem voto extra; também pode fazer manualmente. Fechar calcula resumos, paga a retribuição se ativa e guarda uma foto de caixa e orçamento."
    ),
    t(
        lang,
        "Reglas: impuesto y manutención se descuentan de cada pago; su suma con ajustes no puede pasar 100%. La inflación ajusta los pagos nuevos mientras esté vigente. Cada cambio pide confirmación con impacto.",
        "Regras: imposto e manutenção são descontados de cada pagamento; a soma com ajustes não pode passar 100%. A inflação ajusta os pagamentos novos enquanto vigente. Cada mudança pede confirmação com impacto."
    )
)

private enum class GovSection(val id: String, val icon: ImageVector) {
    BUDGET("budget", Icons.Default.AccountBalanceWallet),
    RULES("rules", Icons.Default.Percent),
    MAINTENANCE("maintenance", Icons.Default.People),
    INFLATION("inflation", Icons.Default.TrendingUp),
    CLOSE("close", Icons.Default.Event)
}

@Composable
fun GovernmentScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val me = st.members.firstOrNull { it.deviceId == ui.identity?.deviceId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    if (!Roles.canSeeModule(role, "gov")) return

    val now = System.currentTimeMillis()
    val currentMonth = Reducer.monthKey(now, st.timezone)
    val budgetApproved = st.approvedMonth == currentMonth
    val plan = st.budgetPlans[currentMonth]
    var sectionId by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    val section = GovSection.values().firstOrNull { it.id == sectionId }
    BackHandler(enabled = section != null) { sectionId = null }

    if (section == null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                ModuleHeader(
                    Icons.Default.AccountBalanceWallet,
                    t(lang, "Gobierno", "Governo"),
                    t(lang, "Plan del mes, reglas e inflación.", "Plano do mês, regras e inflação."),
                    onHelp = { showGuide = true }
                )
            }
            item {
                FirstTimeGuide(
                    title = t(lang, "Presupuesto y cierre del mes, claro", "Orçamento e fechamento do mês, claro"),
                    lines = govGuide(lang).take(3),
                    lang = lang,
                    seen = "gov" in ui.data.seenGuides,
                    onSeen = { repo.markGuideSeen("gov") }
                )
            }
            item {
                SectionCard(title = t(lang, "Resumen de $currentMonth", "Resumo de $currentMonth")) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            t(lang, "Presupuesto disponible", "Orçamento disponível"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            fmtMoney(st.budgetAvailableCents, st.currency),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    InfoRow(t(lang, "Comprometido", "Comprometido"), fmtMoney(st.budgetCommittedCents, st.currency))
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (budgetApproved) t(lang, "Plan aprobado", "Plano aprovado") else t(lang, "Plan sin aprobar", "Plano não aprovado"),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        StatusPill(
                            if (budgetApproved) t(lang, "Trabajos habilitados", "Trabalhos habilitados") else t(lang, "Pendiente", "Pendente"),
                            if (budgetApproved) Tone.SUCCESS else Tone.WARNING
                        )
                    }
                    if (plan != null && plan.availableAtApprovalCents <= 0L) {
                        Spacer(Modifier.height(6.dp))
                        NoticeTip(t(lang, "Hay un plan antiguo aprobado con valor 0; el Banco debe registrar caja y el plan debe aprobarse de nuevo.", "Há um plano antigo aprovado com valor 0; o Banco deve registrar caixa e o plano deve ser aprovado de novo."))
                    }
                }
            }
            item {
                ActionRow(
                    icon = GovSection.BUDGET.icon,
                    title = t(lang, "Presupuesto del mes", "Orçamento do mês"),
                    subtitle = if (budgetApproved) t(lang, "Plan aprobado · revisar o actualizar", "Plano aprovado · revisar ou atualizar") else t(lang, "Aprobar el plan de $currentMonth", "Aprovar o plano de $currentMonth"),
                    onClick = { sectionId = GovSection.BUDGET.id },
                    tone = if (budgetApproved) Tone.SUCCESS else Tone.WARNING
                )
            }
            item {
                ActionRow(
                    icon = GovSection.RULES.icon,
                    title = t(lang, "Impuesto y manutención", "Imposto e manutenção"),
                    subtitle = t(lang, "Impuesto ${fmtPctBps(st.taxBps)} · manutención base ${fmtPctBps(st.maintenanceBps)}", "Imposto ${fmtPctBps(st.taxBps)} · manutenção base ${fmtPctBps(st.maintenanceBps)}"),
                    onClick = { sectionId = GovSection.RULES.id }
                )
            }
            item {
                ActionRow(
                    icon = GovSection.MAINTENANCE.icon,
                    title = t(lang, "Ajustes de manutención", "Ajustes de manutenção"),
                    subtitle = if (st.maintenanceAdjustments.isEmpty()) t(lang, "Sin ajustes individuales", "Sem ajustes individuais") else t(lang, "${st.maintenanceAdjustments.size} ajuste(s) individual(es)", "${st.maintenanceAdjustments.size} ajuste(s) individual(is)"),
                    onClick = { sectionId = GovSection.MAINTENANCE.id }
                )
            }
            item {
                ActionRow(
                    icon = GovSection.INFLATION.icon,
                    title = t(lang, "Inflación", "Inflação"),
                    subtitle = if (st.inflationBps > 0) t(lang, "Vigente ${fmtPctBps(st.inflationBps)}", "Vigente ${fmtPctBps(st.inflationBps)}") else t(lang, "Sin inflación activa", "Sem inflação ativa"),
                    onClick = { sectionId = GovSection.INFLATION.id }
                )
            }
            item {
                ActionRow(
                    icon = GovSection.CLOSE.icon,
                    title = t(lang, "Cierre y retribución", "Fechamento e retribuição"),
                    subtitle = (if (st.lastClosedMonth.isBlank()) t(lang, "Sin cierres aún", "Sem fechamentos ainda") else t(lang, "Último cierre: ${st.lastClosedMonth}", "Último fechamento: ${st.lastClosedMonth}")) +
                        " · " + (if (st.goodCitizenEnabled) t(lang, "retribución activada", "retribuição ativada") else t(lang, "retribución desactivada", "retribuição desativada")),
                    onClick = { sectionId = GovSection.CLOSE.id }
                )
            }
        }
    } else {
        val onBack = { sectionId = null }
        when (section) {
            GovSection.BUDGET -> GovBudgetScreen(ui, repo, lang, onBack)
            GovSection.RULES -> GovRulesScreen(ui, repo, lang, onBack)
            GovSection.MAINTENANCE -> GovMaintenanceScreen(ui, repo, lang, onBack)
            GovSection.INFLATION -> GovInflationScreen(ui, repo, lang, onBack)
            GovSection.CLOSE -> GovCloseScreen(ui, repo, lang, onBack)
        }
    }

    if (showGuide) {
        GuideDialog(
            title = t(lang, "Guía de Gobierno", "Guia do Governo"),
            lines = govGuide(lang),
            lang = lang,
            onDismiss = { showGuide = false }
        )
    }
}

@Composable
private fun GovBudgetScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val currentMonth = Reducer.monthKey(now, st.timezone)
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    val budgetApproved = st.approvedMonth == currentMonth
    val canApprovePlan = st.cajaCents > 0L && st.budgetAvailableCents > 0L
    val plan = st.budgetPlans[currentMonth]
    val tracker = st.monthTrackers[currentMonth]

    var showPlanForm by remember(currentMonth, budgetApproved) { mutableStateOf(!budgetApproved) }
    var projectedText by remember(currentMonth, plan?.approvedAt, showPlanForm) {
        mutableStateOf(amountInput(plan?.projectedIncomeCents ?: 0L))
    }
    var planNote by remember(currentMonth, plan?.approvedAt, showPlanForm) {
        mutableStateOf(plan?.note ?: "")
    }
    var planError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                GovSection.BUDGET.icon,
                t(lang, "Presupuesto de $currentMonth", "Orçamento de $currentMonth"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Plan del mes; aprobar no mueve dinero.", "Plano do mês; aprovar não move dinheiro.")
            )
        }
        item {
            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (budgetApproved) t(lang, "Plan aprobado", "Plano aprovado") else t(lang, "Plan sin aprobar", "Plano não aprovado"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(
                        if (budgetApproved) t(lang, "Trabajos habilitados", "Trabalhos habilitados") else t(lang, "Pendiente", "Pendente"),
                        if (budgetApproved) Tone.SUCCESS else Tone.WARNING
                    )
                }
                Spacer(Modifier.height(8.dp))
                InfoRow(t(lang, "Disponible (fondo único)", "Disponível (fundo único)"), fmtMoney(st.budgetAvailableCents, st.currency), emphasize = true)
                InfoRow(t(lang, "Comprometido", "Comprometido"), fmtMoney(st.budgetCommittedCents, st.currency))
                InfoRow(
                    t(lang, "Ingresos reales este mes (Banco)", "Entradas reais este mês (Banco)"),
                    fmtMoney(tracker?.cashInCents ?: 0L, t(lang, "real", "real"))
                )
                InfoRow(
                    t(lang, "Retiros reales este mes (Banco)", "Saídas reais este mês (Banco)"),
                    fmtMoney(tracker?.cashOutCents ?: 0L, t(lang, "real", "real"))
                )
                Spacer(Modifier.height(10.dp))
                NoticeTip(
                    t(
                        lang,
                        "Primero el Banco registra el ingreso real (caja IN) y se convierte en presupuesto disponible. Gobierno solo aprueba el plan: no mueve dinero ni crea saldo. Lo no gastado arrastra automáticamente al mes siguiente.",
                        "Primeiro o Banco registra a entrada real (caixa IN) e ela vira orçamento disponível. Governo só aprova o plano: não move dinheiro nem cria saldo. O que não for gasto passa automaticamente para o mês seguinte."
                    )
                )
            }
        }
        item {
            SectionCard(title = t(lang, "Plan del mes", "Plano do mês")) {
                if (plan != null) {
                    InfoRow(t(lang, "Aprobó", "Aprovou"), nameOf(plan.approvedBy) + " · " + fmtTime(plan.approvedAt))
                    InfoRow(t(lang, "Disponible al aprobar", "Disponível ao aprovar"), fmtMoney(plan.availableAtApprovalCents, st.currency))
                    InfoRow(t(lang, "Comprometido al aprobar", "Comprometido ao aprovar"), fmtMoney(plan.committedAtApprovalCents, st.currency))
                    InfoRow(t(lang, "Ingresos previstos", "Entradas previstas"), fmtMoney(plan.projectedIncomeCents, st.currency))
                    if (plan.note.isNotBlank()) InfoRow(t(lang, "Nota", "Nota"), plan.note)
                    Spacer(Modifier.height(6.dp))
                }
                if (!canApprovePlan) {
                    NoticeTip(
                        t(
                            lang,
                            "No se puede aprobar el plan todavía: caja real ${fmtMoney(st.cajaCents, st.currency)} y presupuesto disponible ${fmtMoney(st.budgetAvailableCents, st.currency)}. El Banco debe registrar primero un ingreso real (caja IN).",
                            "Não se pode aprovar o plano ainda: caixa real ${fmtMoney(st.cajaCents, st.currency)} e orçamento disponível ${fmtMoney(st.budgetAvailableCents, st.currency)}. O Banco deve registrar primeiro uma entrada real (caixa IN)."
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if (showPlanForm) {
                    Field(
                        t(lang, "Ingresos previstos del mes (${st.currency}, opcional)", "Entradas previstas do mês (${st.currency}, opcional)"),
                        projectedText,
                        { projectedText = it; planError = null },
                        numeric = true
                    )
                    Field(
                        t(lang, "Nota del plan (opcional)", "Nota do plano (opcional)"),
                        planNote,
                        { if (it.length <= 280) planNote = it; planError = null },
                        singleLine = false
                    )
                    if (planError != null) ErrorLine(errorText(lang, planError!!))
                    Spacer(Modifier.height(6.dp))
                    PrimaryButton(
                        text = if (budgetApproved) {
                            t(lang, "Actualizar plan de $currentMonth", "Atualizar plano de $currentMonth")
                        } else {
                            t(lang, "Aprobar plan de $currentMonth", "Aprovar plano de $currentMonth")
                        },
                        enabled = canApprovePlan,
                        onClick = {
                            planError = null
                            val projected = if (projectedText.isBlank()) 0L else parseAmountCents(projectedText)
                            when {
                                !canApprovePlan -> planError = if (st.cajaCents <= 0L) "no_cash_for_budget" else "budget_empty"
                                projected == null -> planError = "invalid_amount"
                                planNote.length > 280 -> planError = "note_too_long"
                                else -> {
                                    repo.proposeChange(
                                        type = "budget.approve",
                                        payload = buildJsonObject {
                                            put("month", currentMonth)
                                            put("projectedIncomeCents", projected)
                                            put("note", planNote.trim())
                                        },
                                        title = t(lang, "Aprobar plan de $currentMonth", "Aprovar plano de $currentMonth"),
                                        impacts = listOf(
                                            t(
                                                lang,
                                                "Plan de $currentMonth: ingresos previstos ${fmtMoney(projected, st.currency)}" + if (planNote.isNotBlank()) " · nota: ${planNote.trim()}" else "",
                                                "Plano de $currentMonth: entradas previstas ${fmtMoney(projected, st.currency)}" + if (planNote.isNotBlank()) " · nota: ${planNote.trim()}" else ""
                                            ),
                                            t(
                                                lang,
                                                "NO mueve dinero: disponible sigue en ${fmtMoney(st.budgetAvailableCents, st.currency)} y comprometido en ${fmtMoney(st.budgetCommittedCents, st.currency)}.",
                                                "NÃO move dinheiro: disponível segue em ${fmtMoney(st.budgetAvailableCents, st.currency)} e comprometido em ${fmtMoney(st.budgetCommittedCents, st.currency)}."
                                            ),
                                            t(lang, "Habilita publicar trabajos y nuevos compromisos durante $currentMonth.", "Habilita publicar trabalhos e novos compromissos durante $currentMonth."),
                                            t(lang, "Queda registrado en el Historial con tu firma y requiere tu PIN.", "Fica registrado no Histórico com sua assinatura e requer seu PIN.")
                                        ),
                                        confirmLabel = if (budgetApproved) t(lang, "Actualizar plan", "Atualizar plano") else t(lang, "Aprobar plan", "Aprovar plano")
                                    )
                                    showPlanForm = false
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar", "Cancelar"),
                        onClick = { showPlanForm = false; planError = null }
                    )
                } else {
                    SecondaryButton(
                        text = t(lang, "Actualizar plan del mes", "Atualizar plano do mês"),
                        onClick = { showPlanForm = true; planError = null }
                    )
                }
            }
        }
    }
}

@Composable
private fun GovRulesScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    var taxText by remember(st.taxBps) { mutableStateOf(bpsInput(st.taxBps)) }
    var maintText by remember(st.maintenanceBps) { mutableStateOf(bpsInput(st.maintenanceBps)) }
    var showRulesForm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                GovSection.RULES.icon,
                t(lang, "Impuesto y manutención", "Imposto e manutenção"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Porcentajes que se descuentan de cada pago.", "Percentuais descontados de cada pagamento.")
            )
        }
        item {
            SectionCard {
                InfoRow(t(lang, "Impuesto", "Imposto"), fmtPctBps(st.taxBps), emphasize = true)
                InfoRow(t(lang, "Manutención base", "Manutenção base"), fmtPctBps(st.maintenanceBps), emphasize = true)
                Text(
                    t(lang, "Se descuentan de cada pago. La suma con ajustes no puede pasar 100%.", "São descontados de cada pagamento. A soma com ajustes não pode passar 100%."),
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
                    if (localError != null) ErrorLine(errorText(lang, localError!!))
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Revisar y guardar reglas", "Revisar e salvar regras"),
                        onClick = {
                            localError = null
                            val tax = parsePercentBps(taxText)
                            val maint = parsePercentBps(maintText)
                            when {
                                tax == null || maint == null -> localError = "invalid_rates"
                                tax > 10000 || maint > 10000 || tax + maint > 10000 -> localError = "adjustment_exceeds_limit"
                                else -> {
                                    repo.proposeChange(
                                        type = "rules.set",
                                        payload = buildJsonObject {
                                            put("taxBps", tax)
                                            put("maintenanceBps", maint)
                                        },
                                        title = t(lang, "Actualizar impuesto y manutención", "Atualizar imposto e manutenção"),
                                        impacts = listOf(
                                            t(lang, "Impuesto: ${fmtPctBps(st.taxBps)} → ${fmtPctBps(tax)}", "Imposto: ${fmtPctBps(st.taxBps)} → ${fmtPctBps(tax)}"),
                                            t(lang, "Manutención base: ${fmtPctBps(st.maintenanceBps)} → ${fmtPctBps(maint)}", "Manutenção base: ${fmtPctBps(st.maintenanceBps)} → ${fmtPctBps(maint)}"),
                                            t(lang, "Aplica a los pagos de nómina que se confirmen o paguen después de este cambio.", "Vale para os pagamentos de folha confirmados ou pagos depois desta mudança."),
                                            t(lang, "La suma con ajustes individuales no puede pasar 100%; los ajustes existentes se conservan.", "A soma com ajustes individuais não pode passar 100%; os ajustes existentes são mantidos.")
                                        ),
                                        confirmLabel = t(lang, "Guardar reglas", "Salvar regras")
                                    )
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
    }
}

@Composable
private fun GovMaintenanceScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    var adjustMinor by remember { mutableStateOf<String?>(null) }
    var extraText by remember { mutableStateOf("0") }
    var adjustReason by remember { mutableStateOf("") }
    var showAdjustForm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                GovSection.MAINTENANCE.icon,
                t(lang, "Ajustes de manutención", "Ajustes de manutenção"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Extra o descuento individual por menor.", "Extra ou desconto individual por menor.")
            )
        }
        item {
            SectionCard {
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
                Spacer(Modifier.height(4.dp))
                Text(
                    t(lang, "Se suma o resta a la manutención base de un menor al confirmar su trabajo. 0 elimina el ajuste.", "Soma ou subtrai da manutenção base de um menor ao confirmar o trabalho. 0 remove o ajuste."),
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
                    if (localError != null) ErrorLine(errorText(lang, localError!!))
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Revisar y aplicar ajuste", "Revisar e aplicar ajuste"),
                        onClick = {
                            localError = null
                            val extra = parsePercentBps(extraText)
                            val target = adjustMinor
                            val targetMember = st.members.firstOrNull { it.deviceId == target }
                            when {
                                target == null || targetMember == null -> localError = "missing_member"
                                extra == null -> localError = "invalid_bps"
                                st.taxBps + st.maintenanceBps + extra > 10000 -> localError = "adjustment_exceeds_limit"
                                adjustReason.isBlank() -> localError = "missing_reason"
                                else -> {
                                    val old = st.maintenanceAdjustments[target] ?: 0L
                                    repo.proposeChange(
                                        type = "maintenance.adjust",
                                        payload = buildJsonObject {
                                            put("minorId", target)
                                            put("extraBps", extra)
                                            put("reason", adjustReason.trim())
                                        },
                                        title = t(lang, "Ajustar manutención de ${targetMember.name}", "Ajustar manutenção de ${targetMember.name}"),
                                        impacts = listOf(
                                            t(lang, "Ajuste de ${targetMember.name}: ${fmtPctBps(old)} → ${fmtPctBps(extra)} (sobre la manutención base ${fmtPctBps(st.maintenanceBps)})", "Ajuste de ${targetMember.name}: ${fmtPctBps(old)} → ${fmtPctBps(extra)} (sobre a manutenção base ${fmtPctBps(st.maintenanceBps)})"),
                                            t(lang, "Total descontado futuro: ${fmtPctBps(st.taxBps + st.maintenanceBps + extra)} (impuesto + manutención + ajuste).", "Total descontado futuro: ${fmtPctBps(st.taxBps + st.maintenanceBps + extra)} (imposto + manutenção + ajuste)."),
                                            t(lang, "Motivo: ${adjustReason.trim()}", "Motivo: ${adjustReason.trim()}"),
                                            t(lang, "Aplica solo a los próximos trabajos confirmados de ese menor.", "Vale apenas para os próximos trabalhos confirmados desse menor.")
                                        ),
                                        confirmLabel = t(lang, "Aplicar ajuste", "Aplicar ajuste")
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
    }
}

@Composable
private fun GovInflationScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    var inflText by remember(st.inflationBps) { mutableStateOf(bpsInput(st.inflationBps)) }
    var inflReason by remember { mutableStateOf("") }
    var reviewDays by remember { mutableStateOf("7") }
    var showInflationForm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                GovSection.INFLATION.icon,
                t(lang, "Inflación", "Inflação"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Ajusta los pagos nuevos mientras esté vigente.", "Ajusta os pagamentos novos enquanto vigente.")
            )
        }
        item {
            SectionCard {
                InfoRow(t(lang, "Vigente", "Vigente"), fmtPctBps(st.inflationBps), emphasize = st.inflationBps > 0)
                if (st.inflationReason.isNotBlank()) InfoRow(t(lang, "Motivo", "Motivo"), st.inflationReason)
                if (st.inflationReviewAt > 0) InfoRow(t(lang, "Revisión", "Revisão"), fmtTime(st.inflationReviewAt))
                Text(
                    t(lang, "Ajusta el valor de los pagos nuevos mientras esté vigente. No cambia pagos ya confirmados.", "Ajusta o valor dos pagamentos novos enquanto estiver vigente. Não muda pagamentos já confirmados."),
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
                            onClick = {
                                repo.proposeChange(
                                    type = "inflation.clear",
                                    payload = buildJsonObject { },
                                    title = t(lang, "Quitar inflación", "Remover inflação"),
                                    impacts = listOf(
                                        t(lang, "La inflación vigente ${fmtPctBps(st.inflationBps)} pasa a 0%.", "A inflação vigente ${fmtPctBps(st.inflationBps)} passa a 0%."),
                                        t(lang, "Los pagos nuevos ya no se ajustarán por inflación; los ya confirmados no cambian.", "Os pagamentos novos não serão mais ajustados pela inflação; os já confirmados não mudam.")
                                    ),
                                    confirmLabel = t(lang, "Quitar inflación", "Remover inflação")
                                )
                            }
                        )
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Field(t(lang, "Inflación (%)", "Inflação (%)"), inflText, { inflText = it; localError = null }, numeric = true)
                    Field(t(lang, "Motivo", "Motivo"), inflReason, { inflReason = it; localError = null })
                    Field(t(lang, "Revisar en (días)", "Revisar em (dias)"), reviewDays, { reviewDays = it; localError = null }, numeric = true)
                    if (localError != null) ErrorLine(errorText(lang, localError!!))
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Revisar y fijar inflación", "Revisar e fixar inflação"),
                        onClick = {
                            localError = null
                            val bps = parsePercentBps(inflText)
                            val days = reviewDays.trim().toLongOrNull() ?: 0L
                            when {
                                bps == null || bps > 10000 -> localError = "invalid_bps"
                                inflReason.isBlank() -> localError = "missing_reason"
                                else -> {
                                    val reviewAt = System.currentTimeMillis() + days.coerceAtLeast(0) * 86_400_000L
                                    repo.proposeChange(
                                        type = "inflation.set",
                                        payload = buildJsonObject {
                                            put("bps", bps)
                                            put("reason", inflReason.trim())
                                            put("reviewAt", reviewAt)
                                        },
                                        title = t(lang, "Fijar inflación en ${fmtPctBps(bps)}", "Fixar inflação em ${fmtPctBps(bps)}"),
                                        impacts = listOf(
                                            t(lang, "Inflación: ${fmtPctBps(st.inflationBps)} → ${fmtPctBps(bps)}", "Inflação: ${fmtPctBps(st.inflationBps)} → ${fmtPctBps(bps)}"),
                                            t(lang, "Motivo: ${inflReason.trim()}", "Motivo: ${inflReason.trim()}"),
                                            t(lang, "Ajusta los pagos nuevos; los ya confirmados o pagados no cambian.", "Ajusta os pagamentos novos; os já confirmados ou pagos não mudam."),
                                            t(lang, "Revisión sugerida: ${fmtTime(reviewAt)} (solo recordatorio; no quita la inflación sola).", "Revisão sugerida: ${fmtTime(reviewAt)} (apenas lembrete; não remove a inflação sozinha).")
                                        ),
                                        confirmLabel = t(lang, "Fijar inflación", "Fixar inflação")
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

@Composable
private fun GovCloseScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                GovSection.CLOSE.icon,
                t(lang, "Cierre y retribución", "Fechamento e retribuição"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Qué pasa el día 1 y premio al buen ciudadano.", "O que acontece no dia 1 e prêmio ao bom cidadão.")
            )
        }
        item {
            SectionCard(title = t(lang, "Cierre mensual", "Fechamento mensal")) {
                NoticeTip(
                    t(
                        lang,
                        "Al empezar el día 1 en la hora del país, el mes anterior queda terminado. El Banco lo cierra automáticamente al estar en línea, sin voto extra; también puede cerrarlo a mano. Cerrar NO cambia el disponible: calcula resúmenes por menor, paga la retribución de buen ciudadano si está activa y guarda una foto de caja, presupuesto y comprometido. Después, ese mes ya no admite cambios. Si el Banco está desconectado, se cierra solo al reconectarse.",
                        "Ao começar o dia 1 na hora do país, o mês anterior fica terminado. O Banco fecha automaticamente ao ficar online, sem voto extra; também pode fechar manualmente. Fechar NÃO muda o disponível: calcula resumos por menor, paga a retribuição de bom cidadão se ativa e guarda uma foto de caixa, orçamento e comprometido. Depois, esse mês não aceita mais mudanças. Se o Banco estiver offline, fecha sozinho ao reconectar."
                    )
                )
                Spacer(Modifier.height(8.dp))
                InfoRow(t(lang, "Último mes cerrado", "Último mês fechado"), st.lastClosedMonth.ifBlank { t(lang, "ninguno", "nenhum") })
            }
        }
        item {
            SectionCard(title = t(lang, "Retribución buen ciudadano", "Retribuição bom cidadão")) {
                InfoRow(
                    t(lang, "Estado", "Estado"),
                    if (st.goodCitizenEnabled) t(lang, "Activada (hasta 10% del impuesto)", "Ativada (até 10% do imposto)") else t(lang, "Desactivada", "Desativada")
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    t(
                        lang,
                        "Al cerrar cada mes, los menores sin multas ni deuda ese mes pueden recibir hasta 10% del impuesto pagado, solo si hay caja y presupuesto disponible. No crea deuda ni multas.",
                        "Ao fechar cada mês, os menores sem multas nem dívida naquele mês podem receber até 10% do imposto pago, só se houver caixa e orçamento disponível. Não cria dívida nem multas."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = if (st.goodCitizenEnabled) {
                        t(lang, "Desactivar retribución", "Desativar retribuição")
                    } else {
                        t(lang, "Activar retribución (hasta 10%)", "Ativar retribuição (até 10%)")
                    },
                    onClick = {
                        val enabling = !st.goodCitizenEnabled
                        repo.proposeChange(
                            type = "retribution.set",
                            payload = buildJsonObject { put("enabled", enabling) },
                            title = if (enabling) {
                                t(lang, "Activar retribución de buen ciudadano", "Ativar retribuição de bom cidadão")
                            } else {
                                t(lang, "Desactivar retribución de buen ciudadano", "Desativar retribuição de bom cidadão")
                            },
                            impacts = listOf(
                                if (enabling) {
                                    t(
                                        lang,
                                        "Al cerrar cada mes, los menores sin multas ni deuda ese mes podrán recibir hasta 10% del impuesto pagado, solo si hay caja y presupuesto disponible.",
                                        "Ao fechar cada mês, os menores sem multas nem dívida naquele mês poderão receber até 10% do imposto pago, só se houver caixa e orçamento disponível."
                                    )
                                } else {
                                    t(lang, "Los cierres futuros ya no pagarán esta retribución.", "Os próximos fechamentos não pagarão mais esta retribuição.")
                                },
                                t(lang, "No crea deuda ni multas; el pago sale del presupuesto disponible y queda en el Historial.", "Não cria dívida nem multas; o pagamento sai do orçamento disponível e fica no Histórico.")
                            ),
                            confirmLabel = if (enabling) t(lang, "Activar", "Ativar") else t(lang, "Desactivar", "Desativar")
                        )
                    }
                )
            }
        }
    }
}
