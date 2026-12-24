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
import androidx.compose.material.icons.filled.Build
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

private fun instanceTone(status: String): Tone = when (status) {
    InstanceStatus.PAID, InstanceStatus.CONFIRMED -> Tone.SUCCESS
    InstanceStatus.ACCEPTED, InstanceStatus.COMPLETED -> Tone.PRIMARY
    InstanceStatus.REJECTED -> Tone.DANGER
    else -> Tone.NEUTRAL
}

@Composable
fun JobsScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId }
    val role = me?.role ?: Roles.OBSERVER
    val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
    val minorName = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    val month = Reducer.monthKey(System.currentTimeMillis(), st.timezone)

    var showPublish by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var baseText by remember { mutableStateOf("") }
    var plazasText by remember { mutableStateOf("1") }
    var open by remember { mutableStateOf(false) }
    var assigneeId by remember { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }

    val subtitle = when (role) {
        Roles.GOVERNMENT -> t(lang, "Publica tareas y confirma las entregas.", "Publique tarefas e confirme as entregas.")
        Roles.MINOR -> t(lang, "Acepta un trabajo, entrégalo y recibe tu pago.", "Aceite um trabalho, entregue e receba seu pagamento.")
        Roles.BANK -> t(lang, "Paga la nómina de los trabajos confirmados.", "Pague a folha dos trabalhos confirmados.")
        else -> t(lang, "Trabajos del país y su estado de entrega.", "Trabalhos do país e seu estado de entrega.")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(Icons.Default.Build, t(lang, "Trabajos", "Trabalhos"), subtitle)
        }
        if (localError != null) {
            item { ErrorLine(localError) }
        }

        if (role == Roles.GOVERNMENT) {
            item {
                if (!showPublish) {
                    PrimaryButton(
                        text = t(lang, "Publicar trabajo", "Publicar trabalho"),
                        onClick = { showPublish = true; localError = null }
                    )
                } else {
                    SectionCard(title = t(lang, "Nuevo trabajo", "Novo trabalho")) {
                        Field(t(lang, "Título", "Título"), title, { title = it; localError = null })
                        Field(t(lang, "Descripción", "Descrição"), desc, { desc = it; localError = null }, singleLine = false)
                        Field(t(lang, "Pago base (${st.currency})", "Pagamento base (${st.currency})"), baseText, { baseText = it; localError = null }, numeric = true)
                        Text(t(lang, "¿Quién puede tomarlo?", "Quem pode pegar?"), style = MaterialTheme.typography.labelMedium)
                        SegmentedToggle(
                            options = listOf("assigned" to t(lang, "Asignado", "Atribuído"), "open" to t(lang, "Abierto", "Aberto")),
                            selected = if (open) "open" else "assigned",
                            onSelect = { open = it == "open"; localError = null }
                        )
                        Spacer(Modifier.height(8.dp))
                        if (!open) {
                            Text(t(lang, "Menor asignado", "Menor atribuído"), style = MaterialTheme.typography.labelMedium)
                            if (minors.isEmpty()) {
                                Text(t(lang, "No hay menores activos.", "Não há menores ativos."), style = MaterialTheme.typography.bodySmall)
                            } else {
                                ChipPicker(
                                    options = minors.map { it.deviceId to it.name },
                                    selected = assigneeId,
                                    onSelect = { assigneeId = it; localError = null }
                                )
                            }
                        } else {
                            Field(t(lang, "Plazas", "Vagas"), plazasText, { plazasText = it; localError = null }, numeric = true)
                        }
                        Spacer(Modifier.height(6.dp))
                        PrimaryButton(
                            text = t(lang, "Publicar trabajo", "Publicar trabalho"),
                            onClick = {
                                localError = null
                                val base = parseAmountCents(baseText)
                                val plazas = if (open) (plazasText.toIntOrNull() ?: 0) else 1
                                val target = assigneeId
                                when {
                                    title.isBlank() -> localError = t(lang, "Falta el título.", "Falta o título.")
                                    base == null || base <= 0 -> localError = t(lang, "Pago base inválido.", "Pagamento base inválido.")
                                    open && plazas < 1 -> localError = t(lang, "Plazas inválidas.", "Vagas inválidas.")
                                    !open && (target == null || minors.none { it.deviceId == target }) -> localError = t(lang, "Elige un menor asignado.", "Escolha um menor atribuído.")
                                    else -> {
                                        repo.sendEvent(
                                            "job.publish",
                                            jsonObj(
                                                "id" to newEventId(),
                                                "title" to title.trim(),
                                                "description" to desc.trim(),
                                                "baseCents" to base,
                                                "open" to open,
                                                "assigneeId" to if (open) null else target,
                                                "plazas" to plazas,
                                                "deadlineAt" to 0L
                                            )
                                        )
                                        title = ""; desc = ""; baseText = ""; plazasText = "1"
                                        assigneeId = null; open = false; showPublish = false
                                    }
                                }
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Cancelar", "Cancelar"),
                            onClick = { showPublish = false; localError = null }
                        )
                    }
                }
            }
            item {
                NoticeTip(
                    t(
                        lang,
                        "Presupuesto de $month: disponible ${fmtMoney(st.budgetAvailableCents, st.currency)} · comprometido ${fmtMoney(st.budgetCommittedCents, st.currency)}. Publicar exige el presupuesto aprobado.",
                        "Orçamento de $month: disponível ${fmtMoney(st.budgetAvailableCents, st.currency)} · comprometido ${fmtMoney(st.budgetCommittedCents, st.currency)}. Publicar exige orçamento aprovado."
                    )
                )
            }
        }

        if (st.jobs.isEmpty()) {
            item {
                EmptyState(
                    lang,
                    if (role == Roles.GOVERNMENT) "Todavía no publicaste trabajos." else "No hay trabajos publicados.",
                    if (role == Roles.GOVERNMENT) "Você ainda não publicou trabalhos." else "Não há trabalhos publicados."
                )
            }
        }

        items(st.jobs.reversed(), key = { it.id }) { job ->
            val activeInstanceStatuses = setOf(InstanceStatus.ACCEPTED, InstanceStatus.COMPLETED, InstanceStatus.CONFIRMED)
            val myInstances = job.instances.filter { it.minorId == myId }
            val canAccept = role == Roles.MINOR && me?.settled != true && job.active && !job.cancelled &&
                !(job.deadlineAt > 0 && System.currentTimeMillis() > job.deadlineAt) &&
                (if (job.open) {
                    job.instances.count { it.status != InstanceStatus.REJECTED } < job.plazas &&
                        myInstances.none { it.status in activeInstanceStatuses }
                } else {
                    job.assigneeId == myId && myInstances.none { it.status != InstanceStatus.REJECTED }
                })
            val canCancel = role == Roles.GOVERNMENT && job.active && !job.cancelled &&
                job.instances.none { it.status in activeInstanceStatuses }

            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        job.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    if (job.cancelled) {
                        StatusPill(t(lang, "Cancelado", "Cancelado"), Tone.DANGER)
                    } else if (!job.active) {
                        StatusPill(t(lang, "Inactivo", "Inativo"), Tone.NEUTRAL)
                    }
                }
                if (job.description.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        job.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            t(lang, "Pago base", "Pagamento base"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            fmtMoney(job.baseCents, st.currency),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        if (job.open) {
                            t(lang, "Abierto · ${job.instances.count { it.status != InstanceStatus.REJECTED }}/${job.plazas} plazas", "Aberto · ${job.instances.count { it.status != InstanceStatus.REJECTED }}/${job.plazas} vagas")
                        } else {
                            t(lang, "Asignado a ", "Atribuído a ") + minorName(job.assigneeId ?: "")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(start = 12.dp)
                    )
                }
                if (job.deadlineAt > 0) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t(lang, "Límite: ", "Prazo: ") + fmtTime(job.deadlineAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (role == Roles.GOVERNMENT && job.committedCents > 0) {
                    Text(
                        t(lang, "Comprometido: ", "Comprometido: ") + fmtMoney(job.committedCents, st.currency),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (job.instances.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        t(lang, "Entregas", "Entregas"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                job.instances.forEach { inst ->
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                minorName(inst.minorId) + if (inst.percent > 0) " · ${inst.percent}%" else "",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(statusName(lang, inst.status), instanceTone(inst.status))
                        }
                        if (inst.note.isNotBlank()) {
                            Text(
                                t(lang, "Nota: ", "Nota: ") + inst.note,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (inst.status == InstanceStatus.PAID) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                t(lang, "Bruto ", "Bruto ") + fmtMoney(inst.grossCents, st.currency) +
                                    " · " + t(lang, "impuesto ", "imposto ") + fmtMoney(inst.taxCents, st.currency) +
                                    " · " + t(lang, "manutención ", "manutenção ") + fmtMoney(inst.maintenanceCents, st.currency),
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                t(lang, "Libre ", "Livre ") + fmtMoney(inst.freeCents, st.currency) +
                                    " · " + t(lang, "inflación ", "inflação ") + fmtPctBps(inst.inflationBps) +
                                    " · " + t(lang, "impuesto ", "imposto ") + fmtPctBps(inst.taxBps) +
                                    " · " + t(lang, "manutención ", "manutenção ") + fmtPctBps(inst.maintenanceBps),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (inst.status == InstanceStatus.REJECTED && inst.confirmReason.isNotBlank()) {
                            Text(
                                t(lang, "Motivo: ", "Motivo: ") + inst.confirmReason,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (role == Roles.MINOR && inst.minorId == myId && inst.status == InstanceStatus.ACCEPTED) {
                            PrimaryButton(
                                text = t(lang, "Completar entrega", "Concluir entrega"),
                                onClick = {
                                    prompt = PromptSpec(
                                        title = t(lang, "Completar entrega", "Concluir entrega"),
                                        fields = listOf(t(lang, "Nota de entrega", "Nota de entrega") to ""),
                                        confirmLabel = t(lang, "Marcar completado", "Marcar concluído")
                                    ) { vals ->
                                        prompt = null
                                        repo.sendEvent("job.complete", jsonObj("jobId" to job.id, "instanceId" to inst.id, "note" to vals.getOrElse(0) { "" }))
                                    }
                                },
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        if (role == Roles.GOVERNMENT && inst.status == InstanceStatus.COMPLETED) {
                            Spacer(Modifier.height(6.dp))
                            PrimaryButton(
                                text = t(lang, "Confirmar entrega", "Confirmar entrega"),
                                onClick = {
                                    prompt = PromptSpec(
                                        title = t(lang, "Confirmar entrega", "Confirmar entrega"),
                                        fields = listOf(
                                            t(lang, "Porcentaje (1-100)", "Percentual (1-100)") to "100",
                                            t(lang, "Motivo", "Motivo") to ""
                                        ),
                                        confirmLabel = t(lang, "Confirmar", "Confirmar")
                                    ) { vals ->
                                        prompt = null
                                        val pct = vals.getOrNull(0)?.trim()?.toIntOrNull()
                                        if (pct == null || pct !in 1..100) {
                                            localError = errorText(lang, "invalid_percent")
                                        } else {
                                            localError = null
                                            repo.sendEvent(
                                                "job.confirm",
                                                jsonObj("jobId" to job.id, "instanceId" to inst.id, "percent" to pct, "reason" to vals.getOrElse(1) { "" }.trim())
                                            )
                                        }
                                    }
                                }
                            )
                        }
                        if (role == Roles.GOVERNMENT && (inst.status == InstanceStatus.COMPLETED || inst.status == InstanceStatus.ACCEPTED)) {
                            Spacer(Modifier.height(4.dp))
                            SecondaryButton(
                                text = t(lang, "Rechazar entrega", "Recusar entrega"),
                                onClick = {
                                    prompt = PromptSpec(
                                        title = t(lang, "Rechazar entrega", "Recusar entrega"),
                                        fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                        confirmLabel = t(lang, "Rechazar", "Recusar")
                                    ) { vals ->
                                        prompt = null
                                        repo.sendEvent(
                                            "job.reject",
                                            jsonObj("jobId" to job.id, "instanceId" to inst.id, "reason" to vals.getOrElse(0) { "" }.trim())
                                        )
                                    }
                                }
                            )
                        }
                        if (role == Roles.BANK && inst.status == InstanceStatus.CONFIRMED) {
                            PrimaryButton(
                                text = t(lang, "Pagar nómina", "Pagar folha"),
                                onClick = { repo.sendEvent("payroll.issue", jsonObj("jobId" to job.id, "instanceId" to inst.id)) },
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                }

                if (role == Roles.MINOR && canAccept) {
                    PrimaryButton(
                        text = t(lang, "Aceptar trabajo", "Aceitar trabalho"),
                        onClick = { repo.sendEvent("job.accept", jsonObj("jobId" to job.id)) },
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
                if (canCancel) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar trabajo", "Cancelar trabalho"),
                        onClick = {
                            prompt = PromptSpec(
                                title = t(lang, "Cancelar trabajo", "Cancelar trabalho"),
                                fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                confirmLabel = t(lang, "Cancelar trabajo", "Cancelar trabalho")
                            ) { vals ->
                                prompt = null
                                repo.sendEvent("job.cancel", jsonObj("jobId" to job.id, "reason" to vals.getOrElse(0) { "" }.trim()))
                            }
                        }
                    )
                }
            }
        }
    }
    prompt?.let { spec ->
        InputDialog(spec = spec, lang = lang, onDismiss = { prompt = null })
    }
}
