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

private fun jobsGuide(lang: String): List<String> = listOf(
    t(
        lang,
        "Gobierno publica trabajos solo con el presupuesto del mes aprobado. Al publicar se compromete el pago base (abierto: pago × plazas) y ese monto sale del disponible y pasa a comprometido.",
        "Governo publica trabalhos só com o orçamento do mês aprovado. Ao publicar, o pagamento base é comprometido (aberto: pagamento × vagas) e esse valor sai do disponível e vai para comprometido."
    ),
    t(
        lang,
        "El menor acepta (si está asignado o abierto con plazas), completa la entrega con una nota y Gobierno confirma o rechaza el porcentaje. Al confirmar se libera el compromiso y se calcula el neto.",
        "O menor aceita (se atribuído ou aberto com vagas), conclui a entrega com uma nota e Governo confirma ou recusa o percentual. Ao confirmar, o compromisso é liberado e o líquido é calculado."
    ),
    t(
        lang,
        "Banco paga la nómina: descuenta impuesto y manutención (con ajustes) del bruto, acredita el neto al saldo libre del menor y saca el bruto de la caja real y del presupuesto. La inflación vigente ajusta los pagos nuevos.",
        "Banco paga a folha: desconta imposto e manutenção (com ajustes) do bruto, credita o líquido no saldo livre do menor e retira o bruto do caixa real e do orçamento. A inflação vigente ajusta os pagamentos novos."
    ),
    t(
        lang,
        "Cada acción pide confirmación con su impacto (o tu política local de aprobación). Todo queda firmado en el Historial.",
        "Cada ação pede confirmação com seu impacto (ou sua política local de aprovação). Tudo fica assinado no Histórico."
    )
)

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
    val me = st.members.firstOrNull { it.deviceId == myId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    if (!Roles.canSeeModule(role, "jobs")) return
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
    var showGuide by remember { mutableStateOf(false) }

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
            ModuleHeader(Icons.Default.Build, t(lang, "Trabajos", "Trabalhos"), subtitle, onHelp = { showGuide = true })
        }
        item {
            FirstTimeGuide(
                title = t(lang, "Cómo funcionan los trabajos", "Como funcionam os trabalhos"),
                lines = jobsGuide(lang).take(3),
                lang = lang,
                seen = "jobs" in ui.data.seenGuides,
                onSeen = { repo.markGuideSeen("jobs") }
            )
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
                                        val commit = base * plazas.toLong()
                                        val targetName = st.members.firstOrNull { it.deviceId == target }?.name ?: shortId(target ?: "")
                                        repo.proposeChange(
                                            type = "job.publish",
                                            payload = jsonObj(
                                                "id" to newEventId(),
                                                "title" to title.trim(),
                                                "description" to desc.trim(),
                                                "baseCents" to base,
                                                "open" to open,
                                                "assigneeId" to if (open) null else target,
                                                "plazas" to plazas,
                                                "deadlineAt" to 0L
                                            ),
                                            title = t(lang, "Publicar trabajo «${title.trim()}»", "Publicar trabalho «${title.trim()}»"),
                                            impacts = listOf(
                                                t(
                                                    lang,
                                                    "Pago base ${fmtMoney(base, st.currency)} · " + (if (open) t(lang, "abierto, $plazas plaza(s)", "aberto, $plazas vaga(s)") else t(lang, "asignado a $targetName", "atribuído a $targetName")),
                                                    "Pagamento base ${fmtMoney(base, st.currency)} · " + (if (open) t(lang, "aberto, $plazas vaga(s)", "aberto, $plazas vaga(s)") else t(lang, "atribuído a $targetName", "atribuído a $targetName"))
                                                ),
                                                t(
                                                    lang,
                                                    "Compromete ${fmtMoney(commit, st.currency)}: disponible ${fmtMoney(st.budgetAvailableCents, st.currency)} → ${fmtMoney(st.budgetAvailableCents - commit, st.currency)}; comprometido ${fmtMoney(st.budgetCommittedCents, st.currency)} → ${fmtMoney(st.budgetCommittedCents + commit, st.currency)}.",
                                                    "Compromete ${fmtMoney(commit, st.currency)}: disponível ${fmtMoney(st.budgetAvailableCents, st.currency)} → ${fmtMoney(st.budgetAvailableCents - commit, st.currency)}; comprometido ${fmtMoney(st.budgetCommittedCents, st.currency)} → ${fmtMoney(st.budgetCommittedCents + commit, st.currency)}."
                                                ),
                                                t(
                                                    lang,
                                                    "Requiere el plan de $month aprobado por Gobierno; el trabajo no mueve dinero por sí solo.",
                                                    "Requer o plano de $month aprovado por Governo; o trabalho não move dinheiro sozinho."
                                                ),
                                                t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                            ),
                                            confirmLabel = t(lang, "Publicar trabajo", "Publicar trabalho")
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
                                        val note = vals.getOrElse(0) { "" }.trim()
                                        repo.proposeChange(
                                            type = "job.complete",
                                            payload = jsonObj("jobId" to job.id, "instanceId" to inst.id, "note" to note),
                                            title = t(lang, "Completar entrega de «${job.title}»", "Concluir entrega de «${job.title}»"),
                                            impacts = listOf(
                                                t(
                                                    lang,
                                                    "Marcas tu entrega como completada" + if (note.isNotBlank()) " con la nota: $note" else " sin nota.",
                                                    "Você marca sua entrega como concluída" + if (note.isNotBlank()) " com a nota: $note" else " sem nota."
                                                ),
                                                t(lang, "Gobierno la revisará y confirmará el porcentaje; todavía no se paga ni se mueve dinero.", "Governo vai revisar e confirmar o percentual; ainda não se paga nem se move dinheiro."),
                                                t(lang, "Queda en el Historial.", "Fica no Histórico.")
                                            ),
                                            confirmLabel = t(lang, "Marcar completado", "Marcar concluído")
                                        )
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
                                            val reason = vals.getOrElse(1) { "" }.trim()
                                            val minor = minorName(inst.minorId)
                                            repo.proposeChange(
                                                type = "job.confirm",
                                                payload = jsonObj("jobId" to job.id, "instanceId" to inst.id, "percent" to pct, "reason" to reason),
                                                title = t(lang, "Confirmar entrega de $minor", "Confirmar entrega de $minor"),
                                                impacts = listOf(
                                                    t(
                                                        lang,
                                                        "Entrega de «${job.title}» confirmada al $pct% del pago base (${fmtMoney(job.baseCents, st.currency)})." + if (reason.isNotBlank()) " Motivo: $reason" else "",
                                                        "Entrega de «${job.title}» confirmada em $pct% do pagamento base (${fmtMoney(job.baseCents, st.currency)})." + if (reason.isNotBlank()) " Motivo: $reason" else ""
                                                    ),
                                                    t(
                                                        lang,
                                                        "Se libera el compromiso del trabajo y queda listo para que Banco pague la nómina. Confirmar no paga todavía.",
                                                        "O compromisso do trabalho é liberado e fica pronto para o Banco pagar a folha. Confirmar ainda não paga."
                                                    ),
                                                    t(
                                                        lang,
                                                        "El pago calculará impuesto ${fmtPctBps(job.captureTaxBps)} y manutención ${fmtPctBps(job.captureMaintenanceBps)} (más ajuste) con la inflación vigente al pagar.",
                                                        "O pagamento calculará imposto ${fmtPctBps(job.captureTaxBps)} e manutenção ${fmtPctBps(job.captureMaintenanceBps)} (mais ajuste) com a inflação vigente ao pagar."
                                                    ),
                                                    t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                                ),
                                                confirmLabel = t(lang, "Confirmar entrega", "Confirmar entrega")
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
                                        val reason = vals.getOrElse(0) { "" }.trim()
                                        repo.proposeChange(
                                            type = "job.reject",
                                            payload = jsonObj("jobId" to job.id, "instanceId" to inst.id, "reason" to reason),
                                            title = t(lang, "Rechazar entrega de ${minorName(inst.minorId)}", "Recusar entrega de ${minorName(inst.minorId)}"),
                                            impacts = listOf(
                                                t(
                                                    lang,
                                                    "La entrega de «${job.title}» se marca como rechazada" + if (reason.isNotBlank()) " · motivo: $reason" else ".",
                                                    "A entrega de «${job.title}» é marcada como recusada" + if (reason.isNotBlank()) " · motivo: $reason" else "."
                                                ),
                                                t(lang, "No se paga ni se mueve dinero; el menor puede volver a entregar si el trabajo sigue activo.", "Não se paga nem se move dinheiro; o menor pode entregar de novo se o trabalho continuar ativo."),
                                                t(lang, "Queda en el Historial.", "Fica no Histórico.")
                                            ),
                                            confirmLabel = t(lang, "Rechazar entrega", "Recusar entrega")
                                        )
                                    }
                                }
                            )
                        }
                        if (role == Roles.BANK && inst.status == InstanceStatus.CONFIRMED) {
                            PrimaryButton(
                                text = t(lang, "Pagar nómina", "Pagar folha"),
                                onClick = {
                                    val minor = minorName(inst.minorId)
                                    repo.proposeChange(
                                        type = "payroll.issue",
                                        payload = jsonObj("jobId" to job.id, "instanceId" to inst.id),
                                        title = t(lang, "Pagar nómina a $minor", "Pagar folha a $minor"),
                                        impacts = listOf(
                                            t(
                                                lang,
                                                "Pagas la entrega confirmada de «${job.title}» (${inst.percent}% de ${fmtMoney(job.baseCents, st.currency)}), con la inflación vigente ${fmtPctBps(st.inflationBps)}.",
                                                "Você paga a entrega confirmada de «${job.title}» (${inst.percent}% de ${fmtMoney(job.baseCents, st.currency)}), com a inflação vigente ${fmtPctBps(st.inflationBps)}."
                                            ),
                                            t(
                                                lang,
                                                "Se descuentan impuesto y manutención (con ajuste del menor) del bruto; el neto se acredita al saldo libre de $minor y el bruto sale del presupuesto disponible y de la caja real.",
                                                "Descontam-se imposto e manutenção (com ajuste do menor) do bruto; o líquido é creditado no saldo livre de $minor e o bruto sai do orçamento disponível e do caixa real."
                                            ),
                                            t(lang, "Debe mantenerse la cobertura ≥ 100%; si no, se rechaza.", "A cobertura deve continuar ≥ 100%; se não, é recusado."),
                                            t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                        ),
                                        confirmLabel = t(lang, "Pagar nómina", "Pagar folha")
                                    )
                                },
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                }

                if (role == Roles.MINOR && canAccept) {
                    PrimaryButton(
                        text = t(lang, "Aceptar trabajo", "Aceitar trabalho"),
                        onClick = {
                            repo.proposeChange(
                                type = "job.accept",
                                payload = jsonObj("jobId" to job.id),
                                title = t(lang, "Aceptar trabajo «${job.title}»", "Aceitar trabalho «${job.title}»"),
                                impacts = listOf(
                                    t(lang, "Te asignas una plaza del trabajo «${job.title}» con pago base ${fmtMoney(job.baseCents, st.currency)}.", "Você assume uma vaga do trabalho «${job.title}» com pagamento base ${fmtMoney(job.baseCents, st.currency)}."),
                                    t(lang, "No mueve dinero ahora: podrás completar la entrega y cobrar cuando Gobierno la confirme y Banco pague.", "Não move dinheiro agora: você poderá concluir a entrega e receber quando Governo confirmar e Banco pagar."),
                                    t(lang, "Queda en el Historial.", "Fica no Histórico.")
                                ),
                                confirmLabel = t(lang, "Aceptar trabajo", "Aceitar trabalho")
                            )
                        },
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
                                val reason = vals.getOrElse(0) { "" }.trim()
                                repo.proposeChange(
                                    type = "job.cancel",
                                    payload = jsonObj("jobId" to job.id, "reason" to reason),
                                    title = t(lang, "Cancelar trabajo «${job.title}»", "Cancelar trabalho «${job.title}»"),
                                    impacts = listOf(
                                        t(
                                            lang,
                                            "El trabajo se cancela" + if (reason.isNotBlank()) " · motivo: $reason" else "." ,
                                            "O trabalho é cancelado" + if (reason.isNotBlank()) " · motivo: $reason" else "."
                                        ),
                                        t(
                                            lang,
                                            "Se libera el compromiso de ${fmtMoney(job.committedCents, st.currency)}: vuelve al presupuesto disponible y ya no se puede aceptar.",
                                            "O compromisso de ${fmtMoney(job.committedCents, st.currency)} é liberado: volta ao orçamento disponível e não se pode mais aceitar."
                                        ),
                                        t(lang, "No afecta entregas ya pagadas. Queda en el Historial.", "Não afeta entregas já pagas. Fica no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Cancelar trabajo", "Cancelar trabalho")
                                )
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
    if (showGuide) {
        GuideDialog(
            title = t(lang, "Guía de trabajos", "Guia de trabalhos"),
            lines = jobsGuide(lang),
            lang = lang,
            onDismiss = { showGuide = false }
        )
    }
}
