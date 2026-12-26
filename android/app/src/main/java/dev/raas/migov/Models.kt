package dev.raas.migov

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

object Roles {
    const val GOVERNMENT = "GOVERNMENT"
    const val BANK = "BANK"
    const val OBSERVER = "OBSERVER"
    const val MINOR = "MINOR"

    /** Hard role rule: roles that may author each event type (null = not a state event). */
    fun rolesForEvent(type: String): Set<String>? = when (type) {
        "country.create", "state.sync" -> setOf(GOVERNMENT, BANK)
        "member.added", "member.recover" -> setOf(GOVERNMENT, BANK)
        "member.role.set", "member.update", "member.delete" -> setOf(GOVERNMENT)
        "member.avatar" -> setOf(GOVERNMENT, BANK, MINOR)
        "rules.set", "maintenance.adjust", "inflation.set", "inflation.clear",
        "retribution.set", "budget.approve" -> setOf(GOVERNMENT)
        "job.publish", "job.confirm", "job.reject", "job.cancel", "job.delete",
        "fine.create", "fine.appeal.resolve", "fine.indulto", "payment.gov" -> setOf(GOVERNMENT)
        "job.accept", "job.complete", "fine.accept", "fine.appeal", "fine.pay",
        "payment.request", "payment.cancel", "transfer.request" -> setOf(MINOR)
        "payroll.issue", "payment.bank", "payment.settle",
        "payment.method.save", "payment.method.delete", "payment.method.seed",
        "transfer.execute", "transfer.reject",
        "rate.set", "cash.move", "month.close", "minor.settle" -> setOf(BANK)
        "app.update.approve", "app.update.cancel" -> setOf(GOVERNMENT)
        "app.update.status" -> setOf(GOVERNMENT, BANK, MINOR)
        else -> null
    }

    fun canCreateEvent(role: String, type: String): Boolean =
        rolesForEvent(type)?.contains(role) == true

    // Single source of navigation modules. Screens still re-check canSeeModule on open.
    // BANK: Saldos (home), Caja (bank, with pending payments), Nómina (jobs), Transferencias (transfers)
    // plus device settings. No fines, members, payments, ledger or government modules.
    fun modulesFor(role: String): List<String> = when (role) {
        GOVERNMENT -> listOf("home", "jobs", "fines", "payments", "transfers", "bank", "gov", "members", "ledger", "settings")
        BANK -> listOf("home", "bank", "jobs", "payments", "transfers", "settings")
        OBSERVER -> listOf("home", "members", "ledger", "settings")
        MINOR -> listOf("home", "jobs", "fines", "payments", "transfers", "settings")
        else -> listOf("home", "settings")
    }

    fun canSeeModule(role: String, module: String): Boolean = module in modulesFor(role)

    /** Union of module visibility for a member with one or several roles (e.g. Government + Bank). */
    fun modulesForRoles(roles: Set<String>): List<String> {
        val all = listOf("home", "jobs", "fines", "payments", "transfers", "bank", "gov", "members", "ledger", "settings")
        return all.filter { module -> roles.any { canSeeModule(it, module) } }
    }

    fun isReadOnly(role: String): Boolean = role == OBSERVER
}

/** Top-level alias so navigation always calls one role -> modules function. */
fun modulesFor(role: String): List<String> = Roles.modulesFor(role)

object FineStatus {
    const val PENDING = "PENDING"
    const val APPEAL_PENDING = "APPEAL_PENDING"
    const val ACCEPTED = "ACCEPTED"
    const val DECIDED = "DECIDED"
    const val CLOSED = "CLOSED"
}

object InstanceStatus {
    const val ACCEPTED = "ACCEPTED"
    const val COMPLETED = "COMPLETED"
    const val CONFIRMED = "CONFIRMED"
    const val PAID = "PAID"
    const val REJECTED = "REJECTED"
}

object PaymentStatus {
    const val REQUESTED = "REQUESTED"
    const val GOV_APPROVED = "GOV_APPROVED"
    const val READY = "READY"
    const val PAID = "PAID"
    const val REJECTED = "REJECTED"
    const val BLOCKED = "BLOCKED"
    const val CANCELLED = "CANCELLED"
    const val FAILED = "FAILED"
}

