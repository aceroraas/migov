package dev.raas.migov

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
        "Banco paga la nómina automáticamente al estar en línea cuando Gobierno confirma una entrega (también puedes pagarla a mano): descuenta impuesto y manutención (con ajustes) del bruto, acredita el neto al saldo libre del menor y libera el compromiso. La inflación vigente ajusta los pagos nuevos.",
        "Banco paga a folha automaticamente ao ficar online quando o Governo confirma uma entrega (você também pode pagar manualmente): desconta imposto e manutenção (com ajustes) do bruto, credita o líquido no saldo livre do menor e libera o compromisso. A inflação vigente ajusta os pagamentos novos."
    ),
    t(
        lang,
        "Cada acción pide confirmación con su impacto y las acciones clave (publicar, pagar nómina) piden tu PIN. Todo queda firmado en el Historial.",
        "Cada ação pede confirmação com seu impacto e as ações-chave (publicar, pagar folha) pedem seu PIN. Tudo fica assinado no Histórico."
    )
)

private fun instanceTone(status: String): Tone = when (status) {
    InstanceStatus.PAID, InstanceStatus.CONFIRMED -> Tone.SUCCESS
    InstanceStatus.ACCEPTED, InstanceStatus.COMPLETED -> Tone.PRIMARY
    InstanceStatus.REJECTED -> Tone.DANGER
    else -> Tone.NEUTRAL
}

private enum class JobsSection(val id: String, val icon: ImageVector) {
    PUBLISH("publish", Icons.Default.Build),
    ACTIVE("active", Icons.Default.Work),
    REVIEW("review", Icons.Default.Assignment),
    PAYROLL("payroll", Icons.Default.Payments),
    MINE("mine", Icons.Default.Work),
    OPEN("open", Icons.Default.Work),
    ALL("all", Icons.Default.Assignment),
    COMPLETED("completed", Icons.Default.CheckCircle)
}

private enum class JobFilter { ALL, REVIEW, PAYROLL, MINE, OPEN, COMPLETED }

private fun isJobExpired(job: Job, now: Long): Boolean = job.deadlineAt in 1..now

/** An active publication has at least one place available to take (or an assigned minor yet to finish). */
fun jobHasVacancies(job: Job): Boolean {
    if (!job.active || job.cancelled) return false
    return if (job.open) {
        job.instances.count { it.status != InstanceStatus.REJECTED } < job.plazas
    } else {
        val assignee = job.assigneeId ?: return false
        val done = job.instances.count { it.minorId == assignee && it.status != InstanceStatus.REJECTED }
        job.instances.none { it.minorId == assignee && it.status in listOf(InstanceStatus.ACCEPTED, InstanceStatus.CONFIRMED) } &&
            done < job.maxPerMinor.coerceAtLeast(1)
    }
}

/**
 * A job is historical/completed only when all real work is paid and the publication has no
 * remaining vacancies. Cancelled, expired or merely full-with-work-in-progress jobs are NOT
 * completed; they must never be mixed into the read-only completed history.
 */
private fun isJobHistorical(job: Job, now: Long): Boolean {
    if (!job.active || job.cancelled) return false
    val worked = job.instances.filter { it.status != InstanceStatus.REJECTED }
    if (worked.isEmpty() || worked.any { it.status != InstanceStatus.PAID }) return false
    return !jobHasVacancies(job)
}

/** Only jobs with no real work can be cancelled or deleted; worked/completed ones are read-only history. */
private fun canDiscardJob(job: Job, now: Long): Boolean =
    job.active && !job.cancelled && !isJobExpired(job, now) && job.instances.none { it.status != InstanceStatus.REJECTED }

