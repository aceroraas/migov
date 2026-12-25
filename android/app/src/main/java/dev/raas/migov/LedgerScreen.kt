package dev.raas.migov

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun ledgerTypeName(lang: String, type: String): String = when (type) {
    "job.publish" -> t(lang, "Trabajo publicado", "Trabalho publicado")
    "job.accept" -> t(lang, "Trabajo aceptado", "Trabalho aceito")
    "job.complete" -> t(lang, "Entrega completada", "Entrega concluída")
    "job.confirm" -> t(lang, "Entrega confirmada", "Entrega confirmada")
    "job.reject" -> t(lang, "Entrega rechazada", "Entrega recusada")
    "job.cancel" -> t(lang, "Trabajo cancelado", "Trabalho cancelado")
    "payroll.issue" -> t(lang, "Nómina pagada", "Folha paga")
    "fine.create" -> t(lang, "Multa emitida", "Multa emitida")
    "fine.accept" -> t(lang, "Multa aceptada", "Multa aceita")
    "fine.appeal" -> t(lang, "Apelación abierta", "Recurso aberto")
    "fine.appeal.resolve" -> t(lang, "Apelación resuelta", "Recurso resolvido")
    "fine.pay" -> t(lang, "Pago de multa", "Pagamento de multa")
    "fine.indulto" -> t(lang, "Indulto", "Indulto")
    "payment.request" -> t(lang, "Pago solicitado", "Pagamento solicitado")
    "payment.gov" -> t(lang, "Decisión de Gobierno", "Decisão do Governo")
    "payment.bank" -> t(lang, "Decisión de Banco", "Decisão do Banco")
    "payment.cancel" -> t(lang, "Pago cancelado", "Pagamento cancelado")
    "payment.settle" -> t(lang, "Pago liquidado", "Pagamento liquidado")
    "transfer.request" -> t(lang, "Transferencia solicitada", "Transferência solicitada")
    "transfer.execute" -> t(lang, "Transferencia ejecutada", "Transferência executada")
    "transfer.reject" -> t(lang, "Transferencia rechazada", "Transferência recusada")
    "rate.set" -> t(lang, "Tasa anunciada", "Taxa anunciada")
    "cash.move" -> t(lang, "Movimiento de caja", "Movimento de caixa")
    "month.close" -> t(lang, "Cierre mensual", "Fechamento mensal")
    "rules.set" -> t(lang, "Reglas actualizadas", "Regras atualizadas")
    "maintenance.adjust" -> t(lang, "Ajuste de manutención", "Ajuste de manutenção")
    "inflation.set", "inflation.clear" -> t(lang, "Inflación actualizada", "Inflação atualizada")
    "budget.approve" -> t(lang, "Presupuesto aprobado", "Orçamento aprovado")
    "retribution.set" -> t(lang, "Retribución actualizada", "Retribuição atualizada")
    "minor.settle" -> t(lang, "Cuenta liquidada", "Conta liquidada")
    "member.added" -> t(lang, "Miembro agregado", "Membro adicionado")
    "member.role.set" -> t(lang, "Rol de miembro cambiado", "Papel de membro alterado")
    "member.update" -> t(lang, "Ficha de miembro editada", "Ficha de membro editada")
    "member.recover" -> t(lang, "Cuenta recuperada en otro dispositivo", "Conta recuperada em outro aparelho")
    "member.recover.request" -> t(lang, "Solicitud de recuperación", "Solicitação de recuperação")
    "country.init" -> t(lang, "País creado", "País criado")
    else -> type
}

private fun fmtDate(ms: Long): String = try {
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))
} catch (_: Exception) {
    "—"
}

private fun fmtClock(ms: Long): String = try {
    SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
} catch (_: Exception) {
    ""
}

@Composable
fun LedgerScreen(ui: UiState, lang: String) {
    val st = ui.state ?: return
    val me = st.members.firstOrNull { it.deviceId == ui.identity?.deviceId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    if (!Roles.canSeeModule(role, "ledger")) return
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    val entries = remember(st.ledger) { st.ledger.takeLast(300).reversed() }
    val grouped = remember(entries) { entries.groupBy { fmtDate(it.at) } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(
                Icons.AutoMirrored.Filled.List,
                t(lang, "Libro", "Livro"),
                t(lang, "Historial de todo lo que pasa en el país.", "Histórico de tudo o que acontece no país.")
            )
        }
        if (entries.isEmpty()) {
            item { EmptyState(lang, "Sin movimientos todavía.", "Sem movimentos ainda.") }
        }
        grouped.forEach { (date, list) ->
            item(key = "date-$date") {
                Text(
                    date,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                )
            }
            items(list, key = { it.id }) { e ->
                SectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                ledgerTypeName(lang, e.type),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                e.description,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.padding(top = 2.dp))
                            Text(
                                fmtClock(e.at) + " · " + nameOf(e.actorId) + if (e.refId.isNotBlank()) " · ${shortId(e.refId)}" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (e.amountCents != 0L) {
                            Spacer(Modifier.width(10.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    fmtMoney(e.amountCents, e.currency.removePrefix("REAL:")),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                if (e.currency.startsWith("REAL:")) {
                                    Text(
                                        t(lang, "real", "real"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