@Serializable
data class Member(
    val deviceId: String,
    val name: String,
    /** Primary role (kept for compatibility): GOVERNMENT wins when roles includes Government + Bank. */
    val role: String,
    val sigPubKey: String,
    val encPubKey: String,
    val username: String = "",
    val birthDate: String = "",
    val doc: String = "",
    val avatar: String = "",
    val joinedAt: Long = 0,
    val active: Boolean = true,
    val settled: Boolean = false,
    /** Optional extra full role set; empty means just [role]. Only GOVERNMENT+BANK is combinable. */
    val roles: List<String> = emptyList()
)

val COMBINED_GOV_BANK: Set<String> = setOf(Roles.GOVERNMENT, Roles.BANK)
val ALLOWED_ROLE_SETS: List<Set<String>> = listOf(
    setOf(Roles.GOVERNMENT),
    setOf(Roles.BANK),
    setOf(Roles.OBSERVER),
    setOf(Roles.MINOR),
    COMBINED_GOV_BANK
)

fun Member.effectiveRoles(): Set<String> {
    val base = if (roles.isEmpty()) listOf(role) else roles + role
    return base.filter { it in listOf(Roles.GOVERNMENT, Roles.BANK, Roles.OBSERVER, Roles.MINOR) }.toSet().ifEmpty { setOf(role) }
}

fun Member.hasRole(role: String): Boolean = role in effectiveRoles()

fun primaryRoleFor(roles: Set<String>): String = when {
    Roles.GOVERNMENT in roles -> Roles.GOVERNMENT
    Roles.BANK in roles -> Roles.BANK
    Roles.OBSERVER in roles -> Roles.OBSERVER
    else -> Roles.MINOR
}

fun canonicalRoleList(roles: Set<String>): List<String> = when {
    roles == COMBINED_GOV_BANK -> listOf(Roles.GOVERNMENT, Roles.BANK)
    else -> listOf(primaryRoleFor(roles))
}

@Serializable
data class JobInstance(
    val id: String,
    val minorId: String,
    val status: String = InstanceStatus.ACCEPTED,
    val note: String = "",
    val percent: Int = 0,
    val confirmReason: String = "",
    val acceptedAt: Long = 0,
    val completedAt: Long = 0,
    val confirmedAt: Long = 0,
    val payAt: Long = 0,
    val issuedAt: Long = 0,
    val inflationBps: Long = 0,
    val taxBps: Long = 0,
    val maintenanceBps: Long = 0,
    val grossCents: Long = 0,
    val taxCents: Long = 0,
    val maintenanceCents: Long = 0,
    val freeCents: Long = 0
)

@Serializable
data class Job(
    val id: String,
    val title: String,
    val description: String = "",
    val baseCents: Long,
    val open: Boolean = false,
    val assigneeId: String? = null,
    val plazas: Int = 1,
    val instances: List<JobInstance> = emptyList(),
    val active: Boolean = true,
    val cancelled: Boolean = false,
    val createdBy: String,
    val createdAt: Long,
    val deadlineAt: Long = 0,
    val captureTaxBps: Long = 0,
    val captureMaintenanceBps: Long = 0,
    val committedCents: Long = 0,
    /** DIRECT pays the minor as soon as Government confirms; PAYROLL pays on [payDay]. */
    val payMode: String = "PAYROLL",
    /** ISO weekday 1..7 for PAYROLL; 0 = legacy/immediate. */
    val payDay: Int = 0,
    /** ISO weekdays 1..7 when the job repeats during the week; empty = one-time job. */
    val repeatDays: List<Int> = emptyList(),
    /** Maximum times one minor may do this job/series (rejects do not consume). */
    val maxPerMinor: Int = 1,
    /** Groups recurring occurrences generated from the same publication. */
    val seriesId: String = ""
)

@Serializable
data class Account(val deviceId: String, val freeCents: Long = 0, val reservedCents: Long = 0)

