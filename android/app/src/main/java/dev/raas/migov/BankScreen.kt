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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

private fun bankGuide(lang: String): List<String> = listOf(
    t(
        lang,
        "Caja real: registra el dinero real que entra o sale. Un ingreso (IN) suma a la caja real y, convertido a la tasa vigente, suma de inmediato al presupuesto disponible del mes en curso. No hay una bolsa separada de 'próximo mes': lo que no se gasta arrastra solo al mes siguiente.",
        "Caixa real: registre o dinheiro real que entra ou sai. Uma entrada (IN) soma ao caixa real e, convertida pela taxa vigente, soma na hora ao orçamento disponível do mês atual. Não há uma bolsa separada de 'próximo mês': o que não for gasto passa sozinho para o mês seguinte."
    ),
    t(
        lang,
        "Un retiro (OUT) resta de la caja real y también del presupuesto convertido; siempre la caja real debe cubrir el 100% de las obligaciones (presupuesto disponible + comprometido + saldos de menores).",
        "Uma retirada (OUT) subtrai do caixa real e também do orçamento convertido; sempre o caixa real deve cobrir 100% das obrigações (orçamento disponível + comprometido + saldos dos menores)."
    ),
    t(
        lang,
        "Presupuesto: el Banco registra primero el dinero real (caja IN). Gobierno aprueba después el plan del mes, que solo habilita publicar trabajos y asumir compromisos nuevos; aprobar no mueve dinero. Lo recaudado por impuestos, manutención y multas también entra al presupuesto disponible.",
        "Orçamento: o Banco registra primeiro o dinheiro real (caixa IN). Governo aprova depois o plano do mês, que só habilita publicar trabalhos e assumir novos compromissos; aprovar não move dinheiro. O arrecadado por impostos, manutenção e multas também entra no orçamento disponível."
    ),
    t(
        lang,
        "Límites del dinero: el Banco no crea ni devuelve dinero que no existe. Publicar un trabajo exige plan aprobado y suficiente presupuesto disponible; nunca se publica más de lo que el dinero permite. Cancelar o eliminar un trabajo solo devuelve al presupuesto disponible lo que estaba comprometido (como máximo ese compromiso; nunca crea dinero) y no toca la caja real.",
        "Limites do dinheiro: o Banco não cria nem devolve dinheiro que não existe. Publicar um trabalho exige plano aprovado e orçamento disponível suficiente; nunca se publica mais do que o dinheiro permite. Cancelar ou excluir um trabalho só devolve ao orçamento disponível o que estava comprometido (no máximo esse compromisso; nunca cria dinheiro) e não toca o caixa real."
    ),
    t(
        lang,
        "Cierre mensual: al empezar el día 1 (hora del país) el mes anterior queda terminado. Este dispositivo lo cierra automáticamente al estar en línea, sin voto extra y del más antiguo al más nuevo; también puedes cerrarlo a mano. Cerrar calcula resúmenes por menor, paga la retribución de buen ciudadano si está activa y guarda una foto de caja y presupuesto. El sobrante no se toca: sigue disponible para el mes siguiente.",
        "Fechamento mensal: ao começar o dia 1 (hora do país) o mês anterior fica terminado. Este aparelho fecha automaticamente ao ficar online, sem voto extra e do mais antigo para o mais novo; você também pode fechar manualmente. Fechar calcula resumos por menor, paga a retribuição de bom cidadão se ativa e guarda uma foto de caixa e orçamento. A sobra não é tocada: segue disponível para o mês seguinte."
    ),
    t(
        lang,
        "Tasa de cambio: moneda local por 1 real. Un cambio anunciado rige 24 h después. Se usa para convertir cada caja IN/OUT y cada pago real.",
        "Taxa de câmbio: moeda local por 1 real. Uma mudança anunciada vale 24 h depois. É usada para converter cada caixa IN/OUT e cada pagamento real."
    ),
    t(
        lang,
        "Nómina: paga trabajos confirmados en la pestaña Nómina. Pagos: aprueba y paga en un solo paso en la pestaña Pagos, agrupados por menor y en dinero real según la tasa. Transferencias: ejecuta en Transferir. Mayores: liquida la cuenta de un menor en Liquidación; es definitiva.",
        "Folha: pague trabalhos confirmados na aba Folha. Pagamentos: aprove e pague em um só passo na aba Pagamentos, agrupados por menor e em dinheiro real conforme a taxa. Transferências: execute em Transferir. Maiores: liquide a conta de um menor em Liquidação; é definitiva."
    )
)

private enum class BankSection(val id: String, val icon: ImageVector) {
    CASH("cash", Icons.Default.AccountBalance),
    RATE("rate", Icons.Default.CurrencyExchange),
    BUDGET("budget", Icons.Default.AccountBalanceWallet),
    PAYMENTS("payments", Icons.Default.Payments),
    CLOSE("close", Icons.Default.Event),
    SETTLE("settle", Icons.Default.People),
    METHODS("methods", Icons.Default.AccountBalanceWallet)
}

