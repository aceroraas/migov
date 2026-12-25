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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
fun HomeScreen(ui: UiState, lang: String) {
    val st = ui.state ?: return
    val me = st.members.firstOrNull { it.deviceId == ui.identity?.deviceId }
    val meId = me?.deviceId ?: ""
    val role = me?.role ?: Roles.OBSERVER
    val now = System.currentTimeMillis()
    val rate = Reducer.effectiveRatePpm(st, now)
    val coverage = Reducer.coveragePercent(st, rate)
    val coverageText = if (coverage == null) "—" else String.format(Locale.US, "%.2f%%", coverage)
    val month = Reducer.monthKey(now, st.timezone)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Avatar(me?.name ?: "?", me?.avatar.orEmpty(), size = 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        t(lang, "Hola, ${me?.name ?: ""}", "Olá, ${me?.name ?: ""}"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${st.name} · ${roleName(lang, role)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (role == Roles.MINOR) {
            val acc = st.accounts[me?.deviceId] ?: Account(me?.deviceId ?: "")
            val debt = Reducer.totalDebtCents(st, me?.deviceId ?: "")
            val blocking = Reducer.hasBlockingFine(st, me?.deviceId ?: "")
            item {
                BalanceHero(
                    label = t(lang, "Mi saldo libre", "Meu saldo livre"),
                    value = fmtMoney(acc.freeCents, st.currency),
                    note = t(lang, "Reservado para pagos en curso: ", "Reservado para pagamentos em andamento: ") + fmtMoney(acc.reservedCents, st.currency),
                    emphasize = true
                )
            }
            if (me?.settled == true) {
                item {
                    NoticeTip(t(lang, "Tu cuenta fue liquidada al cumplir la mayoría de edad.", "Sua conta foi liquidada ao completar a maioridade."))
                }
            } else if (blocking) {
                item {
                    NoticeTip(t(lang, "Tienes una multa pendiente o en apelación: pagos y transferencias están en pausa.", "Você tem uma multa pendente ou em recurso: pagamentos e transferências estão em pausa."))
                }
            }
            item {
                SectionCard(title = t(lang, "Resumen", "Resumo")) {
                    InfoRow(t(lang, "Deuda por multas", "Dívida por multas"), fmtMoney(debt, st.currency), emphasize = debt > 0)
                    InfoRow(t(lang, "Estado", "Estado"), if (blocking) t(lang, "Con multa pendiente", "Com multa pendente") else t(lang, "Al día", "Em dia"))
                    if (me?.username?.isNotBlank() == true) {
                        InfoRow(t(lang, "Usuario", "Usuário"), me.username)
                    }
                }
            }
        } else {
            val heroLabel = when (role) {
                Roles.GOVERNMENT -> t(lang, "Presupuesto disponible", "Orçamento disponível")
                Roles.BANK -> t(lang, "Caja real", "Caixa real")
                else -> t(lang, "Caja real del país", "Caixa real do país")
            }
            val heroValue = when (role) {
                Roles.GOVERNMENT -> fmtMoney(st.budgetAvailableCents, st.currency)
                else -> fmtMoney(st.cajaCents, st.currency)
            }
            item {
                BalanceHero(
                    label = heroLabel,
                    value = heroValue,
                    note = if (role == Roles.BANK) {
                        t(lang, "Cobertura de obligaciones: ", "Cobertura das obrigações: ") + coverageText
                    } else {
                        t(lang, "Presupuesto comprometido: ", "Orçamento comprometido: ") + fmtMoney(st.budgetCommittedCents, st.currency)
                    },
                    emphasize = true
                )
            }
            if (role == Roles.BANK) {
                val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
                val totalFree = minors.sumOf { (st.accounts[it.deviceId] ?: Account(it.deviceId)).freeCents }
                val totalReserved = minors.sumOf { (st.accounts[it.deviceId] ?: Account(it.deviceId)).reservedCents }
                item {
                    SectionCard(title = t(lang, "Saldos de menores", "Saldos dos menores")) {
                        InfoRow(t(lang, "Total libre", "Total livre"), fmtMoney(totalFree, st.currency))
                        InfoRow(t(lang, "Total reservado", "Total reservado"), fmtMoney(totalReserved, st.currency))
                        Spacer(Modifier.height(4.dp))
                        if (minors.isEmpty()) {
                            Text(t(lang, "No hay menores activos.", "Não há menores ativos."), style = MaterialTheme.typography.bodySmall)
                        }
                        minors.forEach { m ->
                            val acc = st.accounts[m.deviceId] ?: Account(m.deviceId)
                            val debt = Reducer.totalDebtCents(st, m.deviceId)
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Avatar(m.name, m.avatar, size = 34.dp)
                                Spacer(Modifier.width(10.dp))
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
                        }
                    }
                }
            }
            item {
                SectionCard(title = t(lang, "Datos del país", "Dados do país")) {
                    InfoRow(t(lang, "Tasa vigente", "Taxa vigente"), "${fmtPpm(rate)} ${st.currency} / 1 real")
                    st.pendingRate?.let { pr ->
                        InfoRow(
                            t(lang, "Tasa anunciada", "Taxa anunciada"),
                            "${fmtPpm(pr.ratePpm)} · " + t(lang, "vigente ", "válida ") + fmtTime(pr.effectiveAt)
                        )
                    }
                    InfoRow(t(lang, "Impuesto", "Imposto"), fmtPctBps(st.taxBps))
                    InfoRow(t(lang, "Manutención base", "Manutenção base"), fmtPctBps(st.maintenanceBps))
                    InfoRow(
                        t(lang, "Inflación", "Inflação"),
                        fmtPctBps(st.inflationBps) + if (st.inflationReason.isNotBlank()) " · ${st.inflationReason}" else ""
                    )
                    InfoRow(
                        t(lang, "Presupuesto de $month", "Orçamento de $month"),
                        if (st.approvedMonth == month) t(lang, "Aprobado", "Aprovado") else t(lang, "Sin aprobar", "Não aprovado"),
                        emphasize = st.approvedMonth != month
                    )
                    InfoRow(t(lang, "Presupuesto disponible", "Orçamento disponível"), fmtMoney(st.budgetAvailableCents, st.currency))
                    InfoRow(t(lang, "Presupuesto comprometido", "Orçamento comprometido"), fmtMoney(st.budgetCommittedCents, st.currency))
                    if (role != Roles.BANK) {
                        InfoRow(t(lang, "Caja real", "Caixa real"), fmtMoney(st.cajaCents, st.currency))
                        InfoRow(t(lang, "Cobertura", "Cobertura"), coverageText)
                    }
                }
            }
            item {
                NoticeTip(
                    if (role == Roles.OBSERVER) {
                        t(
                            lang,
                            "Como Observador solo ves totales del país (caja real y presupuesto) y puedes auditar miembros e historial en modo lectura. No operas trabajos, multas, pagos ni transferencias.",
                            "Como Observador você só vê totais do país (caixa real e orçamento) e pode auditar membros e histórico em modo leitura. Não opera trabalhos, multas, pagamentos nem transferências."
                        )
                    } else {
                        t(
                            lang,
                            "Presupuesto: el Banco registra el dinero real (caja IN) y se convierte al presupuesto disponible del mes; Gobierno solo aprueba el plan (no mueve dinero). Lo no gastado arrastra al mes siguiente. El día 1 el Banco cierra el mes anterior automáticamente.",
                            "Orçamento: o Banco registra o dinheiro real (caixa IN) e ele é convertido no orçamento disponível do mês; Governo só aprova o plano (não move dinheiro). O que não for gasto passa para o mês seguinte. No dia 1 o Banco fecha o mês anterior automaticamente."
                        )
                    }
                )
            }
        }

        if (role != Roles.OBSERVER) item {
            SectionCard(
                title = if (role == Roles.MINOR) {
                    t(lang, "Mis últimos movimientos", "Meus últimos movimentos")
                } else {
                    t(lang, "Últimos movimientos", "Últimos movimentos")
                }
            ) {
                val recent = (if (role == Roles.MINOR) Reducer.minorMovements(st, meId) else st.ledger)
                    .takeLast(6).reversed()
                if (recent.isEmpty()) {
                    EmptyState(lang, "Sin movimientos todavía.", "Sem movimentos ainda.")
                } else {
                    recent.forEach { e ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(e.description, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            Text(
                                fmtTime(e.at) + (if (e.amountCents != 0L) " · ${fmtMoney(e.amountCents, e.currency.removePrefix("REAL:"))}" + if (e.currency.startsWith("REAL:")) " (" + t(lang, "real", "real") + ")" else "" else ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        val summaries = (if (role == Roles.MINOR) {
            st.monthlySummaries.filter { sum -> sum.perMinor.any { it.deviceId == meId } }
        } else {
            st.monthlySummaries
        }).takeLast(2).reversed()
        if (summaries.isNotEmpty()) {
            item {
                Text(
                    if (role == Roles.MINOR) t(lang, "Mis cierres mensuales", "Meus fechamentos mensais") else t(lang, "Cierres mensuales", "Fechamentos mensais"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp)
                )
            }
            items(summaries, key = { it.month }) { s ->
                val visiblePerMinor = if (role == Roles.MINOR) s.perMinor.filter { it.deviceId == meId } else s.perMinor
                SectionCard(title = "${s.month} · " + t(lang, "cerrado", "fechado") + " ${fmtTime(s.closedAt)}") {
                    if (role == Roles.OBSERVER) {
                        InfoRow(t(lang, "Bruto total", "Bruto total"), fmtMoney(s.perMinor.sumOf { it.grossCents }, st.currency))
                        InfoRow(t(lang, "Impuesto total", "Imposto total"), fmtMoney(s.perMinor.sumOf { it.taxCents }, st.currency))
                        InfoRow(t(lang, "Manutención total", "Manutenção total"), fmtMoney(s.perMinor.sumOf { it.maintenanceCents }, st.currency))
                    } else {
                        visiblePerMinor.forEach { m ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(m.name, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    t(lang, "Bruto ", "Bruto ") + fmtMoney(m.grossCents, st.currency) +
                                        " · " + t(lang, "impuesto ", "imposto ") + fmtMoney(m.taxCents, st.currency) +
                                        " · " + t(lang, "manutención ", "manutenção ") + fmtMoney(m.maintenanceCents, st.currency),
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Text(
                                    t(lang, "Neto acreditado ", "Líquido creditado ") + fmtMoney(m.freeCreditedCents, st.currency) +
                                        " · " + t(lang, "multas ", "multas ") + m.finesCreated +
                                        " · " + t(lang, "deuda ", "dívida ") + fmtMoney(m.debtAtCloseCents, st.currency) +
                                        " · " + t(lang, "retribución ", "retribuição ") + fmtMoney(m.retributionCents, st.currency),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (role != Roles.MINOR && s.retributionPaidCents > 0) {
                        InfoRow(t(lang, "Retribución pagada", "Retribuição paga"), fmtMoney(s.retributionPaidCents, st.currency))
                    }
                    if (role != Roles.MINOR) {
                        InfoRow(t(lang, "Presupuesto disponible al cierre", "Orçamento disponível no fechamento"), fmtMoney(s.budgetAvailableCents, st.currency))
                        InfoRow(t(lang, "Caja real al cierre", "Caixa real no fechamento"), fmtMoney(s.cajaCents, st.currency))
                    }
                }
            }
        }
    }
}