@Serializable
data class Fine(
    val id: String,
    val minorId: String,
    val title: String,
    val amountCents: Long,
    val reason: String = "",
    val createdAt: Long = 0,
    val createdBy: String = "",
    val status: String = FineStatus.PENDING,
    val paidCents: Long = 0,
    val debtCents: Long = 0,
    val appealCostCents: Long = 0,
    val appealOpenedAt: Long = 0,
    val resolution: String = "",
    val resolvedAt: Long = 0
)

@Serializable
data class PaymentRequest(
    val id: String,
    val minorId: String,
    val amountCents: Long,
    val method: String,
    val concept: String,
    val details: String = "",
    val fields: Map<String, String> = emptyMap(),
    val fieldDefs: List<PaymentField> = emptyList(),
    val status: String = PaymentStatus.REQUESTED,
    val createdAt: Long = 0,
    val govBy: String = "",
    val govReason: String = "",
    val bankBy: String = "",
    val bankReason: String = "",
    val settledBy: String = "",
    val rateUsedPpm: Long = 0,
    val realAmountCents: Long = 0,
    val reference: String = ""
)

@Serializable
data class Transfer(
    val id: String,
    val fromId: String,
    val toId: String,
    val amountCents: Long,
    val status: String = "REQUESTED",
    val createdAt: Long = 0,
    val executedAt: Long = 0,
    val reason: String = ""
)

@Serializable
data class PaymentField(
    val key: String,
    val label: String,
    val type: String = PaymentFieldType.TEXT,
    val required: Boolean = false
)

object PaymentFieldType {
    const val TEXT = "text"
    const val MULTILINE = "multiline"
    const val NUMBER = "number"
    const val PHOTO = "photo"
    val ALL = listOf(TEXT, MULTILINE, NUMBER, PHOTO)
}

@Serializable
data class PaymentMethod(
    val name: String,
    val active: Boolean = true,
    val fields: List<PaymentField> = emptyList(),
    /** Require at least one configured field to be filled by the minor. */
    val requireAnyField: Boolean = false
)

fun defaultPixFields(): List<PaymentField> = listOf(
    PaymentField("pix_code", "Código Pix (copia e cola)", PaymentFieldType.TEXT, false),
    PaymentField("pix_qr", "Foto del QR Pix", PaymentFieldType.PHOTO, false)
)

fun defaultPagoMovilFields(): List<PaymentField> = listOf(
    PaymentField("pm_banco", "Código del banco", PaymentFieldType.TEXT, true),
    PaymentField("pm_cedula", "Cédula", PaymentFieldType.TEXT, true),
    PaymentField("pm_telefono", "Número de teléfono", PaymentFieldType.TEXT, true),
    PaymentField("monto", "Monto en real", PaymentFieldType.NUMBER, true)
)

fun defaultTransferFields(): List<PaymentField> = listOf(
    PaymentField("tb_cuenta", "Número de cuenta", PaymentFieldType.TEXT, true),
    PaymentField("tb_tipo", "Tipo de cuenta", PaymentFieldType.TEXT, true),
    PaymentField("tb_banco", "Banco", PaymentFieldType.TEXT, true),
    PaymentField("monto", "Monto en real", PaymentFieldType.NUMBER, true)
)

/** Built-in methods: Pix (code or QR photo), Pago Móvil and bank transfer (real amount by rate). */
fun defaultPaymentMethods(): List<PaymentMethod> = listOf(
    PaymentMethod("Pix", active = true, fields = defaultPixFields(), requireAnyField = true),
    PaymentMethod("Pago Móvil", active = true, fields = defaultPagoMovilFields(), requireAnyField = true),
    PaymentMethod("Transferencia bancaria", active = true, fields = defaultTransferFields(), requireAnyField = true)
)

fun PaymentMethod.formFields(): List<PaymentField> =
    if (fields.isNotEmpty()) fields
    else if (name.equals("Pix", ignoreCase = true)) defaultPixFields()
    else emptyList()

fun PaymentMethod.requiresAnyValue(): Boolean =
    requireAnyField || (name.equals("Pix", ignoreCase = true) && fields.isEmpty())

@Serializable
data class PendingRate(
    val ratePpm: Long,
    val effectiveAt: Long,
    val announcedAt: Long,
    val reason: String = ""
)