@Composable
fun BankScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val me = st.members.firstOrNull { it.deviceId == ui.identity?.deviceId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    val isBank = me?.hasRole(Roles.BANK) == true
    if (!Roles.canSeeModule(role, "bank")) return
    val now = System.currentTimeMillis()
    val currentMonth = Reducer.monthKey(now, st.timezone)
    val effectiveRate = Reducer.effectiveRatePpm(st, now)
    val coverage = Reducer.coveragePercent(st, effectiveRate)?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—"
    val plan = st.budgetPlans[currentMonth]
    val budgetApproved = st.approvedMonth == currentMonth
    val pendingMonths = Reducer.pendingCloseMonths(st, now)
    val payableCount = st.paymentRequests.count { it.status == PaymentStatus.GOV_APPROVED || it.status == PaymentStatus.READY }
    val minorsCount = st.members.count { it.role == Roles.MINOR && it.active && !it.settled }

    var sectionId by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    val section = BankSection.values().firstOrNull { it.id == sectionId }
    BackHandler(enabled = section != null) { sectionId = null }

    if (section == null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                ModuleHeader(
                    Icons.Default.AccountBalance,
                    t(lang, "Banco", "Banco"),
                    t(lang, "Caja real, tasa, presupuesto y cierre mensual.", "Caixa real, taxa, orçamento e fechamento mensal."),
                    onHelp = { showGuide = true }
                )
            }
            item {
                FirstTimeGuide(
                    title = t(lang, "Caja real, presupuesto y cierre", "Caixa real, orçamento e fechamento"),
                    lines = bankGuide(lang).take(3),
                    lang = lang,
                    seen = "bank" in ui.data.seenGuides,
                    onSeen = { repo.markGuideSeen("bank") }
                )
            }
            item {
                BalanceHero(
                    label = t(lang, "Caja real", "Caixa real"),
                    value = fmtMoney(st.cajaCents, st.currency),
                    note = t(lang, "Cobertura: ", "Cobertura: ") + coverage + " · " + t(lang, "disponible ", "disponível ") + fmtMoney(st.budgetAvailableCents, st.currency),
                    emphasize = true
                )
            }
            item {
                SectionCard(title = t(lang, "Secciones del Banco", "Seções do Banco")) {
                    InfoRow(t(lang, "Tasa vigente", "Taxa vigente"), "${fmtPpm(effectiveRate)} ${st.currency} / 1 real")
                    InfoRow(t(lang, "Presupuesto de $currentMonth", "Orçamento de $currentMonth"), if (budgetApproved) t(lang, "Aprobado", "Aprovado") else t(lang, "Sin aprobar", "Não aprovado"))
                    InfoRow(t(lang, "Disponible para publicar", "Disponível para publicar"), fmtMoney(st.budgetAvailableCents, st.currency))
                    InfoRow(t(lang, "Comprometido en trabajos", "Comprometido em trabalhos"), fmtMoney(st.budgetCommittedCents, st.currency))
                    InfoRow(t(lang, "Obligaciones totales", "Obrigações totais"), fmtMoney(Reducer.obligationsCents(st), st.currency))
                }
            }
            item {
                ActionRow(
                    icon = BankSection.CASH.icon,
                    title = t(lang, "Caja real y presupuesto", "Caixa real e orçamento"),
                    subtitle = t(lang, "Registrar ingreso o retiro real (pin obligatorio)", "Registrar entrada ou retirada real (PIN obrigatório)"),
                    onClick = { sectionId = BankSection.CASH.id }
                )
            }
            item {
                ActionRow(
                    icon = BankSection.RATE.icon,
                    title = t(lang, "Tasa de cambio", "Taxa de câmbio"),
                    subtitle = "${fmtPpm(effectiveRate)} ${st.currency} / 1 real" + (st.pendingRate?.let { " · " + t(lang, "cambio anunciado", "mudança anunciada") } ?: ""),
                    onClick = { sectionId = BankSection.RATE.id }
                )
            }
            item {
                ActionRow(
                    icon = BankSection.BUDGET.icon,
                    title = t(lang, "Presupuesto del mes", "Orçamento do mês"),
                    subtitle = if (budgetApproved) t(lang, "Plan aprobado por Gobierno", "Plano aprovado pelo Governo") else t(lang, "Esperando aprobación de Gobierno", "Aguardando aprovação do Governo"),
                    onClick = { sectionId = BankSection.BUDGET.id },
                    tone = if (budgetApproved) Tone.SUCCESS else Tone.WARNING
                )
            }

            item {
                ActionRow(
                    icon = BankSection.CLOSE.icon,
                    title = t(lang, "Cierre mensual", "Fechamento mensal"),
                    subtitle = if (pendingMonths.isEmpty()) t(lang, "Sin meses pendientes", "Sem meses pendentes") else t(lang, "${pendingMonths.size} mes(es) por cerrar", "${pendingMonths.size} mês(es) a fechar"),
                    onClick = { sectionId = BankSection.CLOSE.id },
                    tone = if (pendingMonths.isEmpty()) Tone.PRIMARY else Tone.WARNING
                )
            }
            if (isBank) {
                item {
                    ActionRow(
                        icon = BankSection.METHODS.icon,
                        title = t(lang, "Métodos de pago", "Métodos de pagamento"),
                        subtitle = t(
                            lang,
                            "${st.paymentMethods.count { it.active }} activo(s) de ${st.paymentMethods.size} · formularios que llena el menor",
                            "${st.paymentMethods.count { it.active }} ativo(s) de ${st.paymentMethods.size} · formulários que o menor preenche"
                        ),
                        onClick = { sectionId = BankSection.METHODS.id }
                    )
                }
                item {
                    ActionRow(
                        icon = BankSection.SETTLE.icon,
                        title = t(lang, "Liquidación de cuentas", "Liquidação de contas"),
                        subtitle = if (minorsCount == 0) t(lang, "Sin menores activos", "Sem menores ativos") else t(lang, "$minorsCount menor(es) · cobrar deuda y pagar sobrante", "$minorsCount menor(es) · cobrar dívida e pagar sobra"),
                        onClick = { sectionId = BankSection.SETTLE.id },
                        tone = Tone.WARNING
                    )
                }
            }
        }
    } else {
        val onBack = { sectionId = null }
        when (section) {
            BankSection.CASH -> BankCashScreen(ui, repo, lang, onBack)
            BankSection.RATE -> BankRateScreen(ui, repo, lang, onBack)
            BankSection.BUDGET -> BankBudgetScreen(ui, repo, lang, onBack)
            BankSection.PAYMENTS -> BankPaymentsScreen(ui, repo, lang, onBack)
            BankSection.CLOSE -> BankCloseScreen(ui, repo, lang, onBack)
            BankSection.SETTLE -> BankSettleScreen(ui, repo, lang, if (isBank) Roles.BANK else role, onBack)
            BankSection.METHODS -> BankMethodsScreen(ui, repo, lang, onBack)
        }
    }

    if (showGuide) {
        GuideDialog(
            title = t(lang, "Guía del Banco", "Guia do Banco"),
            lines = bankGuide(lang),
            lang = lang,
            onDismiss = { showGuide = false }
        )
    }
}