@Composable
fun JobsScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    val isGov = me?.hasRole(Roles.GOVERNMENT) == true
    val isBank = me?.hasRole(Roles.BANK) == true
    val isMinor = me?.hasRole(Roles.MINOR) == true
    if (!Roles.canSeeModule(role, "jobs")) return
    val month = Reducer.monthKey(System.currentTimeMillis(), st.timezone)

    var sectionId by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    val availableSections = buildList {
        if (isGov) { add(JobsSection.PUBLISH); add(JobsSection.ACTIVE); add(JobsSection.REVIEW); add(JobsSection.ALL); add(JobsSection.COMPLETED) }
        if (isBank) { add(JobsSection.PAYROLL); if (JobsSection.ALL !in this) add(JobsSection.ALL); add(JobsSection.COMPLETED) }
        if (isMinor) { add(JobsSection.MINE); add(JobsSection.OPEN); add(JobsSection.COMPLETED) }
        if (isEmpty()) add(JobsSection.ALL)
    }
    val section = availableSections.firstOrNull { it.id == sectionId }
    BackHandler(enabled = section != null) { sectionId = null }

    if (section == null) {
        val jobs = st.jobs
        val now = System.currentTimeMillis()
        val activeCount = jobs.sumOf { j -> j.instances.count { it.status == InstanceStatus.ACCEPTED } }
        val reviewCount = jobs.count { j -> j.instances.any { it.status == InstanceStatus.COMPLETED } }
        val payrollCount = jobs.count { j -> j.instances.any { it.status == InstanceStatus.CONFIRMED } }
        val mineCount = jobs.count { j ->
            !isJobHistorical(j, now) && j.active && !j.cancelled && !isJobExpired(j, now) &&
                (j.instances.any { it.minorId == myId && it.status != InstanceStatus.REJECTED } || j.assigneeId == myId)
        }
        val openCount = jobs.count { it.open && !isJobHistorical(it, now) && !isJobExpired(it, now) && jobHasVacancies(it) }
        val completedCount = jobs.count { isJobHistorical(it, now) }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                ModuleHeader(Icons.Default.Build, t(lang, "Trabajos", "Trabalhos"), jobsSubtitle(lang, role), onHelp = { showGuide = true })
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
            item {
                if (isMinor) {
                    val nowMs = System.currentTimeMillis()
                    val activeStatuses = setOf(InstanceStatus.ACCEPTED, InstanceStatus.CONFIRMED)
                    val availableJobs = jobs.filter { job ->
                        val doneByMe = job.instances.count { it.minorId == myId && it.status != InstanceStatus.REJECTED }
                        val workingNow = job.instances.any { it.minorId == myId && it.status in activeStatuses }
                        job.active && !job.cancelled && !isJobExpired(job, nowMs) && !isJobHistorical(job, nowMs) &&
                            Reducer.minorCanSeeJob(job, nowMs, st.timezone) &&
                            !workingNow && doneByMe < job.maxPerMinor.coerceAtLeast(1) &&
                            jobHasVacancies(job) && (job.open || job.assigneeId == myId)
                    }
                    val totalAvailable = availableJobs.sumOf { job ->
                        if (job.open) {
                            val remaining = (job.plazas - job.instances.count { it.status != InstanceStatus.REJECTED }).coerceAtLeast(0)
                            job.baseCents * remaining
                        } else {
                            job.baseCents
                        }
                    }
                    SectionCard(title = t(lang, "Trabajos disponibles", "Trabalhos disponíveis")) {
                        InfoRow(t(lang, "Trabajos disponibles", "Trabalhos disponíveis"), availableJobs.size.toString(), emphasize = true)
                        InfoRow(t(lang, "Total por trabajos disponibles", "Total por trabalhos disponíveis"), fmtMoney(totalAvailable, st.currency), emphasize = true)
                    }
                } else {
                    SectionCard(title = t(lang, "Resumen de $month", "Resumo de $month")) {
                        InfoRow(t(lang, "Trabajos publicados", "Trabalhos publicados"), jobs.size.toString())
                        InfoRow(t(lang, "Presupuesto disponible", "Orçamento disponível"), fmtMoney(st.budgetAvailableCents, st.currency))
                        InfoRow(t(lang, "Presupuesto comprometido", "Orçamento comprometido"), fmtMoney(st.budgetCommittedCents, st.currency))
                    }
                }
            }
            item { Text(t(lang, "Secciones", "Seções"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, start = 4.dp)) }
            availableSections.forEach { sec ->
                item {
                    ActionRow(
                        icon = sec.icon,
                        title = jobsSectionTitle(lang, sec),
                        subtitle = if (sec == JobsSection.ACTIVE) {
                            if (activeCount == 0) t(lang, "Nadie está trabajando ahora", "Ninguém está trabalhando agora") else t(lang, "$activeCount trabajo(s) en curso por menor", "$activeCount trabalho(s) em andamento por menor")
                        } else jobsSectionSubtitle(lang, sec, reviewCount, payrollCount, mineCount, openCount, completedCount),
                        onClick = { sectionId = sec.id },
                        tone = when (sec) {
                            JobsSection.REVIEW, JobsSection.PAYROLL -> if ((if (sec == JobsSection.REVIEW) reviewCount else payrollCount) > 0) Tone.WARNING else Tone.PRIMARY
                            else -> Tone.PRIMARY
                        }
                    )
                }
            }
        }
    } else {
        val onBack = { sectionId = null }
        when (section) {
            JobsSection.PUBLISH -> JobPublishScreen(ui, repo, lang, onBack)
            JobsSection.ACTIVE -> ActiveJobsByMinorScreen(ui, lang, onBack)
            JobsSection.REVIEW -> JobsListScreen(ui, repo, lang, JobFilter.REVIEW, jobsSectionTitle(lang, JobsSection.REVIEW), jobsSectionSubtitle(lang, JobsSection.REVIEW, st.jobs.count { j -> j.instances.any { it.status == InstanceStatus.COMPLETED } }, 0, 0, 0), onBack)
            JobsSection.PAYROLL -> JobsListScreen(ui, repo, lang, JobFilter.PAYROLL, jobsSectionTitle(lang, JobsSection.PAYROLL), jobsSectionSubtitle(lang, JobsSection.PAYROLL, 0, st.jobs.count { j -> j.instances.any { it.status == InstanceStatus.CONFIRMED } }, 0, 0), onBack)
            JobsSection.MINE -> JobsListScreen(ui, repo, lang, JobFilter.MINE, jobsSectionTitle(lang, JobsSection.MINE), t(lang, "Tus trabajos activos o asignados.", "Seus trabalhos ativos ou atribuídos."), onBack)
            JobsSection.OPEN -> JobsListScreen(ui, repo, lang, JobFilter.OPEN, jobsSectionTitle(lang, JobsSection.OPEN), t(lang, "Trabajos abiertos con plazas disponibles.", "Trabalhos abertos com vagas disponíveis."), onBack)
            JobsSection.ALL -> JobsListScreen(ui, repo, lang, JobFilter.ALL, jobsSectionTitle(lang, JobsSection.ALL), t(lang, "Trabajos activos con vacantes disponibles.", "Trabalhos ativos com vagas disponíveis."), onBack)
            JobsSection.COMPLETED -> JobsListScreen(ui, repo, lang, JobFilter.COMPLETED, jobsSectionTitle(lang, JobsSection.COMPLETED), if (isMinor) t(lang, "Tus trabajos hechos y pagados; solo información.", "Seus trabalhos feitos e pagos; só informação.") else if (isGov) t(lang, "Trabajos hechos y pagados, con quién los hizo; solo información histórica.", "Trabalhos feitos e pagos, com quem os fez; só informação histórica.") else t(lang, "Trabajos hechos y pagados; solo información histórica.", "Trabalhos feitos e pagos; só informação histórica."), onBack)
        }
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

private fun jobsSubtitle(lang: String, role: String): String = when (role) {
    Roles.GOVERNMENT -> t(lang, "Publica tareas y confirma las entregas.", "Publique tarefas e confirme as entregas.")
    Roles.MINOR -> t(lang, "Acepta un trabajo, entrégalo y recibe tu pago.", "Aceite um trabalho, entregue e receba seu pagamento.")
    Roles.BANK -> t(lang, "Paga la nómina de los trabajos confirmados.", "Pague a folha dos trabalhos confirmados.")
    else -> t(lang, "Trabajos del país y su estado de entrega.", "Trabalhos do país e seu estado de entrega.")
}

private fun jobsSectionTitle(lang: String, section: JobsSection): String = when (section) {
    JobsSection.PUBLISH -> t(lang, "Publicar trabajo", "Publicar trabalho")
    JobsSection.ACTIVE -> t(lang, "Trabajos activos", "Trabalhos ativos")
    JobsSection.REVIEW -> t(lang, "Entregas por revisar", "Entregas para revisar")
    JobsSection.PAYROLL -> t(lang, "Nómina por pagar", "Folha para pagar")
    JobsSection.MINE -> t(lang, "Mis trabajos", "Meus trabalhos")
    JobsSection.OPEN -> t(lang, "Trabajos abiertos", "Trabalhos abertos")
    JobsSection.ALL -> t(lang, "Todos los trabajos", "Todos os trabalhos")
    JobsSection.COMPLETED -> t(lang, "Trabajos completados", "Trabalhos concluídos")
}

private fun jobsSectionSubtitle(lang: String, section: JobsSection, review: Int, payroll: Int, mine: Int, open: Int, completed: Int = 0): String = when (section) {
    JobsSection.PUBLISH -> t(lang, "Crear una tarea y comprometer su pago", "Criar uma tarefa e comprometer seu pagamento")
    JobsSection.ACTIVE -> t(lang, "Quién está trabajando en qué y desde cuándo", "Quem está trabalhando em quê e desde quando")
    JobsSection.REVIEW -> if (review == 0) t(lang, "Nada pendiente por confirmar", "Nada pendente para confirmar") else t(lang, "$review entrega(s) esperando revisión", "$review entrega(s) aguardando revisão")
    JobsSection.PAYROLL -> if (payroll == 0) t(lang, "Nada pendiente de pago", "Nada pendente de pagamento") else t(lang, "$payroll trabajo(s) listo(s) para pagar", "$payroll trabalho(s) pronto(s) para pagar")
    JobsSection.MINE -> t(lang, "$mine trabajo(s) tuyos o asignados", "$mine trabalho(s) seus ou atribuídos")
    JobsSection.OPEN -> t(lang, "$open trabajo(s) abierto(s)", "$open trabalho(s) aberto(s)")
    JobsSection.ALL -> t(lang, "Publicaciones activas con vacantes; los hechos van a Completados", "Publicações ativas com vagas; os feitos vão para Concluídos")
    JobsSection.COMPLETED -> if (completed == 0) t(lang, "Sin trabajos completados", "Sem trabalhos concluídos") else t(lang, "$completed trabajo(s) hechos y pagados (histórico)", "$completed trabalho(s) feitos e pagos (histórico)")
}

@Composable
private fun JobPublishScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val minors = st.members.filter { it.role == Roles.MINOR && it.active && !it.settled }
    val month = Reducer.monthKey(System.currentTimeMillis(), st.timezone)
    var title by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var baseText by remember { mutableStateOf("") }
    var plazasText by remember { mutableStateOf("1") }
    var open by remember { mutableStateOf(false) }
    var assigneeId by remember { mutableStateOf<String?>(null) }
    var payMode by remember { mutableStateOf("PAYROLL") }
    var payDay by remember { mutableStateOf(5) }
    var repeatWeekly by remember { mutableStateOf(false) }
    var repeatDays by remember { mutableStateOf(setOf<Int>()) }
    var maxPerMinorText by remember { mutableStateOf("1") }
    var localError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                JobsSection.PUBLISH.icon,
                t(lang, "Publicar trabajo", "Publicar trabalho"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Compromete el pago del trabajo con el presupuesto aprobado.", "Compromete o pagamento do trabalho com o orçamento aprovado.")
            )
        }
        item {
            NoticeTip(
                t(
                    lang,
                    "Presupuesto de $month: disponible ${fmtMoney(st.budgetAvailableCents, st.currency)} · comprometido ${fmtMoney(st.budgetCommittedCents, st.currency)}. Publicar exige el presupuesto aprobado y pide tu PIN.",
                    "Orçamento de $month: disponível ${fmtMoney(st.budgetAvailableCents, st.currency)} · comprometido ${fmtMoney(st.budgetCommittedCents, st.currency)}. Publicar exige orçamento aprovado e pede seu PIN."
                )
            )
        }
        item {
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
                Spacer(Modifier.height(8.dp))
                Text(t(lang, "Forma de pago", "Forma de pagamento"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                SegmentedToggle(
                    options = listOf("DIRECT" to t(lang, "Pago directo", "Pagamento direto"), "PAYROLL" to t(lang, "Nómina", "Folha")),
                    selected = payMode,
                    onSelect = { payMode = it; localError = null }
                )
                Text(
                    if (payMode == "DIRECT") t(lang, "Al aprobar la entrega, el pago se acredita de inmediato al menor.", "Ao aprovar a entrega, o pagamento é creditado na hora ao menor.")
                    else t(lang, "Al aprobar la entrega, la nómina queda programada para el día de pago elegido y se paga automáticamente.", "Ao aprovar a entrega, a folha fica programada para o dia de pagamento escolhido e é paga automaticamente."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (payMode == "PAYROLL") {
                    Spacer(Modifier.height(6.dp))
                    Text(t(lang, "Día de pago de la nómina", "Dia de pagamento da folha"), style = MaterialTheme.typography.labelMedium)
                    ChipPicker(
                        options = (1..7).map { it.toString() to weekdayShort(lang, it) },
                        selected = payDay.toString(),
                        onSelect = { payDay = it.toIntOrNull() ?: 5; localError = null }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = repeatWeekly,
                        onClick = { repeatWeekly = !repeatWeekly; localError = null },
                        label = { Text(t(lang, "Repetir durante la semana", "Repetir durante a semana")) }
                    )
                }
                if (repeatWeekly) {
                    Text(t(lang, "Días en que se repite (se crea una fecha automática para cada día desde hoy hasta fin de mes)", "Dias em que se repete (cria uma data automática para cada dia de hoje até fim do mês)"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..7).forEach { day ->
                            FilterChip(
                                selected = day in repeatDays,
                                onClick = {
                                    repeatDays = if (day in repeatDays) repeatDays - day else repeatDays + day
                                    localError = null
                                },
                                label = { Text(weekdayShort(lang, day)) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Field(t(lang, "Veces por día que un menor puede hacerlo", "Vezes por dia que um menor pode fazer"), maxPerMinorText, { maxPerMinorText = it.filter { c -> c.isDigit() }; localError = null }, numeric = true)
                if (repeatWeekly) {
                    val previewDates = if (repeatDays.isNotEmpty()) Reducer.recurringDates(System.currentTimeMillis(), repeatDays.toList(), st.timezone) else emptyList()
                    val previewBase = parseAmountCents(baseText) ?: 0L
                    val previewPlazas = if (open) (plazasText.toIntOrNull() ?: 0) else 1
                    val previewTotal = previewBase * (if (open) previewPlazas else 1).toLong() * previewDates.size.toLong()
                    Spacer(Modifier.height(6.dp))
                    SectionCard(title = t(lang, "Vista previa hasta fin de mes", "Prévia até fim do mês")) {
                        InfoRow(t(lang, "Trabajos a publicar (mismo pago)", "Trabalhos a publicar (mesmo pagamento)"), previewDates.size.toString(), emphasize = true)
                        InfoRow(t(lang, "Presupuesto que consume", "Orçamento que consome"), fmtMoney(previewTotal, st.currency), emphasize = true)
                        InfoRow(t(lang, "Disponible después", "Disponível depois"), fmtMoney(st.budgetAvailableCents - previewTotal, st.currency))
                        if (previewBase > 0 && previewTotal > st.budgetAvailableCents) {
                            Spacer(Modifier.height(4.dp))
                            ErrorLine(
                                t(
                                    lang,
                                    "No alcanza el presupuesto: faltan ${fmtMoney(previewTotal - st.budgetAvailableCents, st.currency)}. No se puede publicar más trabajo del que el dinero permite.",
                                    "O orçamento não basta: faltam ${fmtMoney(previewTotal - st.budgetAvailableCents, st.currency)}. Não se pode publicar mais trabalho do que o dinheiro permite."
                                )
                            )
                        }
                        if (previewDates.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(t(lang, "Fechas de cada trabajo:", "Datas de cada trabalho:"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            previewDates.forEach { date ->
                                Text("• $date", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (localError != null) ErrorLine(localError!!)
                Spacer(Modifier.height(8.dp))
                PrimaryButton(
                    text = t(lang, "Publicar trabajo", "Publicar trabalho"),
                    onClick = {
                        localError = null
                        val base = parseAmountCents(baseText)
                        val plazas = if (open) (plazasText.toIntOrNull() ?: 0) else 1
                        val target = assigneeId
                        val maxPerMinor = maxPerMinorText.toIntOrNull() ?: 0
                        val occurrenceCount = if (repeatWeekly && repeatDays.isNotEmpty()) {
                            Reducer.recurringDates(System.currentTimeMillis(), repeatDays.toList(), st.timezone).size
                        } else 1
                        val totalCommit = if (base != null) base * plazas.toLong() * occurrenceCount.toLong() else 0L
                        when {
                            title.isBlank() -> localError = t(lang, "Falta el título.", "Falta o título.")
                            base == null || base <= 0 -> localError = t(lang, "Pago base inválido.", "Pagamento base inválido.")
                            open && plazas < 1 -> localError = t(lang, "Plazas inválidas.", "Vagas inválidas.")
                            repeatWeekly && repeatDays.isEmpty() -> localError = t(lang, "Elige al menos un día de repetición.", "Escolha ao menos um dia de repetição.")
                            maxPerMinor < 1 || maxPerMinor > 1000 -> localError = t(lang, "Veces por día inválidas (1 a 1000).", "Vezes por dia inválidas (1 a 1000).")
                            !open && (target == null || minors.none { it.deviceId == target }) -> localError = t(lang, "Elige un menor asignado.", "Escolha um menor atribuído.")
                            totalCommit > st.budgetAvailableCents -> localError = t(
                                lang,
                                "Presupuesto insuficiente: se necesitan ${fmtMoney(totalCommit, st.currency)} y hay ${fmtMoney(st.budgetAvailableCents, st.currency)} disponibles. No se puede publicar más de lo que el dinero permite.",
                                "Orçamento insuficiente: são necessários ${fmtMoney(totalCommit, st.currency)} e há ${fmtMoney(st.budgetAvailableCents, st.currency)} disponíveis. Não se pode publicar mais do que o dinheiro permite."
                            )
                            else -> {
                                val commit = totalCommit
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
                                        "deadlineAt" to 0L,
                                        "payMode" to payMode,
                                        "payDay" to if (payMode == "PAYROLL") payDay else 0,
                                        "repeatDays" to kotlinx.serialization.json.buildJsonArray {
                                            repeatDays.sorted().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                                        },
                                        "maxPerMinor" to maxPerMinor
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
                                        t(lang, "Pago: " + (if (payMode == "DIRECT") "directo al aprobar" else "nómina el " + weekdayShort(lang, payDay)) + " · Veces por día por menor: $maxPerMinor" + if (repeatWeekly) " · Repite: " + repeatDays.sorted().joinToString(", ") { weekdayShort(lang, it) } + " (fechas automáticas)" else "", "Pagamento: " + (if (payMode == "DIRECT") "direto ao aprovar" else "folha na " + weekdayShort(lang, payDay)) + " · Vezes por dia por menor: $maxPerMinor" + if (repeatWeekly) " · Repete: " + repeatDays.sorted().joinToString(", ") { weekdayShort(lang, it) } + " (datas automáticas)" else ""),
                                        t(lang, "Requiere el plan de $month aprobado por Gobierno y tu PIN; publicar no mueve dinero por sí solo.", "Requer o plano de $month aprovado pelo Governo e seu PIN; publicar não move dinheiro sozinho."),
                                        t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                    ),
                                    confirmLabel = t(lang, "Publicar trabajo", "Publicar trabalho")
                                )
                                title = ""; desc = ""; baseText = ""; plazasText = "1"
                                assigneeId = null; open = false
                                payMode = "PAYROLL"; payDay = 5; repeatWeekly = false; repeatDays = emptySet(); maxPerMinorText = "1"
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun JobsListScreen(
    ui: UiState,
    repo: Repository,
    lang: String,
    filter: JobFilter,
    title: String,
    subtitle: String,
    onBack: () -> Unit
) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    val isGov = me?.hasRole(Roles.GOVERNMENT) == true
    val isBank = me?.hasRole(Roles.BANK) == true
    val isMinor = me?.hasRole(Roles.MINOR) == true
    val minorName = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    val month = Reducer.monthKey(System.currentTimeMillis(), st.timezone)
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }

    val now = System.currentTimeMillis()
    val completedJob = { job: Job -> isJobHistorical(job, now) }
    val isCompletedView = filter == JobFilter.COMPLETED
    val minorCanSeeJob = { job: Job ->
        !isMinor || (
            Reducer.minorCanSeeJob(job, now, st.timezone) &&
                (job.open || job.assigneeId == myId || job.instances.any { it.minorId == myId })
            )
    }
    val visibleJobs = st.jobs.reversed().filter { job ->
        if (job.cancelled) return@filter false
        val byFilter = when (filter) {
            // "Todos los trabajos" = active publications with vacancies only; worked history is separate.
            JobFilter.ALL -> job.active && !isJobExpired(job, now) && !completedJob(job) && jobHasVacancies(job)
            JobFilter.REVIEW -> job.active && job.instances.any { it.status == InstanceStatus.COMPLETED }
            JobFilter.PAYROLL -> job.active && job.instances.any { it.status == InstanceStatus.CONFIRMED }
            JobFilter.MINE -> job.active && !completedJob(job) &&
                (job.instances.any { it.minorId == myId && it.status != InstanceStatus.REJECTED } ||
                    (job.assigneeId == myId && !isJobExpired(job, now)))
            JobFilter.OPEN -> job.open && job.active && !isJobExpired(job, now) && !completedJob(job) && jobHasVacancies(job) &&
                (!isMinor || run {
                    val activeStatuses = setOf(InstanceStatus.ACCEPTED, InstanceStatus.CONFIRMED)
                    val doneByMe = job.instances.count { it.minorId == myId && it.status != InstanceStatus.REJECTED }
                    job.instances.none { it.minorId == myId && it.status in activeStatuses } &&
                        doneByMe < job.maxPerMinor.coerceAtLeast(1)
                })
            // Read-only historical list: only really completed and paid jobs, never cancelled ones.
            JobFilter.COMPLETED -> completedJob(job) &&
                (!isMinor || job.instances.any { it.minorId == myId && it.status == InstanceStatus.PAID })
        }
        byFilter && minorCanSeeJob(job)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.Build,
                title,
                lang,
                onBack = onBack,
                subtitle = subtitle
            )
        }
        if (localError != null) {
            item { ErrorLine(localError) }
        }
        if (visibleJobs.isEmpty()) {
            item {
                EmptyState(
                    lang,
                    when (filter) {
                        JobFilter.REVIEW -> "No hay entregas esperando confirmación."
                        JobFilter.PAYROLL -> "No hay trabajos confirmados esperando pago."
                        JobFilter.MINE -> "Todavía no tienes trabajos asignados ni aceptados."
                        JobFilter.OPEN -> "No hay trabajos abiertos con plazas."
                        JobFilter.COMPLETED -> if (isMinor) "Todavía no tienes trabajos completados." else "Todavía no hay trabajos completados."
                        else -> "No hay trabajos activos con vacantes."
                    },
                    when (filter) {
                        JobFilter.REVIEW -> "Não há entregas aguardando confirmação."
                        JobFilter.PAYROLL -> "Não há trabalhos confirmados aguardando pagamento."
                        JobFilter.MINE -> "Você ainda não tem trabalhos atribuídos nem aceitos."
                        JobFilter.OPEN -> "Não há trabalhos abertos com vagas."
                        JobFilter.COMPLETED -> if (isMinor) "Você ainda não tem trabalhos concluídos." else "Ainda não há trabalhos concluídos."
                        else -> "Não há trabalhos ativos com vagas."
                    }
                )
            }
        }
        items(visibleJobs, key = { it.id }) { job ->
            val myInstances = job.instances.filter { it.minorId == myId }
            // Privacy: only Government sees all participants. A minor only sees their own instances;
            // Bank only sees participants in the focused "Nómina por pagar" list (confirmed payroll).
            val visibleInstances = when {
                isMinor -> myInstances
                isGov -> job.instances
                isBank && filter == JobFilter.PAYROLL -> job.instances.filter { it.status == InstanceStatus.CONFIRMED }
                else -> emptyList()
            }
            val doneByMe = myInstances.count { it.status != InstanceStatus.REJECTED }
            val workingNow = myInstances.any { it.status in listOf(InstanceStatus.ACCEPTED, InstanceStatus.CONFIRMED) }
            val canAccept = !isCompletedView && isMinor && me?.settled != true && job.active && !job.cancelled &&
                !(job.deadlineAt > 0 && System.currentTimeMillis() > job.deadlineAt) &&
                !workingNow && doneByMe < job.maxPerMinor.coerceAtLeast(1) &&
                (if (job.open) {
                    job.instances.count { it.status != InstanceStatus.REJECTED } < job.plazas
                } else {
                    job.assigneeId == myId
                })
            val canDiscard = !isCompletedView && isGov && canDiscardJob(job, now)

            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        job.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    when {
                        isCompletedView -> StatusPill(t(lang, "Completado", "Concluído"), Tone.SUCCESS)
                        job.cancelled -> StatusPill(t(lang, "Cancelado", "Cancelado"), Tone.DANGER)
                        !job.active -> StatusPill(t(lang, "Inactivo", "Inativo"), Tone.NEUTRAL)
                    }
                }
                if (job.description.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(job.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(t(lang, "Pago base", "Pagamento base"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmtMoney(job.baseCents, st.currency), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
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
                        (if (job.repeatDays.isNotEmpty()) t(lang, "Fecha: ", "Data: ") else t(lang, "Límite: ", "Prazo: ")) + fmtTime(job.deadlineAt).take(10),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (job.payMode == "DIRECT") t(lang, "Pago directo al aprobar", "Pagamento direto ao aprovar")
                    else t(lang, "Nómina", "Folha") + if (job.payDay in 1..7) " · " + t(lang, "día de pago ", "dia de pagamento ") + weekdayShort(lang, job.payDay) else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (job.repeatDays.isNotEmpty()) {
                    Text(
                        t(lang, "Repite: ", "Repete: ") + job.repeatDays.sorted().joinToString(", ") { weekdayShort(lang, it) } + " · " + t(lang, "máx. ${job.maxPerMinor} vez/veces por día por menor", "máx. ${job.maxPerMinor} vez/vezes por dia por menor"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isGov && job.committedCents > 0) {
                    Text(t(lang, "Comprometido: ", "Comprometido: ") + fmtMoney(job.committedCents, st.currency), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (visibleInstances.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (isMinor) t(lang, "Mi entrega", "Minha entrega") else t(lang, "Entregas", "Entregas"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                visibleInstances.forEach { inst ->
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
                        if (inst.acceptedAt > 0) {
                            val endAt = when {
                                inst.completedAt > 0 -> inst.completedAt
                                inst.confirmedAt > 0 -> inst.confirmedAt
                                inst.issuedAt > 0 -> inst.issuedAt
                                else -> System.currentTimeMillis()
                            }
                            Text(
                                (if (inst.status == InstanceStatus.ACCEPTED) t(lang, "Tiempo trabajando: ", "Tempo trabalhando: ") else t(lang, "Tiempo total: ", "Tempo total: ")) + formatDuration(lang, endAt - inst.acceptedAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (inst.status == InstanceStatus.CONFIRMED) {
                            val payDate = if (inst.payAt > 0) fmtTime(inst.payAt).take(10) else ""
                            val approvedText = when {
                                job.payMode == "PAYROLL" && inst.payAt > System.currentTimeMillis() ->
                                    t(lang, "Trabajo aprobado por Gobierno · la nómina se paga el $payDate (automático).", "Trabalho aprovado pelo Governo · a folha é paga em $payDate (automático).")
                                job.payMode == "PAYROLL" ->
                                    t(lang, "Trabajo aprobado por Gobierno · nómina lista para pago automático.", "Trabalho aprovado pelo Governo · folha pronta para pagamento automático.")
                                else -> t(lang, "Trabajo aprobado por Gobierno.", "Trabalho aprovado pelo Governo.")
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(approvedText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                        }
                        if (inst.note.isNotBlank()) {
                            Text(t(lang, "Nota: ", "Nota: ") + inst.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            Text(t(lang, "Motivo: ", "Motivo: ") + inst.confirmReason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!isCompletedView && isMinor && inst.minorId == myId && inst.status == InstanceStatus.ACCEPTED) {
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
                                                t(lang, "Marcas tu entrega como completada" + if (note.isNotBlank()) " con la nota: $note" else " sin nota.", "Você marca sua entrega como concluída" + if (note.isNotBlank()) " com a nota: $note" else " sem nota."),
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
                        if (!isCompletedView && isGov && inst.status == InstanceStatus.COMPLETED) {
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
                                                    t(lang, "Entrega de «${job.title}» confirmada al $pct% del pago base (${fmtMoney(job.baseCents, st.currency)})." + if (reason.isNotBlank()) " Motivo: $reason" else "", "Entrega de «${job.title}» confirmada em $pct% do pagamento base (${fmtMoney(job.baseCents, st.currency)})." + if (reason.isNotBlank()) " Motivo: $reason" else ""),
                                                    if (job.payMode == "DIRECT") t(lang, "Pago directo: al confirmar se acredita el neto al saldo libre de $minor y se descuenta el bruto real de la caja; es inmediato.", "Pagamento direto: ao confirmar credita-se o líquido no saldo livre de $minor e desconta-se o bruto real do caixa; é imediato.")
                                                    else t(lang, "Nómina: queda aprobada y se paga automáticamente el " + (if (job.payDay in 1..7) weekdayShort(lang, job.payDay) else t(lang, "día de pago", "dia de pagamento")) + " (o antes si ya es ese día). El Banco la emite al estar en línea.", "Folha: fica aprovada e é paga automaticamente na " + (if (job.payDay in 1..7) weekdayShort(lang, job.payDay) else t(lang, "dia de pagamento", "dia de pagamento")) + " (ou antes se já for esse dia). O Banco a emite ao ficar online."),
                                                    t(lang, "El pago calculará impuesto ${fmtPctBps(job.captureTaxBps)} y manutención ${fmtPctBps(job.captureMaintenanceBps)} (más ajuste) con la inflación vigente al pagar.", "O pagamento calculará imposto ${fmtPctBps(job.captureTaxBps)} e manutenção ${fmtPctBps(job.captureMaintenanceBps)} (mais ajuste) com a inflação vigente ao pagar."),
                                                    t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                                ),
                                                confirmLabel = t(lang, "Confirmar entrega", "Confirmar entrega")
                                            )
                                        }
                                    }
                                }
                            )
                        }
                        if (!isCompletedView && isGov && (inst.status == InstanceStatus.COMPLETED || inst.status == InstanceStatus.ACCEPTED)) {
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
                                                t(lang, "La entrega de «${job.title}» se marca como rechazada" + if (reason.isNotBlank()) " · motivo: $reason" else ".", "A entrega de «${job.title}» é marcada como recusada" + if (reason.isNotBlank()) " · motivo: $reason" else "."),
                                                t(lang, "No se paga ni se mueve dinero; el menor puede volver a entregar si el trabajo sigue activo.", "Não se paga nem se move dinheiro; o menor pode entregar de novo se o trabalho continuar ativo."),
                                                t(lang, "Queda en el Historial.", "Fica no Histórico.")
                                            ),
                                            confirmLabel = t(lang, "Rechazar entrega", "Recusar entrega")
                                        )
                                    }
                                }
                            )
                        }
                        val payrollDue = inst.payAt <= 0L || inst.payAt <= System.currentTimeMillis()
                        if (!isCompletedView && isBank && inst.status == InstanceStatus.CONFIRMED && payrollDue) {
                            PrimaryButton(
                                text = t(lang, "Pagar nómina", "Pagar folha"),
                                onClick = {
                                    val minor = minorName(inst.minorId)
                                    repo.proposeChange(
                                        type = "payroll.issue",
                                        payload = jsonObj("jobId" to job.id, "instanceId" to inst.id),
                                        title = t(lang, "Pagar nómina a $minor", "Pagar folha a $minor"),
                                        impacts = listOf(
                                            t(lang, "Pagas la entrega confirmada de «${job.title}» (${inst.percent}% de ${fmtMoney(job.baseCents, st.currency)}), con la inflación vigente ${fmtPctBps(st.inflationBps)}.", "Você paga a entrega confirmada de «${job.title}» (${inst.percent}% de ${fmtMoney(job.baseCents, st.currency)}), com a inflação vigente ${fmtPctBps(st.inflationBps)}."),
                                            t(lang, "Se descuentan impuesto y manutención (con ajuste del menor) del bruto; el neto se acredita al saldo libre de $minor y el bruto sale del presupuesto disponible y de la caja real.", "Descontam-se imposto e manutenção (com ajuste do menor) do bruto; o líquido é creditado no saldo livre de $minor e o bruto sai do orçamento disponível e do caixa real."),
                                            t(lang, "Debe mantenerse la cobertura ≥ 100%; si no, se rechaza. Pide tu PIN.", "A cobertura deve continuar ≥ 100%; se não, é recusado. Pede seu PIN."),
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

                if (isMinor && canAccept) {
                    PrimaryButton(
                        text = t(lang, "Aceptar trabajo", "Aceitar trabalho"),
                        onClick = {
                            repo.proposeChange(
                                type = "job.accept",
                                payload = jsonObj("jobId" to job.id),
                                title = t(lang, "Aceptar trabajo «${job.title}»", "Aceitar trabalho «${job.title}»"),
                                impacts = listOf(
                                    t(lang, "Te asignas una plaza del trabajo «${job.title}» con pago base ${fmtMoney(job.baseCents, st.currency)}.", "Você assume uma vaga do trabalho «${job.title}» com pagamento base ${fmtMoney(job.baseCents, st.currency)}."),
                                    t(lang, "No mueve dinero ahora: podrás completar la entrega y cobrar cuando Gobierno la confirme (" + (if (job.payMode == "DIRECT") "pago directo al aprobar" else "nómina el " + (if (job.payDay in 1..7) weekdayShort(lang, job.payDay) else "día de pago")) + ").", "Não move dinheiro agora: você poderá concluir a entrega e receber quando o Governo confirmar (" + (if (job.payMode == "DIRECT") "pagamento direto ao aprovar" else "folha na " + (if (job.payDay in 1..7) weekdayShort(lang, job.payDay) else "dia de pagamento")) + ")."),
                                    t(lang, "Queda en el Historial.", "Fica no Histórico.")
                                ),
                                confirmLabel = t(lang, "Aceptar trabajo", "Aceitar trabalho")
                            )
                        },
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
                if (canDiscard) {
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
                                        t(lang, "El trabajo se cancela" + if (reason.isNotBlank()) " · motivo: $reason" else ".", "O trabalho é cancelado" + if (reason.isNotBlank()) " · motivo: $reason" else "."),
                                        t(lang, "Se libera el compromiso de ${fmtMoney(job.committedCents, st.currency)}: vuelve al presupuesto disponible y ya no se puede aceptar.", "O compromisso de ${fmtMoney(job.committedCents, st.currency)} é liberado: volta ao orçamento disponível e não se pode mais aceitar."),
                                        t(lang, "Un trabajo cancelado no es un trabajo completado y no pasa a Completados.", "Um trabalho cancelado não é um trabalho concluído e não vai para Concluídos.")
                                    ),
                                    confirmLabel = t(lang, "Cancelar trabajo", "Cancelar trabalho")
                                )
                            }
                        }
                    )
                    Spacer(Modifier.height(6.dp))
                    SecondaryButton(
                        text = t(lang, "Eliminar trabajo", "Excluir trabalho"),
                        onClick = {
                            repo.proposeChange(
                                type = "job.delete",
                                payload = jsonObj("jobId" to job.id),
                                title = t(lang, "Eliminar trabajo «${job.title}»", "Excluir trabalho «${job.title}»"),
                                impacts = listOf(
                                    t(lang, "El trabajo se elimina por completo de las listas.", "O trabalho é removido completamente das listas."),
                                    t(lang, "Se libera el compromiso de ${fmtMoney(job.committedCents, st.currency)}: vuelve al presupuesto disponible.", "O compromisso de ${fmtMoney(job.committedCents, st.currency)} é liberado: volta ao orçamento disponível."),
                                    t(lang, "No queda en Completados ni en el Historial.", "Não fica em Concluídos nem no Histórico.")
                                ),
                                confirmLabel = t(lang, "Eliminar trabajo", "Excluir trabalho")
                            )
                        }
                    )
                }
            }
        }
    }
    prompt?.let { spec -> InputDialog(spec = spec, lang = lang, onDismiss = { prompt = null }) }
}

@Composable
private fun ActiveJobsByMinorScreen(ui: UiState, lang: String, onBack: () -> Unit) {
    val st = ui.state ?: return
    val now = System.currentTimeMillis()
    val rows = st.members.filter { it.role == Roles.MINOR }.mapNotNull { m ->
        val active = st.jobs.flatMap { job ->
            job.instances.filter { it.minorId == m.deviceId && it.status == InstanceStatus.ACCEPTED }.map { job to it }
        }
        if (active.isEmpty()) null else m to active
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.Work,
                t(lang, "Trabajos activos", "Trabalhos ativos"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Por menor: quién está trabajando en qué y tiempo transcurrido.", "Por menor: quem está trabalhando em quê e tempo decorrido.")
            )
        }
        if (rows.isEmpty()) {
            item { EmptyState(lang, "Nadie está trabajando en un trabajo aceptado ahora.", "Ninguém está trabalhando em um trabalho aceito agora.") }
        }
        items(rows, key = { it.first.deviceId }) { (m, active) ->
            SectionCard(title = m.name) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(m.name, m.avatar, size = 38.dp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        t(lang, "${active.size} trabajo(s) en curso", "${active.size} trabalho(s) em andamento"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 10.dp)
                    )
                }
                active.forEach { (job, inst) ->
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(job.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            StatusPill(t(lang, "Trabajando", "Trabalhando"), Tone.PRIMARY)
                        }
                        Text(
                            t(lang, "Tiempo trabajando: ", "Tempo trabalhando: ") + formatDuration(lang, (now - inst.acceptedAt).coerceAtLeast(0)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (job.deadlineAt > 0) {
                            Text(
                                t(lang, "Entrega prevista: ", "Entrega prevista: ") + fmtTime(job.deadlineAt).take(10),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            if (job.payMode == "DIRECT") t(lang, "Pago directo al aprobar", "Pagamento direto ao aprovar")
                            else t(lang, "Nómina", "Folha") + if (job.payDay in 1..7) " · " + weekdayShort(lang, job.payDay) else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