@Serializable
data class MinorMonthStats(
    val grossCents: Long = 0,
    val taxCents: Long = 0,
    val maintenanceCents: Long = 0,
    val freeCreditedCents: Long = 0,
    val finesCreated: Int = 0,
    val retributionCents: Long = 0
)

@Serializable
data class MonthTracker(
    val month: String,
    val perMinor: Map<String, MinorMonthStats> = emptyMap(),
    val cashInCents: Long = 0,
    val cashOutCents: Long = 0
)

/** Government-approved spending plan for a month. Informational snapshot: approving never moves money. */
@Serializable
data class BudgetPlan(
    val month: String,
    val approvedAt: Long,
    val approvedBy: String,
    val availableAtApprovalCents: Long,
    val committedAtApprovalCents: Long,
    val projectedIncomeCents: Long = 0,
    val note: String = ""
)

@Serializable
data class MinorMonthSummary(
    val deviceId: String,
    val name: String,
    val grossCents: Long,
    val taxCents: Long,
    val maintenanceCents: Long,
    val freeCreditedCents: Long,
    val finesCreated: Int,
    val debtAtCloseCents: Long,
    val retributionCents: Long
)

@Serializable
data class MonthSummary(
    val month: String,
    val closedAt: Long,
    val closedBy: String,
    val perMinor: List<MinorMonthSummary>,
    val retributionPaidCents: Long = 0,
    // Accounting snapshot taken when the month is closed. Unspent available budget carries over automatically.
    val budgetAvailableCents: Long = 0,
    val budgetCommittedCents: Long = 0,
    val cajaCents: Long = 0,
    val approvedMonth: String = ""
)

@Serializable
data class LedgerEntry(
    val id: String,
    val at: Long,
    val type: String,
    val description: String,
    val amountCents: Long = 0,
    val currency: String = "",
    val actorId: String = "",
    val refId: String = ""
)

@Serializable
data class ApprovedUpdate(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val required: Boolean = false,
    val notes: String = "",
    val approvedBy: String = "",
    val approvedAt: Long = 0
)

@Serializable
data class AppUpdateReport(
    val versionCode: Long = 0,
    val versionName: String = "",
    val status: String = "UNKNOWN", // DOWNLOADING | READY | INSTALLED | FAILED
    val detail: String = "",
    val updatedAt: Long = 0
)

@Serializable
data class CountryState(
    val schemaVersion: Int = 1,
    val countryId: String,
    val name: String,
    val currency: String = "BRL",
    val timezone: String = "America/Sao_Paulo",
    val createdAt: Long = 0,
    val createdBy: String = "",
    val members: List<Member> = emptyList(),
    val accounts: Map<String, Account> = emptyMap(),
    val cajaCents: Long = 0,
    val budgetAvailableCents: Long = 0,
    val budgetCommittedCents: Long = 0,
    val approvedMonth: String = "",
    val budgetPlans: Map<String, BudgetPlan> = emptyMap(),
    val ratePpm: Long = 1_000_000,
    val pendingRate: PendingRate? = null,
    val taxBps: Long = 1000,
    val maintenanceBps: Long = 0,
    val maintenanceAdjustments: Map<String, Long> = emptyMap(),
    val inflationBps: Long = 0,
    val inflationReason: String = "",
    val inflationReviewAt: Long = 0,
    val goodCitizenEnabled: Boolean = false,
    val paymentMethods: List<PaymentMethod> = defaultPaymentMethods(),
    val approvedUpdate: ApprovedUpdate? = null,
    val appUpdates: Map<String, AppUpdateReport> = emptyMap(),
    val jobs: List<Job> = emptyList(),
    val fines: List<Fine> = emptyList(),
    val paymentRequests: List<PaymentRequest> = emptyList(),
    val transfers: List<Transfer> = emptyList(),
    val monthTrackers: Map<String, MonthTracker> = emptyMap(),
    val lastClosedMonth: String = "",
    val monthlySummaries: List<MonthSummary> = emptyList(),
    val ledger: List<LedgerEntry> = emptyList()
)

@Serializable
data class EventInput(
    val eventId: String,
    val countryId: String,
    val authorDeviceId: String,
    val createdAt: Long,
    val type: String,
    val payload: JsonObject
)