@Composable
private fun BankCashScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val currentMonth = Reducer.monthKey(now, st.timezone)
    val effectiveRate = Reducer.effectiveRatePpm(st, now)
    val coverage = Reducer.coveragePercent(st, effectiveRate)?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—"
    var cashDir by remember { mutableStateOf("IN") }
    var cashAmount by remember { mutableStateOf("") }
    var cashReason by remember { mutableStateOf("") }
    var showCashForm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                BankSection.CASH.icon,
                t(lang, "Caja real y presupuesto", "Caixa real e orçamento"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Ingresos y retiros en moneda real.", "Entradas e retiradas em moeda real.")
            )
        }
        item {
            SectionCard {
                InfoRow(t(lang, "Caja real", "Caixa real"), fmtMoney(st.cajaCents, st.currency), emphasize = true)
                InfoRow(t(lang, "Obligaciones totales", "Obrigações totais"), fmtMoney(Reducer.obligationsCents(st), st.currency))
                InfoRow(t(lang, "Cobertura", "Cobertura"), coverage)
                InfoRow(t(lang, "Presupuesto disponible", "Orçamento disponível"), fmtMoney(st.budgetAvailableCents, st.currency))
                InfoRow(t(lang, "Presupuesto comprometido", "Orçamento comprometido"), fmtMoney(st.budgetCommittedCents, st.currency))
                Text(
                    t(lang, "La caja real debe cubrir el 100% de las obligaciones.", "O caixa real deve cobrir 100% das obrigações."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                NoticeTip(
                    t(
                        lang,
                        "Destino de la caja: el ingreso real (IN) se convierte a la tasa vigente y entra de inmediato al presupuesto disponible del mes en curso ($currentMonth). El retiro (OUT) descuenta caja real y presupuesto convertido, y debe mantener cobertura ≥ 100%. Cada movimiento pide tu PIN.",
                        "Destino do caixa: a entrada real (IN) é convertida pela taxa vigente e entra na hora no orçamento disponível do mês atual ($currentMonth). A retirada (OUT) desconta caixa real e orçamento convertido, e deve manter cobertura ≥ 100%. Cada movimento pede seu PIN."
                    )
                )
                if (!showCashForm) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Registrar movimiento de caja", "Registrar movimento de caixa"),
                        onClick = { showCashForm = true; cashDir = "IN"; cashAmount = ""; cashReason = ""; localError = null }
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    SegmentedToggle(
                        options = listOf("IN" to t(lang, "Ingreso", "Entrada"), "OUT" to t(lang, "Retiro", "Retirada")),
                        selected = cashDir,
                        onSelect = { cashDir = it; localError = null }
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (cashDir == "IN") {
                            t(lang, "Suma a la caja real y al presupuesto disponible del mes en curso (fondo único).", "Soma ao caixa real e ao orçamento disponível do mês atual (fundo único).")
                        } else {
                            t(lang, "Resta de la caja real y del presupuesto disponible; exige cobertura ≥ 100%.", "Subtrai do caixa real e do orçamento disponível; exige cobertura ≥ 100%.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Field(t(lang, "Monto real", "Valor real"), cashAmount, { cashAmount = it; localError = null }, numeric = true)
                    Field(t(lang, "Motivo", "Motivo"), cashReason, { cashReason = it; localError = null })
                    if (localError != null) ErrorLine(errorText(lang, localError!!))
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Revisar y guardar movimiento", "Revisar e salvar movimento"),
                        onClick = {
                            localError = null
                            val cents = parseAmountCents(cashAmount)
                            val country = if (cents != null) Reducer.realToCountryCents(cents, effectiveRate) else 0L
                            when {
                                cents == null || cents <= 0 -> localError = "invalid_amount"
                                cashReason.isBlank() -> localError = "missing_reason"
                                else -> {
                                    val newCaja = if (cashDir == "IN") st.cajaCents + cents else st.cajaCents - cents
                                    val newBudget = if (cashDir == "IN") st.budgetAvailableCents + country else st.budgetAvailableCents - country
                                    val impacts = buildList {
                                        add(
                                            if (cashDir == "IN") {
                                                t(
                                                    lang,
                                                    "Entran ${fmtMoney(cents, "real")} a la caja real → ${fmtMoney(newCaja, st.currency)} (${fmtMoney(cents, "real")} reales).",
                                                    "Entram ${fmtMoney(cents, "real")} no caixa real → ${fmtMoney(newCaja, st.currency)} (${fmtMoney(cents, "real")} reais)."
                                                )
                                            } else {
                                                t(
                                                    lang,
                                                    "Salen ${fmtMoney(cents, "real")} de la caja real → ${fmtMoney(newCaja, st.currency)} (${fmtMoney(cents, "real")} reales).",
                                                    "Saem ${fmtMoney(cents, "real")} do caixa real → ${fmtMoney(newCaja, st.currency)} (${fmtMoney(cents, "real")} reais)."
                                                )
                                            }
                                        )
                                        add(
                                            t(
                                                lang,
                                                "Convertido a la tasa vigente (${fmtPpm(effectiveRate)}): ${if (cashDir == "IN") "+" else "-"}${fmtMoney(country, st.currency)}. Presupuesto disponible: ${fmtMoney(st.budgetAvailableCents, st.currency)} → ${fmtMoney(newBudget, st.currency)}.",
                                                "Convertido pela taxa vigente (${fmtPpm(effectiveRate)}): ${if (cashDir == "IN") "+" else "-"}${fmtMoney(country, st.currency)}. Orçamento disponível: ${fmtMoney(st.budgetAvailableCents, st.currency)} → ${fmtMoney(newBudget, st.currency)}."
                                            )
                                        )
                                        add(
                                            if (cashDir == "IN") {
                                                t(
                                                    lang,
                                                    "Entra al presupuesto del mes en curso ($currentMonth) como fondo único; el sobrante arrastra automáticamente al mes siguiente.",
                                                    "Entra no orçamento do mês atual ($currentMonth) como fundo único; a sobra passa automaticamente para o mês seguinte."
                                                )
                                            } else {
                                                t(lang, "La cobertura debe seguir en 100% o más; si baja, el movimiento se rechaza.", "A cobertura deve continuar em 100% ou mais; se cair, o movimento é recusado.")
                                            }
                                        )
                                        add(t(lang, "Motivo: ${cashReason.trim()}", "Motivo: ${cashReason.trim()}"))
                                        add(t(lang, "Queda firmado en el Historial y requiere tu PIN.", "Fica assinado no Histórico e requer seu PIN."))
                                    }
                                    repo.proposeChange(
                                        type = "cash.move",
                                        payload = jsonObj("direction" to cashDir, "amountCents" to cents, "reason" to cashReason.trim()),
                                        title = if (cashDir == "IN") t(lang, "Registrar ingreso de caja real", "Registrar entrada de caixa real") else t(lang, "Registrar retiro de caja real", "Registrar retirada de caixa real"),
                                        impacts = impacts,
                                        confirmLabel = t(lang, "Guardar movimiento", "Salvar movimento")
                                    )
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
    }
}

@Composable
private fun BankRateScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val effectiveRate = Reducer.effectiveRatePpm(st, now)
    val coverage = Reducer.coveragePercent(st, effectiveRate)?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—"
    var rateText by remember { mutableStateOf(fmtPpm(effectiveRate)) }
    var rateReason by remember { mutableStateOf("") }
    var showRateForm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                BankSection.RATE.icon,
                t(lang, "Tasa de cambio", "Taxa de câmbio"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Moneda local por 1 real; cambio vigente a las 24 h.", "Moeda local por 1 real; mudança válida em 24 h.")
            )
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
            SectionCard {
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
                        onClick = { showRateForm = true; rateText = fmtPpm(effectiveRate); rateReason = ""; localError = null }
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    Field(t(lang, "Nueva tasa (${st.currency} por 1 real)", "Nova taxa (${st.currency} por 1 real)"), rateText, { rateText = it; localError = null }, numeric = true)
                    Field(t(lang, "Motivo", "Motivo"), rateReason, { rateReason = it; localError = null })
                    if (localError != null) ErrorLine(errorText(lang, localError!!))
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Revisar y anunciar tasa (vigente en 24 h)", "Revisar e anunciar taxa (válida em 24 h)"),
                        onClick = {
                            localError = null
                            val ppm = parseRatePpm(rateText)
                            when {
                                ppm == null -> localError = "invalid_rate"
                                rateReason.isBlank() -> localError = "missing_reason"
                                ppm == effectiveRate && st.pendingRate == null -> localError = "same_rate"
                                else -> {
                                    val effectiveAt = now + 24L * 60L * 60L * 1000L
                                    repo.proposeChange(
                                        type = "rate.set",
                                        payload = jsonObj("ratePpm" to ppm, "reason" to rateReason.trim()),
                                        title = t(lang, "Anunciar nueva tasa", "Anunciar nova taxa"),
                                        impacts = listOf(
                                            t(lang, "Tasa: ${fmtPpm(effectiveRate)} → ${fmtPpm(ppm)} ${st.currency} por 1 real.", "Taxa: ${fmtPpm(effectiveRate)} → ${fmtPpm(ppm)} ${st.currency} por 1 real."),
                                            t(
                                                lang,
                                                "No cambia nada ahora: la nueva tasa rige desde ${fmtTime(effectiveAt)} (24 h después) y hasta entonces se usa la actual.",
                                                "Não muda nada agora: a nova taxa vale a partir de ${fmtTime(effectiveAt)} (24 h depois) e até então usa-se a atual."
                                            ),
                                            t(
                                                lang,
                                                "Se usará para convertir caja IN/OUT y pagos reales; cambia el presupuesto que recibe cada ingreso real y la cobertura (hoy $coverage). La cobertura con la nueva tasa debe seguir ≥ 100%; si no, se rechaza.",
                                                "Será usada para converter caixa IN/OUT e pagamentos reais; muda o orçamento que cada entrada real recebe e a cobertura (hoje $coverage). A cobertura com a nova taxa deve continuar ≥ 100%; se não, é recusada."
                                            ),
                                            t(lang, "Motivo: ${rateReason.trim()}", "Motivo: ${rateReason.trim()}"),
                                            t(lang, "Requiere tu PIN para confirmarse.", "Requer seu PIN para confirmar.")
                                        ),
                                        confirmLabel = t(lang, "Anunciar tasa", "Anunciar taxa")
                                    )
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
    }
}

@Composable
private fun BankBudgetScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val currentMonth = Reducer.monthKey(now, st.timezone)
    val plan = st.budgetPlans[currentMonth]
    val budgetApproved = st.approvedMonth == currentMonth
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                BankSection.BUDGET.icon,
                t(lang, "Presupuesto de $currentMonth", "Orçamento de $currentMonth"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Solo lectura: Gobierno aprueba el plan.", "Somente leitura: o Governo aprova o plano.")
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
                Spacer(Modifier.height(6.dp))
                InfoRow(t(lang, "Disponible para nuevos trabajos", "Disponível para novos trabalhos"), fmtMoney(st.budgetAvailableCents, st.currency), emphasize = true)
                InfoRow(t(lang, "Comprometido", "Comprometido"), fmtMoney(st.budgetCommittedCents, st.currency))
                if (plan != null) {
                    InfoRow(t(lang, "Presupuesto aprobado (total al aprobar)", "Orçamento aprovado (total ao aprovar)"), fmtMoney(plan.availableAtApprovalCents + plan.committedAtApprovalCents, st.currency), emphasize = true)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    t(
                        lang,
                        "El Banco registra el dinero real (Caja IN); Gobierno solo aprueba el plan del mes y aprobar no mueve dinero ni crea saldo. Sin plan aprobado no se publican trabajos nuevos, pero las obligaciones ya comprometidas se siguen pagando. Aprobar exige caja y presupuesto disponible mayores que 0.",
                        "O Banco registra o dinheiro real (Caixa IN); o Governo só aprova o plano do mês e aprovar não move dinheiro nem cria saldo. Sem plano aprovado não se publicam trabalhos novos, mas as obrigações já comprometidas continuam sendo pagas. Aprovar exige caixa e orçamento disponível maiores que 0."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                NoticeTip(
                    t(
                        lang,
                        "Reglas duras del Banco: no se puede publicar más trabajo del que el presupuesto disponible permite; cancelar o eliminar un trabajo solo devuelve como máximo lo que estaba comprometido (nunca crea dinero) y no mueve caja real. La caja real debe cubrir siempre el 100% de las obligaciones.",
                        "Regras duras do Banco: não se pode publicar mais trabalho do que o orçamento disponível permite; cancelar ou excluir um trabalho só devolve no máximo o que estava comprometido (nunca cria dinheiro) e não move caixa real. O caixa real deve cobrir sempre 100% das obrigações."
                    )
                )
                if (plan != null) {
                    Spacer(Modifier.height(8.dp))
                    InfoRow(t(lang, "Aprobó", "Aprovou"), nameOf(plan.approvedBy) + " · " + fmtTime(plan.approvedAt))
                    InfoRow(t(lang, "Disponible al aprobar", "Disponível ao aprovar"), fmtMoney(plan.availableAtApprovalCents, st.currency))
                    InfoRow(t(lang, "Comprometido al aprobar", "Comprometido ao aprovar"), fmtMoney(plan.committedAtApprovalCents, st.currency))
                    InfoRow(t(lang, "Ingresos previstos", "Entradas previstas"), fmtMoney(plan.projectedIncomeCents, st.currency))
                    if (plan.note.isNotBlank()) InfoRow(t(lang, "Nota del plan", "Nota do plano"), plan.note)
                }
            }
        }
    }
}

@Composable
private fun BankPaymentsScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    var payPrompt by remember { mutableStateOf<PromptSpec?>(null) }
    val payable = st.paymentRequests
        .filter { it.status == PaymentStatus.GOV_APPROVED || it.status == PaymentStatus.READY }
        .sortedBy { it.createdAt }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                BankSection.PAYMENTS.icon,
                t(lang, "Pagos por liquidar", "Pagamentos por liquidar"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Solicitudes aprobadas por Gobierno.", "Solicitações aprovadas pelo Governo.")
            )
        }
        item {
            NoticeTip(
                t(
                    lang,
                    "Valida, rechaza o confirma el pago real. Pagar no cambia el presupuesto disponible (el saldo del menor ya estaba respaldado); si el pago falla, la reserva vuelve al menor. Cada acción pide tu PIN.",
                    "Valide, recuse ou confirme o pagamento real. Pagar não muda o orçamento disponível (o saldo do menor já estava respaldado); se falhar, a reserva volta ao menor. Cada ação pede seu PIN."
                )
            )
        }
        if (payable.isEmpty()) {
            item {
                SectionCard {
                    EmptyState(lang, "No hay pagos aprobados esperando al Banco.", "Não há pagamentos aprovados esperando o Banco.")
                }
            }
        }
        items(payable.size, key = { payable[it].id }) { idx ->
            val req = payable[idx]
            SectionCard {
                Text(
                    "${req.concept.ifBlank { t(lang, "Pago", "Pagamento") }} · ${fmtMoney(req.amountCents, st.currency)}",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "${t(lang, "Menor", "Menor")}: ${nameOf(req.minorId)} · ${req.method} · " + when (req.status) {
                        PaymentStatus.READY -> t(lang, "listo para confirmar pago", "pronto para confirmar pagamento")
                        else -> t(lang, "aprobado por Gobierno, pendiente de validar", "aprovado pelo Governo, pendente de validar")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                PaymentFieldsView(req, Roles.BANK, lang)
                Spacer(Modifier.height(6.dp))
                if (req.status == PaymentStatus.GOV_APPROVED) {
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
                                    t(lang, "Queda firmado en el Historial y requiere tu PIN.", "Fica assinado no Histórico e requer seu PIN.")
                                ),
                                confirmLabel = t(lang, "Validar pago", "Validar pagamento")
                            )
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    SecondaryButton(
                        text = t(lang, "Rechazar", "Recusar"),
                        onClick = {
                            payPrompt = PromptSpec(
                                title = t(lang, "Bloquear/rechazar pago (Banco)", "Bloquear/recusar pagamento (Banco)"),
                                fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                confirmLabel = t(lang, "Rechazar", "Recusar")
                            ) { vals ->
                                payPrompt = null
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
                if (req.status == PaymentStatus.READY) {
                    PrimaryButton(
                        text = t(lang, "Confirmar pago realizado", "Confirmar pagamento realizado"),
                        onClick = {
                            payPrompt = PromptSpec(
                                title = t(lang, "Confirmar pago realizado", "Confirmar pagamento realizado"),
                                fields = listOf(t(lang, "Referencia", "Referência") to "pago-${shortId(req.id)}"),
                                confirmLabel = t(lang, "Marcar pagado", "Marcar pago")
                            ) { vals ->
                                payPrompt = null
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
                                        t(lang, "Exige cobertura ≥ 100% y que el menor no tenga multa bloqueante; si no, se rechaza.", "Exige cobertura ≥ 100% e que o menor não tenha multa bloqueante; senão, é recusado."),
                                        t(lang, "Queda firmado en el Historial y requiere tu PIN.", "Fica assinado no Histórico e requer seu PIN.")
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
                            payPrompt = PromptSpec(
                                title = t(lang, "Marcar pago fallido (libera reserva)", "Marcar pagamento falho (libera reserva)"),
                                fields = listOf(t(lang, "Referencia / motivo", "Referência / motivo") to ""),
                                confirmLabel = t(lang, "Marcar fallido", "Marcar falho")
                            ) { vals ->
                                payPrompt = null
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
    payPrompt?.let { spec -> InputDialog(spec = spec, lang = lang, onDismiss = { payPrompt = null }) }
}

@Composable
private fun BankCloseScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val currentMonth = Reducer.monthKey(now, st.timezone)
    val pendingMonths = Reducer.pendingCloseMonths(st, now)
    var closeMonthText by remember { mutableStateOf(pendingMonths.firstOrNull() ?: Reducer.previousMonth(currentMonth)) }
    var showCloseForm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                BankSection.CLOSE.icon,
                t(lang, "Cierre mensual", "Fechamento mensal"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Foto de caja, presupuesto y comprometido.", "Foto de caixa, orçamento e comprometido.")
            )
        }
        item {
            SectionCard {
                InfoRow(t(lang, "Mes actual", "Mês atual"), currentMonth)
                InfoRow(t(lang, "Último mes cerrado", "Último mês fechado"), st.lastClosedMonth.ifBlank { t(lang, "ninguno", "nenhum") })
                InfoRow(
                    t(lang, "Meses terminados por cerrar", "Meses terminados a fechar"),
                    if (pendingMonths.isEmpty()) t(lang, "ninguno", "nenhum") else pendingMonths.joinToString(", ")
                )
                InfoRow(
                    t(lang, "Retribución buen ciudadano", "Retribuição bom cidadão"),
                    if (st.goodCitizenEnabled) t(lang, "Activada (hasta 10% del impuesto)", "Ativada (até 10% do imposto)") else t(lang, "Desactivada", "Desativada")
                )
                Spacer(Modifier.height(6.dp))
                NoticeTip(
                    t(
                        lang,
                        "Al empezar el día 1 en la hora del país, el mes anterior queda terminado y ya no admite cambios. El Banco lo cierra automáticamente al conectarse (sin voto extra, del más antiguo al más nuevo); también puedes cerrarlo a mano aquí. Cerrar calcula resúmenes por menor, paga la retribución si está activa y guarda una foto de caja, presupuesto y comprometido. El sobrante sigue disponible y arrastra al mes siguiente.",
                        "Ao começar o dia 1 na hora do país, o mês anterior fica terminado e não aceita mais mudanças. O Banco fecha automaticamente ao conectar (sem voto extra, do mais antigo para o mais novo); você também pode fechar manualmente aqui. Fechar calcula resumos por menor, paga a retribuição se ativa e guarda uma foto de caixa, orçamento e comprometido. A sobra segue disponível e passa para o mês seguinte."
                    )
                )
                if (pendingMonths.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    NoticeTip(
                        t(
                            lang,
                            "Hay ${pendingMonths.size} mes(es) terminado(s) por cerrar. Se cierran solos cuando este dispositivo tiene conexión.",
                            "Há ${pendingMonths.size} mês(es) terminado(s) a fechar. Fecham sozinhos quando este aparelho tem conexão."
                        )
                    )
                    Spacer(Modifier.height(6.dp))
                    SecondaryButton(
                        text = t(lang, "Cerrar meses pendientes ahora", "Fechar meses pendentes agora"),
                        onClick = { repo.closePendingMonths() }
                    )
                }
                if (!showCloseForm) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Cerrar un mes manualmente", "Fechar um mês manualmente"),
                        onClick = {
                            closeMonthText = pendingMonths.firstOrNull() ?: Reducer.previousMonth(currentMonth)
                            showCloseForm = true
                            localError = null
                        }
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    Field(t(lang, "Mes a cerrar (AAAA-MM)", "Mês a fechar (AAAA-MM)"), closeMonthText, { closeMonthText = it; localError = null })
                    if (localError != null) ErrorLine(errorText(lang, localError!!))
                    Spacer(Modifier.height(4.dp))
                    PrimaryButton(
                        text = t(lang, "Revisar y cerrar mes", "Revisar e fechar mês"),
                        onClick = {
                            localError = null
                            val m = closeMonthText.trim()
                            when {
                                !Regex("\\d{4}-\\d{2}").matches(m) -> localError = "invalid_month"
                                m >= currentMonth -> localError = "month_not_past"
                                pendingMonths.isNotEmpty() && m != pendingMonths.first() -> localError = "month_out_of_order"
                                else -> {
                                    repo.proposeChange(
                                        type = "month.close",
                                        payload = jsonObj("month" to m),
                                        title = t(lang, "Cerrar el mes $m", "Fechar o mês $m"),
                                        impacts = listOf(
                                            t(lang, "Se cierran los resúmenes de $m por menor; después ese mes ya no admite cambios.", "Fecham-se os resumos de $m por menor; depois esse mês não aceita mais mudanças."),
                                            t(lang, "Si la retribución de buen ciudadano está activa, se paga hasta 10% del impuesto a los menores sin multas ni deuda ese mes, solo con caja y presupuesto disponibles.", "Se a retribuição de bom cidadão estiver ativa, paga-se até 10% do imposto aos menores sem multas nem dívida naquele mês, só se houver caixa e orçamento disponíveis."),
                                            t(lang, "Se guarda una foto de caja (${fmtMoney(st.cajaCents, st.currency)}), presupuesto disponible (${fmtMoney(st.budgetAvailableCents, st.currency)}) y comprometido (${fmtMoney(st.budgetCommittedCents, st.currency)}).", "Guarda-se uma foto de caixa (${fmtMoney(st.cajaCents, st.currency)}), orçamento disponível (${fmtMoney(st.budgetAvailableCents, st.currency)}) e comprometido (${fmtMoney(st.budgetCommittedCents, st.currency)})."),
                                            t(lang, "No mueve el fondo ni resetea el presupuesto: el sobrante arrastra automáticamente al mes siguiente. No requiere voto de Gobierno.", "Não move o fundo nem reinicia o orçamento: a sobra passa automaticamente para o mês seguinte. Não requer voto do Governo.")
                                        ),
                                        confirmLabel = t(lang, "Cerrar mes", "Fechar mês")
                                    )
                                    showCloseForm = false
                                }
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
    }
}

@Composable
private fun BankSettleScreen(ui: UiState, repo: Repository, lang: String, role: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
    val effectiveRate = Reducer.effectiveRatePpm(st, now)
    var settleTarget by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                BankSection.SETTLE.icon,
                t(lang, "Liquidación de cuentas", "Liquidação de contas"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Mayoría de edad: cobrar deuda y pagar sobrante.", "Maioridade: cobrar dívida e pagar sobra.")
            )
        }
        if (role != Roles.BANK) {
            item {
                NoticeTip(t(lang, "Solo el Banco puede liquidar cuentas de menores.", "Só o Banco pode liquidar contas de menores."))
            }
        } else {
            item {
                NoticeTip(t(lang, "Liquidar una cuenta de menor es definitivo: cobra deudas con su saldo, perdona el resto y paga lo que sobra en moneda real. Pide tu PIN.", "Liquidar uma conta de menor é definitivo: cobra dívidas com o saldo, perdoa o resto e paga o que sobra em moeda real. Pede seu PIN."))
            }
            if (minors.isEmpty()) {
                item {
                    SectionCard {
                        EmptyState(lang, "No hay menores activos.", "Não há menores ativos.")
                    }
                }
            }
            items(minors.size, key = { minors[it].deviceId }) { idx ->
                val m = minors[idx]
                val acc = st.accounts[m.deviceId] ?: Account(m.deviceId)
                val debt = Reducer.totalDebtCents(st, m.deviceId)
                SectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Liquidar a ${m.name}", "Liquidar ${m.name}"),
                        onClick = { settleTarget = m.deviceId }
                    )
                }
            }
        }
    }

    settleTarget?.let { target ->
        val m = st.members.firstOrNull { it.deviceId == target }
        val acc = st.accounts[target] ?: Account(target)
        val debt = Reducer.totalDebtCents(st, target)
        val toPay = minOf(acc.freeCents, debt)
        val leftover = acc.freeCents - toPay
        val realPayout = Reducer.countryToRealCentsFloor(leftover, effectiveRate)
        ConfirmDialog(
            title = t(lang, "¿Liquidar cuenta de ${m?.name ?: shortId(target)}?", "Liquidar conta de ${m?.name ?: shortId(target)}?"),
            message = t(
                lang,
                "Es definitivo. Con su saldo libre (${fmtMoney(acc.freeCents, st.currency)}) se cobran hasta ${fmtMoney(toPay, st.currency)} de deuda; el resto de la deuda se perdona. Si sobra saldo (${fmtMoney(leftover, st.currency)}), se pagan ${fmtMoney(realPayout, "real")} en moneda real a la tasa vigente y la cuenta queda liquidada sin acceso como menor.",
                "É definitivo. Com seu saldo livre (${fmtMoney(acc.freeCents, st.currency)}) cobram-se até ${fmtMoney(toPay, st.currency)} de dívida; o resto da dívida é perdoado. Se sobrar saldo (${fmtMoney(leftover, st.currency)}), pagam-se ${fmtMoney(realPayout, "real")} em moeda real pela taxa vigente e a conta fica liquidada sem acesso como menor."
            ),
            lang = lang,
            onDismiss = { settleTarget = null },
            onConfirm = {
                settleTarget = null
                repo.proposeChange(
                    type = "minor.settle",
                    payload = jsonObj("minorId" to target),
                    title = t(lang, "Liquidar cuenta de ${m?.name ?: shortId(target)}", "Liquidar conta de ${m?.name ?: shortId(target)}"),
                    impacts = listOf(
                        t(
                            lang,
                            "Cobra ${fmtMoney(toPay, st.currency)} de deuda con su saldo libre y suma ese monto al presupuesto disponible (${fmtMoney(st.budgetAvailableCents, st.currency)} → ${fmtMoney(st.budgetAvailableCents + toPay, st.currency)}). Perdona el resto de la deuda: ${fmtMoney((debt - toPay).coerceAtLeast(0L), st.currency)}.",
                            "Cobra ${fmtMoney(toPay, st.currency)} de dívida com o saldo livre e soma esse valor ao orçamento disponível (${fmtMoney(st.budgetAvailableCents, st.currency)} → ${fmtMoney(st.budgetAvailableCents + toPay, st.currency)}). Perdoa o resto da dívida: ${fmtMoney((debt - toPay).coerceAtLeast(0L), st.currency)}."
                        ),
                        t(
                            lang,
                            "Paga ${fmtMoney(realPayout, "real")} en moneda real (saldo sobrante ${fmtMoney(leftover, st.currency)} a la tasa ${fmtPpm(effectiveRate)}): caja real ${fmtMoney(st.cajaCents, st.currency)} → ${fmtMoney(st.cajaCents - realPayout, st.currency)}. Exige caja suficiente, cobertura ≥ 100% y sin pagos/transferencias pendientes.",
                            "Paga ${fmtMoney(realPayout, "real")} em moeda real (saldo restante ${fmtMoney(leftover, st.currency)} pela taxa ${fmtPpm(effectiveRate)}): caixa real ${fmtMoney(st.cajaCents, st.currency)} → ${fmtMoney(st.cajaCents - realPayout, st.currency)}. Exige caixa suficiente, cobertura ≥ 100% e sem pagamentos/transferências pendentes."
                        ),
                        t(lang, "La cuenta queda marcada como liquidada al cumplir 18 y es irreversible. Requiere tu PIN.", "A conta fica marcada como liquidada ao completar 18 e é irreversível. Requer seu PIN.")
                    ),
                    confirmLabel = t(lang, "Liquidar cuenta", "Liquidar conta")
                )
            }
        )
    }
}


private fun paymentFieldTypeLabel(lang: String, type: String): String = when (type) {
    PaymentFieldType.PHOTO -> t(lang, "Foto", "Foto")
    PaymentFieldType.NUMBER -> t(lang, "Número", "Número")
    PaymentFieldType.MULTILINE -> t(lang, "Texto largo", "Texto longo")
    else -> t(lang, "Texto", "Texto")
}

private fun methodPayload(m: PaymentMethod): JsonObject = buildJsonObject {
    put("name", m.name.trim())
    put("active", m.active)
    put("requireAnyField", m.requireAnyField)
    put("fields", buildJsonArray {
        m.fields.forEach { f ->
            add(buildJsonObject {
                put("key", f.key)
                put("label", f.label.trim())
                put("type", f.type)
                put("required", f.required)
            })
        }
    })
}

@Composable
private fun BankMethodsScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    var editorOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(PaymentMethod("", true, emptyList(), true)) }
    var localError by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = editorOpen) { editorOpen = false; localError = null }

    if (!editorOpen) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                SubScreenHeader(
                    BankSection.METHODS.icon,
                    t(lang, "Métodos de pago", "Métodos de pagamento"),
                    lang,
                    onBack = onBack,
                    subtitle = t(lang, "Formularios que el menor llena al pedir un pago.", "Formulários que o menor preenche ao pedir um pagamento.")
                )
            }
            item {
                NoticeTip(
                    t(
                        lang,
                        "El Banco define aquí cada método (Pix, transferencia, efectivo…) y los campos de su formulario. El menor solo ve los métodos activos. La foto que adjunte el menor es temporal y solo la ve el Banco al pagar; se borra al resolver el pago.",
                        "O Banco define aqui cada método (Pix, transferência, dinheiro…) e os campos do seu formulário. O menor só vê os métodos ativos. A foto anexada pelo menor é temporária e só o Banco vê ao pagar; é apagada ao resolver o pagamento."
                    )
                )
            }
            item {
                PrimaryButton(
                    text = t(lang, "Nuevo método de pago", "Novo método de pagamento"),
                    onClick = {
                        editing = PaymentMethod("", true, listOf(PaymentField("field_1", "", PaymentFieldType.TEXT, false)), true)
                        localError = null
                        editorOpen = true
                    }
                )
            }
            val missingBuiltins = defaultPaymentMethods().filter { dm -> st.paymentMethods.none { it.name.equals(dm.name, ignoreCase = true) } }
            if (missingBuiltins.isNotEmpty()) {
                item {
                    SecondaryButton(
                        text = t(lang, "Agregar métodos integrados: " + missingBuiltins.joinToString(", ") { it.name }, "Adicionar métodos integrados: " + missingBuiltins.joinToString(", ") { it.name }),
                        onClick = {
                            repo.proposeChange(
                                type = "payment.method.seed",
                                payload = jsonObj(),
                                title = t(lang, "Agregar métodos de pago integrados", "Adicionar métodos de pagamento integrados"),
                                impacts = listOf(
                                    t(lang, "Se agregan los métodos integrados que falten: " + missingBuiltins.joinToString(", ") { it.name } + ".", "São adicionados os métodos integrados que faltam: " + missingBuiltins.joinToString(", ") { it.name } + "."),
                                    t(lang, "Pago Móvil y Transferencia bancaria piden el monto real según la tasa; Pix pide código o foto del QR.", "Pago Móvil e Transferência bancária pedem o valor real conforme a taxa; Pix pede código ou foto do QR."),
                                    t(lang, "No sobrescribe métodos existentes. Requiere tu PIN.", "Não sobrescreve métodos existentes. Requer seu PIN.")
                                ),
                                confirmLabel = t(lang, "Agregar métodos", "Adicionar métodos")
                            )
                        }
                    )
                }
            }
            if (st.paymentMethods.isEmpty()) {
                item { EmptyState(lang, "No hay métodos de pago configurados.", "Não há métodos de pagamento configurados.") }
            }
            items(st.paymentMethods, key = { it.name }) { method ->
                val fields = method.formFields()
                SectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(method.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        StatusPill(
                            if (method.active) t(lang, "Activo", "Ativo") else t(lang, "Inactivo", "Inativo"),
                            if (method.active) Tone.SUCCESS else Tone.NEUTRAL
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        fields.joinToString(" · ") { "${it.label}${if (it.required) "*" else ""} (${paymentFieldTypeLabel(lang, it.type)})" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (method.requiresAnyValue() || fields.any { it.key == "pix_code" } && fields.any { it.key == "pix_qr" }) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            t(lang, "Validación: el menor debe llenar al menos un dato" + if (fields.any { it.key == "pix_code" } && fields.any { it.key == "pix_qr" }) " (Pix: código o foto)." else ".", "Validação: o menor deve preencher ao menos um dado" + if (fields.any { it.key == "pix_code" } && fields.any { it.key == "pix_qr" }) " (Pix: código ou foto)." else "."),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                editing = method.copy(fields = method.formFields())
                                localError = null
                                editorOpen = true
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text(t(lang, "Editar", "Editar")) }
                        OutlinedButton(
                            onClick = {
                                val toggled = method.copy(active = !method.active, fields = method.formFields())
                                repo.proposeChange(
                                    type = "payment.method.save",
                                    payload = methodPayload(toggled),
                                    title = if (toggled.active) t(lang, "Activar método ${method.name}", "Ativar método ${method.name}") else t(lang, "Desactivar método ${method.name}", "Desativar método ${method.name}"),
                                    impacts = listOf(
                                        t(lang, "El método ${method.name} pasa a ${if (toggled.active) "activo" else "inactivo"}.", "O método ${method.name} passa a ${if (toggled.active) "ativo" else "inativo"}."),
                                        t(lang, "Los pagos ya pedidos no cambian; solo afecta nuevas solicitudes.", "Os pagamentos já pedidos não mudam; só afeta novas solicitações."),
                                        t(lang, "Requiere tu PIN.", "Requer seu PIN.")
                                    ),
                                    confirmLabel = if (toggled.active) t(lang, "Activar", "Ativar") else t(lang, "Desactivar", "Desativar")
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text(if (method.active) t(lang, "Desactivar", "Desativar") else t(lang, "Activar", "Ativar")) }
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = {
                            repo.proposeChange(
                                type = "payment.method.delete",
                                payload = jsonObj("name" to method.name),
                                title = t(lang, "Eliminar método ${method.name}", "Eliminar método ${method.name}"),
                                impacts = listOf(
                                    t(lang, "El método ${method.name} desaparece para nuevas solicitudes.", "O método ${method.name} desaparece para novas solicitações."),
                                    t(lang, "Los pagos anteriores conservan su historial y sus datos.", "Os pagamentos anteriores mantêm seu histórico e seus dados."),
                                    t(lang, "Requiere tu PIN.", "Requer seu PIN.")
                                ),
                                confirmLabel = t(lang, "Eliminar método", "Eliminar método")
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(t(lang, "Eliminar método", "Eliminar método")) }
                }
            }
        }
        return
    }

    val newMethod = editing.name.isBlank()
    var name by remember(editing) { mutableStateOf(editing.name) }
    var active by remember(editing) { mutableStateOf(editing.active) }
    var requireAny by remember(editing) { mutableStateOf(editing.requireAnyField) }
    var fields by remember(editing) { mutableStateOf(editing.fields.ifEmpty { listOf(PaymentField("field_1", "", PaymentFieldType.TEXT, false)) }) }
    var nextKey by remember(editing) { mutableStateOf(fields.size + 1) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                BankSection.METHODS.icon,
                if (newMethod) t(lang, "Nuevo método de pago", "Novo método de pagamento") else t(lang, "Editar ${editing.name}", "Editar ${editing.name}"),
                lang,
                onBack = { editorOpen = false; localError = null },
                subtitle = t(lang, "Define los campos que llenará el menor al pedir el pago.", "Defina os campos que o menor preencherá ao pedir o pagamento.")
            )
        }
        item {
            SectionCard(title = t(lang, "Método", "Método")) {
                Field(t(lang, "Nombre (ej. Pix, Transferencia, Efectivo)", "Nome (ex. Pix, Transferência, Dinheiro)"), name, { if (it.length <= 40) name = it; localError = null })
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = active, onClick = { active = !active }, label = { Text(t(lang, "Activo", "Ativo")) })
                    FilterChip(selected = requireAny, onClick = { requireAny = !requireAny }, label = { Text(t(lang, "Exigir algún dato", "Exigir algum dado")) })
                }
            }
        }
        items(fields.size, key = { idx -> fields[idx].key + "-" + idx }) { idx ->
            val f = fields[idx]
            SectionCard(title = t(lang, "Campo ${idx + 1}", "Campo ${idx + 1}")) {
                Field(t(lang, "Etiqueta visible", "Rótulo visível"), f.label, { v ->
                    fields = fields.toMutableList().also { it[idx] = f.copy(label = v.take(60)) }
                    localError = null
                })
                Text(t(lang, "Tipo de campo", "Tipo de campo"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipPicker(
                    options = PaymentFieldType.ALL.map { it to paymentFieldTypeLabel(lang, it) },
                    selected = f.type,
                    onSelect = { type ->
                        if (type == PaymentFieldType.PHOTO && fields.any { it.key != f.key && it.type == PaymentFieldType.PHOTO }) {
                            localError = "too_many_photo_fields"
                        } else {
                            fields = fields.toMutableList().also { it[idx] = f.copy(type = type) }
                            localError = null
                        }
                    }
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = f.required, onClick = { fields = fields.toMutableList().also { it[idx] = f.copy(required = !f.required) } }, label = { Text(t(lang, "Obligatorio", "Obrigatório")) })
                    if (fields.size > 1) {
                        OutlinedButton(onClick = {
                            fields = fields.toMutableList().also { it.removeAt(idx) }
                            localError = null
                        }) { Text(t(lang, "Quitar campo", "Remover campo")) }
                    }
                }
            }
        }
        item {
            OutlinedButton(
                onClick = {
                    if (fields.size < 10) {
                        var key = "field_$nextKey"
                        while (fields.any { it.key == key }) { nextKey++; key = "field_$nextKey" }
                        nextKey++
                        fields = fields + PaymentField(key, "", PaymentFieldType.TEXT, false)
                    }
                },
                enabled = fields.size < 10,
                modifier = Modifier.fillMaxWidth()
            ) { Text(t(lang, "Agregar campo", "Adicionar campo")) }
        }
        if (localError != null) item { ErrorLine(errorText(lang, localError!!)) }
        item {
            PrimaryButton(
                text = t(lang, "Guardar método con PIN", "Salvar método com PIN"),
                onClick = {
                    localError = null
                    val cleanName = name.trim()
                    when {
                        cleanName.isBlank() -> localError = "invalid_name"
                        fields.isEmpty() -> localError = "missing_payment_fields"
                        fields.any { it.label.isBlank() } -> localError = "invalid_payment_field"
                        fields.count { it.type == PaymentFieldType.PHOTO } > 1 -> localError = "too_many_photo_fields"
                        else -> {
                            val method = PaymentMethod(
                                name = editing.name.ifBlank { cleanName },
                                active = active,
                                fields = fields.map { it.copy(label = it.label.trim()) },
                                requireAnyField = requireAny
                            )
                            val after = if (newMethod) st.paymentMethods + method else st.paymentMethods.map { if (it.name == editing.name) method else it }
                            repo.proposeChange(
                                type = "payment.method.save",
                                payload = methodPayload(method),
                                title = if (newMethod) t(lang, "Crear método ${method.name}", "Criar método ${method.name}") else t(lang, "Actualizar método ${method.name}", "Atualizar método ${method.name}"),
                                impacts = listOf(
                                    t(lang, "Método ${method.name}: ${if (method.active) "activo" else "inactivo"}, ${method.fields.size} campo(s).", "Método ${method.name}: ${if (method.active) "ativo" else "inativo"}, ${method.fields.size} campo(s)."),
                                    t(lang, "Campos: " + method.fields.joinToString(", ") { "${it.label}${if (it.required) "*" else ""}" }, "Campos: " + method.fields.joinToString(", ") { "${it.label}${if (it.required) "*" else ""}" }),
                                    t(lang, "Los menores verán este formulario al pedir un pago con este método. La foto es temporal y solo la ve el Banco.", "Os menores verão este formulário ao pedir um pagamento com este método. A foto é temporária e só o Banco vê."),
                                    t(lang, "Queda firmado en el Historial y requiere tu PIN.", "Fica assinado no Histórico e requer seu PIN.")
                                ),
                                confirmLabel = t(lang, "Guardar método", "Salvar método")
                            )
                            editorOpen = false
                        }
                    }
                }
            )
        }
        item {
            SecondaryButton(
                text = t(lang, "Cancelar", "Cancelar"),
                onClick = { editorOpen = false; localError = null }
            )
        }
    }
}
