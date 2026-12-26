package dev.raas.migov

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

data class ReduceOutcome(val state: CountryState?, val applied: Boolean, val error: String? = null)

/**
 * Deterministic reducer. The relay never runs this code; every device validates
 * signatures first (SyncEngine) and then replays the same signed events here.
 */
object Reducer {
    private const val PPM = 1_000_000L
    private const val BPS = 10_000L
    private const val DAY_MS = 86_400_000L

    private fun fail(s: CountryState?, error: String) = ReduceOutcome(s, false, error)
    private fun ok(s: CountryState) = ReduceOutcome(s, true, null)

    // ---- payload helpers -------------------------------------------------
    private fun JsonObject.reqStr(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject.str(key: String, def: String = ""): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: def

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    // ---- public helpers --------------------------------------------------
    fun monthKey(atMillis: Long, timezone: String): String {
        val zone = try {
            ZoneId.of(timezone)
        } catch (e: Exception) {
            ZoneId.of("America/Sao_Paulo")
        }
        val date = Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate()
        return "%04d-%02d".format(date.year, date.monthValue)
    }

    fun addMonths(month: String, delta: Int): String = YearMonth.parse(month).plusMonths(delta.toLong()).toString()
    fun previousMonth(month: String): String = addMonths(month, -1)

    fun effectiveRatePpm(state: CountryState, atMillis: Long): Long {
        val pending = state.pendingRate
        return if (pending != null && atMillis >= pending.effectiveAt) pending.ratePpm else state.ratePpm
    }

    fun obligationsCents(state: CountryState): Long =
        state.budgetAvailableCents + state.budgetCommittedCents +
            state.accounts.values.sumOf { it.freeCents + it.reservedCents }

    fun coverageOk(state: CountryState, ratePpm: Long = effectiveRatePpm(state, System.currentTimeMillis())): Boolean {
        if (ratePpm <= 0) return false
        val obligations = obligationsCents(state)
        if (obligations <= 0L) return true
        if (state.cajaCents < 0) return false
        val left = BigInteger.valueOf(state.cajaCents).multiply(BigInteger.valueOf(ratePpm))
        val right = BigInteger.valueOf(obligations).multiply(BigInteger.valueOf(PPM))
        return left >= right
    }

    fun coveragePercent(state: CountryState, ratePpm: Long = effectiveRatePpm(state, System.currentTimeMillis())): Double? {
        val obligations = obligationsCents(state)
        if (obligations <= 0L) return 100.0
        if (ratePpm <= 0) return null
        val num = BigInteger.valueOf(state.cajaCents).multiply(BigInteger.valueOf(ratePpm)).multiply(BigInteger.valueOf(100))
        val den = BigInteger.valueOf(obligations).multiply(BigInteger.valueOf(PPM))
        return java.math.BigDecimal(num).divide(java.math.BigDecimal(den), 2, java.math.RoundingMode.HALF_UP).toDouble()
    }

    fun totalDebtCents(state: CountryState, minorId: String): Long =
        state.fines.filter { it.minorId == minorId }.sumOf { it.debtCents }

    /** Payroll events Bank still has to issue automatically (only when their scheduled pay day is due). */
    fun pendingPayroll(state: CountryState, atMillis: Long? = null): List<Pair<String, String>> =
        state.jobs.flatMap { job ->
            job.instances.filter { inst ->
                inst.status == InstanceStatus.CONFIRMED && (atMillis == null || inst.payAt <= atMillis)
            }.map { job.id to it.id }
        }

    /** Never release more budget than is actually committed: cancelling/deleting cannot create money. */
    private fun releasableCommitment(s: CountryState, requested: Long): Long =
        min(requested.coerceAtLeast(0), s.budgetCommittedCents.coerceAtLeast(0))

    private fun zoneOf(timezone: String): ZoneId = try { ZoneId.of(timezone) } catch (_: Exception) { ZoneId.of("America/Sao_Paulo") }

    /** Next date on or after [base] whose ISO weekday (1=Mon..7=Sun) equals [isoDay]. */
    private fun nextDateForDay(base: LocalDate, isoDay: Int): LocalDate {
        val delta = ((isoDay - base.dayOfWeek.value) % 7 + 7) % 7
        return base.plusDays(delta.toLong())
    }

    /**
     * Dates (yyyy-MM-dd) for a weekly repeated job published at [fromMillis]: every selected
     * weekday from that date through the end of that month in the country's timezone.
     */
    fun recurringDates(fromMillis: Long, repeatDays: List<Int>, timezone: String): List<String> {
        val days = repeatDays.filter { it in 1..7 }.distinct().sorted()
        if (days.isEmpty()) return emptyList()
        val zone = zoneOf(timezone)
        val baseDate = Instant.ofEpochMilli(fromMillis).atZone(zone).toLocalDate()
        val lastDate = baseDate.withDayOfMonth(baseDate.lengthOfMonth())
        val out = mutableListOf<String>()
        var d = baseDate
        while (!d.isAfter(lastDate)) {
            if (d.dayOfWeek.value in days) out += d.toString()
            d = d.plusDays(1)
        }
        return out
    }

    /** True when [atMillis] falls in the same Monday-Sunday week as [nowMillis] in [timezone]. */
    fun isDateInCurrentWeek(atMillis: Long, nowMillis: Long, timezone: String): Boolean {
        if (atMillis <= 0) return true
        val zone = zoneOf(timezone)
        val date = Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        val sunday = monday.plusDays(6)
        return !date.isBefore(monday) && !date.isAfter(sunday)
    }

    /** Minors see non-recurring ("direct") jobs plus recurring occurrences of the current week only. */
    fun minorCanSeeJob(job: Job, nowMillis: Long, timezone: String): Boolean =
        job.repeatDays.isEmpty() || isDateInCurrentWeek(job.deadlineAt, nowMillis, timezone)

    /** Ledger entries that belong to a minor: own actions, their jobs, fines, payments and transfers only. */
    fun minorMovements(state: CountryState, minorId: String): List<LedgerEntry> {
        val jobIds = state.jobs.filter { it.assigneeId == minorId || it.instances.any { i -> i.minorId == minorId } }.map { it.id }.toSet()
        val instanceIds = state.jobs.flatMap { it.instances }.filter { it.minorId == minorId }.map { it.id }.toSet()
        val fineIds = state.fines.filter { it.minorId == minorId }.map { it.id }.toSet()
        val paymentIds = state.paymentRequests.filter { it.minorId == minorId }.map { it.id }.toSet()
        val transferIds = state.transfers.filter { it.fromId == minorId || it.toId == minorId }.map { it.id }.toSet()
        return state.ledger.filter { e ->
            e.actorId == minorId ||
                (e.type == "payroll.issue" && e.refId in instanceIds) ||
                (e.type.startsWith("job.") && e.refId in jobIds) ||
                (e.type.startsWith("fine.") && e.refId in fineIds) ||
                (e.type.startsWith("payment.") && e.refId in paymentIds) ||
                (e.type.startsWith("transfer.") && e.refId in transferIds)
        }
    }

    fun hasBlockingFine(state: CountryState, minorId: String): Boolean =
        state.fines.any { it.minorId == minorId && (it.status == FineStatus.PENDING || it.status == FineStatus.APPEAL_PENDING) }

    fun mulDivHalfUp(a: Long, b: Long, divisor: Long): Long {
        if (divisor <= 0) throw IllegalArgumentException("divisor")
        if (a < 0 || b < 0) throw IllegalArgumentException("negative")
        return BigInteger.valueOf(a).multiply(BigInteger.valueOf(b))
            .add(BigInteger.valueOf(divisor / 2))
            .divide(BigInteger.valueOf(divisor)).toLong()
    }

    /** Human-readable money for ledger descriptions (cents -> 2 decimals + currency). */
    fun money(cents: Long, currency: String = ""): String {
        val v = BigDecimal.valueOf(cents).movePointLeft(2).setScale(2, RoundingMode.HALF_UP).toPlainString()
        return if (currency.isBlank()) v else "$v $currency"
    }

    fun realToCountryCents(realCents: Long, ratePpm: Long): Long = mulDivHalfUp(realCents, ratePpm, PPM)

    fun countryToRealCents(countryCents: Long, ratePpm: Long): Long = mulDivHalfUp(countryCents, PPM, ratePpm)

    fun countryToRealCentsFloor(countryCents: Long, ratePpm: Long): Long =
        if (ratePpm <= 0) 0 else BigInteger.valueOf(countryCents).multiply(BigInteger.valueOf(PPM))
            .divide(BigInteger.valueOf(ratePpm)).toLong()

    private fun mulDiv3HalfUp(a: Long, b: Long, c: Long, divisor: Long): Long =
        BigInteger.valueOf(a).multiply(BigInteger.valueOf(b)).multiply(BigInteger.valueOf(c))
            .add(BigInteger.valueOf(divisor / 2)).divide(BigInteger.valueOf(divisor)).toLong()

    // ---- internal helpers ------------------------------------------------
    private fun member(s: CountryState, id: String): Member? = s.members.firstOrNull { it.deviceId == id && it.active }

    private fun activeMinor(s: CountryState, id: String): Member? =
        member(s, id)?.takeIf { it.role == Roles.MINOR && !it.settled }

    private fun account(s: CountryState, id: String): Account = s.accounts[id] ?: Account(id)

    private fun withAccount(s: CountryState, a: Account): CountryState =
        s.copy(accounts = s.accounts + (a.deviceId to a))

    private fun isGov(s: CountryState, e: EventInput): Boolean = member(s, e.authorDeviceId)?.hasRole(Roles.GOVERNMENT) == true
    private fun isBank(s: CountryState, e: EventInput): Boolean = member(s, e.authorDeviceId)?.hasRole(Roles.BANK) == true
    private fun isMinorAuthor(s: CountryState, e: EventInput, minorId: String): Boolean =
        e.authorDeviceId == minorId && activeMinor(s, minorId) != null

    private fun addLedger(
        s: CountryState,
        e: EventInput,
        description: String,
        amountCents: Long = 0,
        currency: String = s.currency,
        refId: String = "",
        suffix: String = ""
    ): CountryState {
        val entry = LedgerEntry(
            id = e.eventId + suffix,
            at = e.createdAt,
            type = e.type,
            description = description,
            amountCents = amountCents,
            currency = currency,
            actorId = e.authorDeviceId,
            refId = refId
        )
        return s.copy(ledger = (s.ledger + entry).takeLast(2000))
    }

    private fun tracker(s: CountryState, month: String): MonthTracker = s.monthTrackers[month] ?: MonthTracker(month)

    private fun withTracker(s: CountryState, month: String, tr: MonthTracker): CountryState =
        s.copy(monthTrackers = s.monthTrackers + (month to tr))

    private fun updateMinorStats(
        s: CountryState,
        month: String,
        minorId: String,
        transform: (MinorMonthStats) -> MinorMonthStats
    ): CountryState {
        val tr = tracker(s, month)
        val per = tr.perMinor.toMutableMap()
        per[minorId] = transform(per[minorId] ?: MinorMonthStats())
        return withTracker(s, month, tr.copy(perMinor = per))
    }

    /** Applies amount to the oldest debts of [minorId]. Returns updated fines and amount actually applied. */
    private fun applyDebtPayment(fines: List<Fine>, minorId: String, amount: Long): Pair<List<Fine>, Long> {
        if (amount <= 0) return fines to 0
        var remaining = amount
        val result = fines.toMutableList()
        val order = result.mapIndexedNotNull { idx, f ->
            if (f.minorId == minorId && f.debtCents > 0) idx to f else null
        }.sortedWith(compareBy({ it.second.createdAt }, { it.second.id }))
        for ((idx, f) in order) {
            if (remaining <= 0) break
            val pay = min(remaining, f.debtCents)
            remaining -= pay
            var nf = f.copy(debtCents = f.debtCents - pay, paidCents = f.paidCents + pay)
            if (nf.debtCents == 0L) nf = nf.copy(status = FineStatus.CLOSED, resolvedAt = nf.resolvedAt.takeIf { it > 0 } ?: 0)
            result[idx] = nf
        }
        return result to (amount - remaining)
    }

    /** Credits "new free income" with the 80 % debt garnishment rule. */
    private fun creditFreeWithDebtRule(
        s: CountryState,
        minorId: String,
        amount: Long
    ): Pair<CountryState, Long> {
        if (amount <= 0) return s to 0
        val debt = totalDebtCents(s, minorId)
        val wanted = min(debt, mulDivHalfUp(amount, 80, 100))
        val (newFines, applied) = applyDebtPayment(s.fines, minorId, wanted)
        val acc = account(s, minorId)
        var ns = s.copy(fines = newFines)
        ns = withAccount(ns, acc.copy(freeCents = acc.freeCents + (amount - applied)))
        ns = ns.copy(budgetAvailableCents = ns.budgetAvailableCents + applied)
        return ns to applied
    }

    // ---- entry point -----------------------------------------------------
    fun reduce(state: CountryState?, event: EventInput): ReduceOutcome {
        if (state == null) {
            if (event.type != "country.create" && event.type != "state.sync") {
                return fail(null, "not_bootstrapped")
            }
            return bootstrap(event)
        }
        if (event.countryId != state.countryId) return fail(state, "country_mismatch")
        // Hard rule enforced on every device (sender pre-check and receiver replay): event type
        // maps to allowed author roles. Extra ownership/status checks stay in each handler.
        val author = member(state, event.authorDeviceId)
        val allowedRoles = Roles.rolesForEvent(event.type)
        if (author != null && allowedRoles != null && allowedRoles.none { author.hasRole(it) }) {
            return fail(state, "forbidden")
        }
        return try {
            when (event.type) {
                "country.create", "state.sync" -> fail(state, "already_bootstrapped")
                "member.added" -> addMember(state, event)
                "member.role.set" -> setMemberRole(state, event)
                "member.update" -> updateMember(state, event)
                "member.avatar" -> updateOwnAvatar(state, event)
                "member.recover" -> recoverMember(state, event)
                "member.delete" -> deleteMember(state, event)
                "app.update.approve" -> approveAppUpdate(state, event)
                "app.update.cancel" -> cancelAppUpdate(state, event)
                "app.update.status" -> reportAppUpdateStatus(state, event)
                "member.join.request" -> fail(state, "not_state_event")
                "rules.set" -> setRules(state, event)
                "maintenance.adjust" -> adjustMaintenance(state, event)
                "inflation.set" -> setInflation(state, event)
                "inflation.clear" -> clearInflation(state, event)
                "retribution.set" -> setRetribution(state, event)
                "budget.approve" -> approveBudget(state, event)
                "job.publish" -> publishJob(state, event)
                "job.accept" -> acceptJob(state, event)
                "job.complete" -> completeJob(state, event)
                "job.confirm" -> confirmJob(state, event)
                "job.reject" -> rejectJob(state, event)
                "job.cancel" -> cancelJob(state, event)
                "job.delete" -> deleteJob(state, event)
                "payroll.issue" -> issuePayroll(state, event)
                "fine.create" -> createFine(state, event)
                "fine.accept" -> acceptFine(state, event)
                "fine.appeal" -> appealFine(state, event)
                "fine.appeal.resolve" -> resolveAppeal(state, event)
                "fine.indulto" -> indultoFine(state, event)
                "fine.pay" -> payFine(state, event)
                "payment.request" -> requestPayment(state, event)
                "payment.cancel" -> cancelPayment(state, event)
                "payment.gov" -> govPayment(state, event)
                "payment.bank" -> bankPayment(state, event)
                "payment.settle" -> settlePayment(state, event)
                "payment.method.save" -> savePaymentMethod(state, event)
                "payment.method.delete" -> deletePaymentMethod(state, event)
                "payment.method.seed" -> seedPaymentMethods(state, event)
                "transfer.request" -> requestTransfer(state, event)
                "transfer.execute" -> executeTransfer(state, event)
                "transfer.reject" -> rejectTransfer(state, event)
                "rate.set" -> setRate(state, event)
                "cash.move" -> moveCash(state, event)
                "month.close" -> closeMonth(state, event)
                "minor.settle" -> settleMinor(state, event)
                else -> fail(state, "unknown_event")
            }
        } catch (ex: Exception) {
            fail(state, "invalid_event: ${ex.message ?: ex.javaClass.simpleName}")
        }
    }

    private fun bootstrap(event: EventInput): ReduceOutcome {
        val el = event.payload["state"] ?: return fail(null, "missing_state")
        val st = try {
            AppJson.decodeFromString<CountryState>(el.toString())
        } catch (ex: Exception) {
            return fail(null, "invalid_state_json")
        }
        if (st.countryId != event.countryId) return fail(null, "country_mismatch")
        if (st.members.isEmpty()) return fail(null, "no_members")
        val author = st.members.firstOrNull { it.deviceId == event.authorDeviceId && it.active }
            ?: return fail(null, "author_not_member")
        if (!author.hasRole(Roles.GOVERNMENT) && !author.hasRole(Roles.BANK)) return fail(null, "author_not_authority")
        if (st.members.none { it.hasRole(Roles.GOVERNMENT) && it.active }) return fail(null, "no_government")
        return ok(st)
    }

    // ---- members ---------------------------------------------------------
    private fun addMember(s: CountryState, e: EventInput): ReduceOutcome {
        val author = member(s, e.authorDeviceId) ?: return fail(s, "author_not_member")
        if (!author.hasRole(Roles.GOVERNMENT) && !author.hasRole(Roles.BANK)) return fail(s, "forbidden")
        val mEl = e.payload["member"] ?: return fail(s, "missing_member")
        val m = try {
            AppJson.decodeFromString<Member>(mEl.toString())
        } catch (ex: Exception) {
            return fail(s, "invalid_member")
        }
        if (m.role !in listOf(Roles.GOVERNMENT, Roles.BANK, Roles.OBSERVER, Roles.MINOR)) return fail(s, "invalid_role")
        if (!author.hasRole(Roles.GOVERNMENT) && author.hasRole(Roles.BANK) && m.role != Roles.OBSERVER && m.role != Roles.MINOR) return fail(s, "bank_cannot_add_role")
        if (m.deviceId.isBlank() || m.name.isBlank() || m.sigPubKey.isBlank() || m.encPubKey.isBlank()) return fail(s, "invalid_member_fields")
        if (s.members.any { it.deviceId == m.deviceId }) return fail(s, "duplicate_device")
        if (s.members.any { it.sigPubKey == m.sigPubKey || it.encPubKey == m.encPubKey }) return fail(s, "duplicate_key")
        if (m.role == Roles.GOVERNMENT && s.members.count { it.hasRole(Roles.GOVERNMENT) && it.active } >= 2) return fail(s, "too_many_government")
        var nm = m.copy(active = true, settled = false, joinedAt = e.createdAt, roles = emptyList())
        if (m.role == Roles.MINOR) {
            if (m.doc.isBlank() || m.username.isBlank()) return fail(s, "minor_requires_doc_username")
            if (s.members.any { it.role == Roles.MINOR && it.doc.equals(m.doc, ignoreCase = true) }) return fail(s, "duplicate_doc")
            if (s.members.any { it.role == Roles.MINOR && it.username.equals(m.username, ignoreCase = true) }) return fail(s, "duplicate_username")
        } else {
            nm = nm.copy(doc = "", username = "")
        }
        var ns = s.copy(members = s.members + nm)
        if (nm.role == Roles.MINOR) ns = withAccount(ns, Account(nm.deviceId))
        ns = addLedger(ns, e, "Nuevo miembro: ${nm.name} (${nm.role})", refId = nm.deviceId)
        return ok(ns)
    }

    /**
     * GOV may reassign an active non-minor member between GOVERNMENT, BANK and OBSERVER, including
     * a combined GOVERNMENT+BANK member. Minors never change role and Observer cannot be combined.
     */
    private fun setMemberRole(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val memberId = e.payload.reqStr("memberId") ?: return fail(s, "missing_memberId")
        val target = member(s, memberId) ?: return fail(s, "member_not_found")
        if (target.role == Roles.MINOR) return fail(s, "cannot_change_minor_role")
        if (target.settled) return fail(s, "member_not_found")
        val rolesEl = e.payload["roles"] as? JsonArray
        val requested: Set<String> = if (rolesEl != null) {
            rolesEl.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet()
        } else {
            val newRole = e.payload.reqStr("role") ?: return fail(s, "missing_role")
            if (newRole == Roles.MINOR) return fail(s, "cannot_change_minor_role")
            if (newRole !in listOf(Roles.GOVERNMENT, Roles.BANK, Roles.OBSERVER)) return fail(s, "invalid_role")
            setOf(newRole)
        }
        if (requested.isEmpty()) return fail(s, "missing_role")
        if (Roles.MINOR in requested) return fail(s, "cannot_change_minor_role")
        if (requested.any { it !in listOf(Roles.GOVERNMENT, Roles.BANK, Roles.OBSERVER, Roles.MINOR) }) return fail(s, "invalid_role")
        if (requested !in ALLOWED_ROLE_SETS) return fail(s, "invalid_role_combination")
        if (requested == target.effectiveRoles()) return fail(s, "same_role")
        val govWithoutTarget = s.members.count { it.active && it.hasRole(Roles.GOVERNMENT) && it.deviceId != memberId }
        val resultingGov = govWithoutTarget + if (Roles.GOVERNMENT in requested) 1 else 0
        if (resultingGov < 1) return fail(s, "last_government")
        if (resultingGov > 2) return fail(s, "too_many_government")
        val reason = e.payload.str("reason").trim()
        val primary = primaryRoleFor(requested)
        val updated = target.copy(role = primary, roles = canonicalRoleList(requested))
        val members = s.members.map { if (it.deviceId == memberId) updated else it }
        var ns = s.copy(members = members)
        fun label(set: Set<String>): String = if (Roles.GOVERNMENT in set && Roles.BANK in set) "GOVERNMENT+BANK" else set.firstOrNull() ?: ""
        ns = addLedger(
            ns,
            e,
            "Rol de ${target.name}: ${label(target.effectiveRoles())} → ${label(requested)}" + if (reason.isNotBlank()) " ($reason)" else "",
            refId = memberId
        )
        return ok(ns)
    }

    /** Any writable member (including a minor) may change only their own profile photo. */
    private fun updateOwnAvatar(s: CountryState, e: EventInput): ReduceOutcome {
        val author = member(s, e.authorDeviceId) ?: return fail(s, "author_not_member")
        if (!author.hasRole(Roles.GOVERNMENT) && !author.hasRole(Roles.BANK) && !author.hasRole(Roles.MINOR)) return fail(s, "forbidden")
        if (author.settled) return fail(s, "forbidden_or_status")
        val avatar = e.payload.str("avatar").trim()
        if (avatar.length > 20000) return fail(s, "invalid_member_fields")
        val updated = author.copy(avatar = avatar)
        var ns = s.copy(members = s.members.map { if (it.deviceId == author.deviceId) updated else it })
        ns = addLedger(ns, e, "Foto de ${author.name} " + (if (avatar.isBlank()) "eliminada" else "actualizada"), refId = author.deviceId)
        return ok(ns)
    }

    /** GOV edits a member's visible profile. Minors keep unique fictional username + doc. */
    private fun updateMember(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val memberId = e.payload.reqStr("memberId") ?: return fail(s, "missing_memberId")
        val target = member(s, memberId) ?: return fail(s, "member_not_found")
        if (target.settled) return fail(s, "member_not_found")
        val name = e.payload.str("name").trim()
        if (name.isBlank() || name.length > 80) return fail(s, "invalid_name")
        var updated = target.copy(name = name)
        if (e.payload.containsKey("avatar")) {
            val avatar = e.payload.str("avatar").trim()
            if (avatar.length > 20000) return fail(s, "invalid_member_fields")
            updated = updated.copy(avatar = avatar)
        }
        if (target.role == Roles.MINOR) {
            val username = (e.payload.str("username").trim().ifBlank { target.username }).removePrefix("@")
            val doc = e.payload.str("doc").trim().ifBlank { target.doc }
            if (username.isBlank() || doc.isBlank()) return fail(s, "minor_requires_doc_username")
            if (username.length > 32 || doc.length > 32) return fail(s, "invalid_member_fields")
            if (s.members.any { it.role == Roles.MINOR && it.deviceId != memberId && it.username.equals(username, ignoreCase = true) }) {
                return fail(s, "duplicate_username")
            }
            if (s.members.any { it.role == Roles.MINOR && it.deviceId != memberId && it.doc.equals(doc, ignoreCase = true) }) {
                return fail(s, "duplicate_doc")
            }
            val birth = e.payload.str("birthDate").trim().ifBlank { target.birthDate }
            if (birth.isNotBlank()) {
                val parsed = try {
                    java.time.LocalDate.parse(birth)
                } catch (ex: Exception) {
                    return fail(s, "invalid_birthdate")
                }
                if (parsed.isAfter(java.time.Instant.ofEpochMilli(e.createdAt).atZone(ZoneId.of("UTC")).toLocalDate())) {
                    return fail(s, "invalid_birthdate")
                }
            }
            updated = updated.copy(username = username, doc = doc, birthDate = birth)
        } else {
            updated = updated.copy(username = "", doc = "")
        }
        var ns = s.copy(members = s.members.map { if (it.deviceId == memberId) updated else it })
        ns = addLedger(ns, e, "Miembro actualizado: ${target.name} → ${updated.name}", refId = memberId)
        return ok(ns)
    }

    /**
     * Rotates the keys of an existing member after they lost their device. The member keeps role,
     * balances, fines, jobs and history; every reference to the old deviceId is remapped to the
     * new device, so the old device can no longer author valid state events.
     */
    private fun recoverMember(s: CountryState, e: EventInput): ReduceOutcome {
        val author = member(s, e.authorDeviceId) ?: return fail(s, "author_not_member")
        if (!author.hasRole(Roles.GOVERNMENT) && !author.hasRole(Roles.BANK)) return fail(s, "forbidden")
        val oldId = e.payload.reqStr("oldDeviceId") ?: return fail(s, "missing_oldDeviceId")
        val mEl = e.payload["member"] ?: return fail(s, "missing_member")
        val incoming = try {
            AppJson.decodeFromString<Member>(mEl.toString())
        } catch (ex: Exception) {
            return fail(s, "invalid_member")
        }
        val target = s.members.firstOrNull { it.deviceId == oldId } ?: return fail(s, "member_not_found")
        if (!target.active || target.settled) return fail(s, "member_not_found")
        if (!author.hasRole(Roles.GOVERNMENT) && author.hasRole(Roles.BANK) && target.hasRole(Roles.GOVERNMENT)) return fail(s, "forbidden")
        if (incoming.deviceId.isBlank() || incoming.sigPubKey.isBlank() || incoming.encPubKey.isBlank()) {
            return fail(s, "invalid_member_fields")
        }
        if (incoming.deviceId == oldId) return fail(s, "same_device")
        if (s.members.any { it.deviceId == incoming.deviceId }) return fail(s, "duplicate_device")
        if (s.members.any { it.sigPubKey == incoming.sigPubKey || it.encPubKey == incoming.encPubKey }) {
            return fail(s, "duplicate_key")
        }
        // Recovery never changes authority: the replacement keeps the target's role and profile.
        if (incoming.role != target.role) return fail(s, "invalid_role")
        val replacement = target.copy(
            deviceId = incoming.deviceId,
            sigPubKey = incoming.sigPubKey,
            encPubKey = incoming.encPubKey,
            active = true
        )
        var ns = remapMemberId(s, oldId, replacement)
        ns = addLedger(ns, e, "Acceso recuperado: ${target.name} (${target.role})", refId = incoming.deviceId)
        return ok(ns)
    }

    private fun remapMemberId(s: CountryState, oldId: String, replacement: Member): CountryState {
        val newId = replacement.deviceId
        fun rid(id: String): String = if (id == oldId) newId else id
        val members = s.members.map { if (it.deviceId == oldId) replacement else it }
        val accounts = s.accounts.entries.associate { (k, a) ->
            val nk = rid(k)
            nk to if (k == oldId) a.copy(deviceId = newId) else a
        }
        val maint = s.maintenanceAdjustments.mapKeys { rid(it.key) }
        val jobs = s.jobs.map { j ->
            j.copy(
                assigneeId = j.assigneeId?.let { rid(it) },
                createdBy = rid(j.createdBy),
                instances = j.instances.map { it.copy(minorId = rid(it.minorId)) }
            )
        }
        val fines = s.fines.map { it.copy(minorId = rid(it.minorId), createdBy = rid(it.createdBy)) }
        val pays = s.paymentRequests.map {
            it.copy(minorId = rid(it.minorId), govBy = rid(it.govBy), bankBy = rid(it.bankBy), settledBy = rid(it.settledBy))
        }
        val trs = s.transfers.map { it.copy(fromId = rid(it.fromId), toId = rid(it.toId)) }
        val trackers = s.monthTrackers.mapValues { (_, tr) ->
            tr.copy(perMinor = tr.perMinor.mapKeys { rid(it.key) })
        }
        val summaries = s.monthlySummaries.map { sum ->
            sum.copy(closedBy = rid(sum.closedBy), perMinor = sum.perMinor.map { it.copy(deviceId = rid(it.deviceId)) })
        }
        val ledger = s.ledger.map { it.copy(actorId = rid(it.actorId), refId = rid(it.refId)) }
        val plans = s.budgetPlans.mapValues { (_, p) -> p.copy(approvedBy = rid(p.approvedBy)) }
        return s.copy(
            createdBy = rid(s.createdBy), members = members, accounts = accounts,
            budgetPlans = plans, maintenanceAdjustments = maint, jobs = jobs, fines = fines,
            paymentRequests = pays, transfers = trs, monthTrackers = trackers,
            monthlySummaries = summaries, ledger = ledger
        )
    }

    /**
     * Government removes an active member. Their free balance is either erased or returned to
     * the country's available budget. Pending payments/transfers/jobs/open fines must be resolved
     * first so no reservation or obligation is lost.
     */
    private fun deleteMember(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val memberId = e.payload.reqStr("memberId") ?: return fail(s, "missing_memberId")
        val target = s.members.firstOrNull { it.deviceId == memberId && it.active } ?: return fail(s, "member_not_found")
        if (target.deviceId == e.authorDeviceId) return fail(s, "cannot_delete_self")
        if (target.hasRole(Roles.GOVERNMENT) && s.members.count { it.hasRole(Roles.GOVERNMENT) && it.active } <= 1) {
            return fail(s, "last_government")
        }
        val moneyAction = e.payload.reqStr("moneyAction") ?: return fail(s, "missing_money_action")
        if (moneyAction !in listOf("erase", "budget")) return fail(s, "invalid_money_action")
        val acc = s.accounts[memberId]
        val free = acc?.freeCents ?: 0L
        val reserved = acc?.reservedCents ?: 0L
        val pendingPayment = s.paymentRequests.any {
            it.minorId == memberId && it.status in listOf(PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY)
        }
        val pendingTransfer = s.transfers.any {
            (it.fromId == memberId || it.toId == memberId) && it.status == "REQUESTED"
        }
        val activeJob = s.jobs.any { j ->
            j.active && !j.cancelled && (j.assigneeId == memberId ||
                j.instances.any { it.minorId == memberId && it.status in listOf(InstanceStatus.ACCEPTED, InstanceStatus.COMPLETED, InstanceStatus.CONFIRMED) })
        }
        val openFine = s.fines.any {
            it.minorId == memberId && it.status in listOf(FineStatus.PENDING, FineStatus.APPEAL_PENDING, FineStatus.ACCEPTED, FineStatus.DECIDED)
        }
        if (reserved > 0 || pendingPayment || pendingTransfer || activeJob || openFine) return fail(s, "member_has_pending")

        var ns = s.copy(
            members = s.members.filter { it.deviceId != memberId },
            accounts = s.accounts - memberId,
            maintenanceAdjustments = s.maintenanceAdjustments - memberId
        )
        if (moneyAction == "budget" && free > 0) {
            ns = ns.copy(budgetAvailableCents = ns.budgetAvailableCents + free)
        }
        val moneyText = when {
            free <= 0 -> "sin saldo"
            moneyAction == "budget" -> "retribuido al presupuesto ${money(free, s.currency)}"
            else -> "eliminado ${money(free, s.currency)}"
        }
        ns = addLedger(ns, e, "Miembro eliminado: ${target.name} (${target.role}) · dinero $moneyText", free, refId = memberId)
        return ok(ns)
    }

    private fun approveAppUpdate(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val versionCode = e.payload.long("versionCode") ?: return fail(s, "missing_versionCode")
        if (versionCode <= 0 || versionCode > 1_000_000L) return fail(s, "invalid_version")
        val versionName = e.payload.reqStr("versionName")?.trim() ?: return fail(s, "missing_versionName")
        if (versionName.length > 40) return fail(s, "invalid_version")
        val apkUrl = e.payload.reqStr("apkUrl")?.trim() ?: return fail(s, "missing_apkUrl")
        if (!apkUrl.startsWith("https://github.com/") || apkUrl.length > 500) return fail(s, "invalid_apk_url")
        val sha256 = e.payload.reqStr("sha256")?.trim()?.lowercase() ?: return fail(s, "missing_sha256")
        if (!Regex("[0-9a-f]{64}").matches(sha256)) return fail(s, "invalid_sha256")
        val currentApproved = s.approvedUpdate?.versionCode ?: 0L
        if (versionCode < currentApproved) return fail(s, "old_update_version")
        val required = e.payload.bool("required") ?: false
        val notes = e.payload.str("notes").trim()
        if (notes.length > 500) return fail(s, "note_too_long")
        val update = ApprovedUpdate(
            versionCode = versionCode, versionName = versionName, apkUrl = apkUrl, sha256 = sha256,
            required = required, notes = notes, approvedBy = e.authorDeviceId, approvedAt = e.createdAt
        )
        val ns = addLedger(
            s.copy(approvedUpdate = update),
            e,
            "Actualización de app anunciada por Gobierno: $versionName (código $versionCode" + (if (required) ", obligatoria" else ", opcional") + ")",
            refId = versionName
        )
        return ok(ns)
    }

    private fun cancelAppUpdate(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val old = s.approvedUpdate ?: return fail(s, "no_update")
        val ns = addLedger(s.copy(approvedUpdate = null), e, "Anuncio de actualización retirado por Gobierno: ${old.versionName}", refId = old.versionName)
        return ok(ns)
    }

    private fun reportAppUpdateStatus(s: CountryState, e: EventInput): ReduceOutcome {
        val author = member(s, e.authorDeviceId) ?: return fail(s, "author_not_member")
        if (author.role == Roles.OBSERVER) return fail(s, "forbidden")
        val versionCode = e.payload.long("versionCode") ?: return fail(s, "missing_versionCode")
        if (versionCode < 0 || versionCode > 1_000_000L) return fail(s, "invalid_version")
        val versionName = e.payload.str("versionName").trim().take(40)
        val status = e.payload.reqStr("status") ?: return fail(s, "missing_status")
        if (status !in listOf("DOWNLOADING", "READY", "INSTALLED", "FAILED")) return fail(s, "invalid_status")
        val detail = e.payload.str("detail").trim().take(200)
        val report = AppUpdateReport(versionCode, versionName, status, detail, e.createdAt)
        return ok(s.copy(appUpdates = s.appUpdates + (author.deviceId to report)))
    }

    // ---- government rules ------------------------------------------------
    private fun setRules(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val tax = e.payload.long("taxBps") ?: return fail(s, "missing_taxBps")
        val maint = e.payload.long("maintenanceBps") ?: return fail(s, "missing_maintenanceBps")
        if (tax !in 0..BPS || maint !in 0..BPS || tax + maint > BPS) return fail(s, "invalid_rates")
        if (s.maintenanceAdjustments.values.any { tax + maint + it > BPS }) return fail(s, "adjustment_exceeds_limit")
        var ns = s.copy(taxBps = tax, maintenanceBps = maint)
        ns = addLedger(ns, e, "Reglas: impuesto ${tax / 100.0}%, manutención ${maint / 100.0}%")
        return ok(ns)
    }

    private fun adjustMaintenance(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val minorId = e.payload.reqStr("minorId") ?: return fail(s, "missing_minorId")
        val extra = e.payload.long("extraBps") ?: return fail(s, "missing_extraBps")
        if (activeMinor(s, minorId) == null) return fail(s, "minor_not_found")
        if (extra !in 0..BPS) return fail(s, "invalid_extraBps")
        if (s.taxBps + s.maintenanceBps + extra > BPS) return fail(s, "exceeds_limit")
        val adj = s.maintenanceAdjustments.toMutableMap()
        if (extra == 0L) adj.remove(minorId) else adj[minorId] = extra
        var ns = s.copy(maintenanceAdjustments = adj)
        ns = addLedger(ns, e, "Ajuste de manutención a $minorId: ${extra / 100.0}%", refId = minorId)
        return ok(ns)
    }

    private fun setInflation(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val bps = e.payload.long("bps") ?: return fail(s, "missing_bps")
        val reason = e.payload.reqStr("reason") ?: return fail(s, "missing_reason")
        val reviewAt = e.payload.long("reviewAt") ?: 0L
        if (bps !in 0..BPS) return fail(s, "invalid_bps")
        var ns = s.copy(inflationBps = bps, inflationReason = reason, inflationReviewAt = reviewAt)
        ns = addLedger(ns, e, "Inflación fijada en ${bps / 100.0}%: $reason")
        return ok(ns)
    }

    private fun clearInflation(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        var ns = s.copy(inflationBps = 0, inflationReason = "", inflationReviewAt = 0)
        ns = addLedger(ns, e, "Inflación retirada")
        return ok(ns)
    }

    private fun setRetribution(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val enabled = e.payload.bool("enabled") ?: return fail(s, "missing_enabled")
        var ns = s.copy(goodCitizenEnabled = enabled)
        ns = addLedger(ns, e, if (enabled) "Retribución de buen ciudadano activada" else "Retribución de buen ciudadano desactivada")
        return ok(ns)
    }

    /**
     * Government approves (or updates) the current month's spending plan.
     * It is an authorization + informational snapshot: it never moves money.
     * The single available-budget fund is fed by Bank cash income (cash.move IN)
     * and by taxes/maintenance/fines; whatever is unspent carries over automatically.
     */
    private fun approveBudget(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        // Government may only approve a plan once Bank has registered real cash and it has
        // converted into a positive available budget. Never approve an empty (0) budget.
        if (s.cajaCents <= 0L) return fail(s, "no_cash_for_budget")
        if (s.budgetAvailableCents <= 0L) return fail(s, "budget_empty")
        val month = e.payload.reqStr("month") ?: return fail(s, "missing_month")
        val current = monthKey(e.createdAt, s.timezone)
        if (month != current) return fail(s, "month_mismatch")
        if (!Regex("\\d{4}-\\d{2}").matches(month)) return fail(s, "invalid_month")
        val projected = e.payload.long("projectedIncomeCents") ?: 0L
        if (projected < 0) return fail(s, "invalid_amount")
        val note = e.payload.str("note").trim()
        if (note.length > 280) return fail(s, "note_too_long")
        val plan = BudgetPlan(
            month = month,
            approvedAt = e.createdAt,
            approvedBy = e.authorDeviceId,
            availableAtApprovalCents = s.budgetAvailableCents,
            committedAtApprovalCents = s.budgetCommittedCents,
            projectedIncomeCents = projected,
            note = note
        )
        val renewing = s.approvedMonth == month || s.budgetPlans.containsKey(month)
        var ns = s.copy(approvedMonth = month, budgetPlans = s.budgetPlans + (month to plan))
        ns = addLedger(
            ns,
            e,
            (if (renewing) "Plan de presupuesto actualizado para $month" else "Presupuesto aprobado para $month") +
                " (disponible ${money(s.budgetAvailableCents, s.currency)}, comprometido ${money(s.budgetCommittedCents, s.currency)}, proyectado ${money(projected, s.currency)})",
            refId = month
        )
        return ok(ns)
    }

    // ---- jobs ------------------------------------------------------------
    private fun publishJob(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        if (s.jobs.any { it.id == id || it.seriesId == id }) return fail(s, "duplicate_job")
        val title = e.payload.reqStr("title") ?: return fail(s, "missing_title")
        val base = e.payload.long("baseCents") ?: return fail(s, "missing_baseCents")
        if (base <= 0) return fail(s, "invalid_base")
        val open = e.payload.bool("open") ?: false
        val plazas = e.payload.int("plazas") ?: 1
        if (plazas < 1 || plazas > 1000) return fail(s, "invalid_plazas")
        val payMode = e.payload.reqStr("payMode") ?: "PAYROLL"
        if (payMode !in listOf("DIRECT", "PAYROLL")) return fail(s, "invalid_paymode")
        val payDay = e.payload.int("payDay") ?: 0
        if (payDay !in 0..7) return fail(s, "invalid_payday")
        val maxPerMinor = e.payload.int("maxPerMinor") ?: 1
        if (maxPerMinor < 1 || maxPerMinor > 1000) return fail(s, "invalid_max_per_minor")
        val repeatDays = (e.payload["repeatDays"] as? JsonArray)?.mapNotNull {
            (it as? JsonPrimitive)?.intOrNull
        }?.filter { it in 1..7 }?.distinct()?.sorted().orEmpty()
        val deadlineAt = e.payload.long("deadlineAt") ?: 0L
        val assignee = e.payload.str("assigneeId").takeIf { it.isNotBlank() }
        if (!open) {
            if (assignee == null || activeMinor(s, assignee) == null) return fail(s, "invalid_assignee")
        }
        val zone = zoneOf(s.timezone)
        val baseDate = Instant.ofEpochMilli(e.createdAt).atZone(zone).toLocalDate()
        val occurrences: List<Pair<String, Long>> = if (repeatDays.isEmpty()) {
            listOf("" to deadlineAt)
        } else {
            recurringDates(e.createdAt, repeatDays, s.timezone).map { dateLabel ->
                val date = LocalDate.parse(dateLabel)
                dateLabel to date.atTime(23, 59, 59).atZone(zone).toInstant().toEpochMilli()
            }
        }
        val perCommit = if (open) base * plazas.toLong() else base
        val totalCommit = try {
            Math.multiplyExact(perCommit, occurrences.size.toLong())
        } catch (_: ArithmeticException) {
            return fail(s, "overflow")
        }
        if (s.approvedMonth != monthKey(e.createdAt, s.timezone)) return fail(s, "budget_not_approved")
        if (s.budgetAvailableCents < totalCommit) return fail(s, "insufficient_budget")
        val newJobs = occurrences.mapIndexed { idx, (dateLabel, deadline) ->
            val jid = if (occurrences.size == 1 && dateLabel.isBlank()) id else "$id-" + dateLabel.ifBlank { (idx + 1).toString() }
            Job(
                id = jid, title = title, description = e.payload.str("description"),
                baseCents = base, open = open, assigneeId = if (open) null else assignee,
                plazas = if (open) plazas else 1, instances = emptyList(), active = true, cancelled = false,
                createdBy = e.authorDeviceId, createdAt = e.createdAt, deadlineAt = deadline,
                captureTaxBps = s.taxBps, captureMaintenanceBps = s.maintenanceBps,
                committedCents = perCommit,
                payMode = payMode, payDay = payDay, repeatDays = repeatDays,
                maxPerMinor = maxPerMinor,
                seriesId = if (repeatDays.isNotEmpty()) id else ""
            )
        }
        var ns = s.copy(
            jobs = s.jobs + newJobs,
            budgetAvailableCents = s.budgetAvailableCents - totalCommit,
            budgetCommittedCents = s.budgetCommittedCents + totalCommit
        )
        if (!coverageOk(ns, effectiveRatePpm(s, e.createdAt))) return fail(s, "coverage_below_100")
        val desc = if (repeatDays.isNotEmpty()) {
            "Trabajos publicados: $title (${occurrences.size} fecha(s): " + occurrences.joinToString(", ") { it.first } + ", comprometido ${money(totalCommit, s.currency)})"
        } else {
            "Trabajo publicado: $title (comprometido ${money(totalCommit, s.currency)})"
        }
        ns = addLedger(ns, e, desc, totalCommit, refId = id)
        return ok(ns)
    }

    private fun acceptJob(s: CountryState, e: EventInput): ReduceOutcome {
        if (activeMinor(s, e.authorDeviceId) == null) return fail(s, "forbidden")
        val jobId = e.payload.reqStr("jobId") ?: return fail(s, "missing_jobId")
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return fail(s, "job_not_found")
        if (!job.active || job.cancelled) return fail(s, "job_inactive")
        if (job.deadlineAt > 0 && e.createdAt > job.deadlineAt) return fail(s, "job_expired")
        // COMPLETED does not block another attempt today (only an in-progress one or a pending payroll confirmation does).
        val activeStatuses = listOf(InstanceStatus.ACCEPTED, InstanceStatus.CONFIRMED)
        val hasActive = job.instances.any { it.minorId == e.authorDeviceId && it.status in activeStatuses }
        // maxPerMinor applies per day/occurrence: each dated job occurrence is one day, so count
        // non-rejected instances of this same occurrence for the minor.
        val doneToday = job.instances.count { it.minorId == e.authorDeviceId && it.status != InstanceStatus.REJECTED }
        if (!job.open) {
            if (job.assigneeId != e.authorDeviceId) return fail(s, "not_assigned")
            if (hasActive || doneToday >= job.maxPerMinor.coerceAtLeast(1)) return fail(s, "already_has_instance")
        } else {
            if (hasActive) return fail(s, "already_active_instance")
            val consumed = job.instances.count { it.status != InstanceStatus.REJECTED }
            if (consumed >= job.plazas) return fail(s, "no_plazas")
            if (doneToday >= job.maxPerMinor.coerceAtLeast(1)) return fail(s, "max_instances_reached")
        }
        val inst = JobInstance(id = e.eventId, minorId = e.authorDeviceId, status = InstanceStatus.ACCEPTED, acceptedAt = e.createdAt)
        val nj = job.copy(instances = job.instances + inst)
        var ns = s.copy(jobs = s.jobs.map { if (it.id == jobId) nj else it })
        ns = addLedger(ns, e, "Trabajo aceptado: ${job.title}", refId = jobId)
        return ok(ns)
    }

    private fun completeJob(s: CountryState, e: EventInput): ReduceOutcome {
        val jobId = e.payload.reqStr("jobId") ?: return fail(s, "missing_jobId")
        val instId = e.payload.reqStr("instanceId") ?: return fail(s, "missing_instanceId")
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return fail(s, "job_not_found")
        val inst = job.instances.firstOrNull { it.id == instId } ?: return fail(s, "instance_not_found")
        if (inst.minorId != e.authorDeviceId || activeMinor(s, e.authorDeviceId) == null) return fail(s, "forbidden")
        if (inst.status != InstanceStatus.ACCEPTED) return fail(s, "invalid_status")
        val ni = inst.copy(status = InstanceStatus.COMPLETED, completedAt = e.createdAt, note = e.payload.str("note"))
        val nj = job.copy(instances = job.instances.map { if (it.id == instId) ni else it })
        var ns = s.copy(jobs = s.jobs.map { if (it.id == jobId) nj else it })
        ns = addLedger(ns, e, "Trabajo completado: ${job.title}", refId = jobId)
        return ok(ns)
    }

    private fun confirmJob(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val jobId = e.payload.reqStr("jobId") ?: return fail(s, "missing_jobId")
        val instId = e.payload.reqStr("instanceId") ?: return fail(s, "missing_instanceId")
        val percent = e.payload.int("percent") ?: return fail(s, "missing_percent")
        if (percent !in 1..100) return fail(s, "invalid_percent")
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return fail(s, "job_not_found")
        val inst = job.instances.firstOrNull { it.id == instId } ?: return fail(s, "instance_not_found")
        if (inst.status != InstanceStatus.COMPLETED) return fail(s, "invalid_status")
        val tax = job.captureTaxBps
        val extra = s.maintenanceAdjustments[inst.minorId] ?: 0L
        val maint = min(BPS - tax, job.captureMaintenanceBps + extra).coerceAtLeast(0)
        var payAt = 0L
        if (job.payMode == "PAYROLL" && job.payDay in 1..7) {
            val zone = zoneOf(s.timezone)
            val baseDate = Instant.ofEpochMilli(e.createdAt).atZone(zone).toLocalDate()
            payAt = nextDateForDay(baseDate, job.payDay).atStartOfDay(zone).toInstant().toEpochMilli()
        }
        val ni = inst.copy(
            status = InstanceStatus.CONFIRMED, percent = percent,
            confirmReason = e.payload.str("reason"), confirmedAt = e.createdAt,
            payAt = payAt,
            inflationBps = s.inflationBps, taxBps = tax, maintenanceBps = maint
        )
        val nj = job.copy(instances = job.instances.map { if (it.id == instId) ni else it })
        var ns = s.copy(jobs = s.jobs.map { if (it.id == jobId) nj else it })
        if (job.payMode == "DIRECT") {
            // Direct payment: Government approval pays the minor immediately in this same event.
            return settlePayrollInstance(ns, jobId, instId, e, direct = true)
        }
        ns = addLedger(ns, e, "Trabajo confirmado al $percent%: ${job.title}" + if (payAt > 0) " (nómina programada ${java.time.LocalDate.ofInstant(Instant.ofEpochMilli(payAt), zoneOf(s.timezone))})" else "", refId = jobId)
        return ok(ns)
    }

    /** Shared payroll/direct payout: computes gross/tax/maintenance/free, releases committed budget, pays real cash and credits the minor. */
    private fun settlePayrollInstance(s: CountryState, jobId: String, instId: String, e: EventInput, direct: Boolean): ReduceOutcome {
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return fail(s, "job_not_found")
        val inst = job.instances.firstOrNull { it.id == instId } ?: return fail(s, "instance_not_found")
        if (inst.status != InstanceStatus.CONFIRMED) return fail(s, "invalid_status")
        val base = job.baseCents
        val gross = mulDiv3HalfUp(base, inst.percent.toLong(), BPS - inst.inflationBps, 100 * BPS)
        var tax = mulDivHalfUp(gross, inst.taxBps, BPS)
        if (tax > gross) tax = gross
        var maint = mulDivHalfUp(gross, inst.maintenanceBps, BPS)
        if (tax + maint > gross) maint = gross - tax
        val free = gross - tax - maint
        val rate = effectiveRatePpm(s, e.createdAt)
        if (rate <= 0) return fail(s, "invalid_rate")
        val real = countryToRealCents(gross, rate)
        if (real > s.cajaCents) return fail(s, "insufficient_cash")
        var ns = s.copy(
            budgetCommittedCents = max(0, s.budgetCommittedCents - base),
            budgetAvailableCents = s.budgetAvailableCents + (base - gross) + tax + maint,
            cajaCents = s.cajaCents - real
        )
        val nj = job.copy(
            instances = job.instances.map {
                if (it.id == instId) it.copy(
                    status = InstanceStatus.PAID, issuedAt = e.createdAt,
                    grossCents = gross, taxCents = tax, maintenanceCents = maint, freeCents = free
                ) else it
            },
            committedCents = max(0, job.committedCents - base)
        )
        ns = ns.copy(jobs = ns.jobs.map { if (it.id == jobId) nj else it })
        val (credited, _) = creditFreeWithDebtRule(ns, inst.minorId, free)
        ns = credited
        val month = monthKey(e.createdAt, s.timezone)
        ns = updateMinorStats(ns, month, inst.minorId) {
            it.copy(
                grossCents = it.grossCents + gross, taxCents = it.taxCents + tax,
                maintenanceCents = it.maintenanceCents + maint, freeCreditedCents = it.freeCreditedCents + free
            )
        }
        if (!coverageOk(ns, rate)) return fail(s, "coverage_below_100")
        val label = if (direct) "Pago directo" else "Nómina pagada"
        ns = addLedger(ns, e, "$label: ${job.title} (bruto ${money(gross, s.currency)}, impuesto ${money(tax, s.currency)}, manutención ${money(maint, s.currency)}, libre ${money(free, s.currency)})", free, refId = instId)
        return ok(ns)
    }

    private fun rejectJob(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val jobId = e.payload.reqStr("jobId") ?: return fail(s, "missing_jobId")
        val instId = e.payload.reqStr("instanceId") ?: return fail(s, "missing_instanceId")
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return fail(s, "job_not_found")
        val inst = job.instances.firstOrNull { it.id == instId } ?: return fail(s, "instance_not_found")
        if (inst.status != InstanceStatus.ACCEPTED && inst.status != InstanceStatus.COMPLETED) return fail(s, "invalid_status")
        val base = job.baseCents
        val release = releasableCommitment(s, min(base, job.committedCents))
        val ni = inst.copy(status = InstanceStatus.REJECTED, confirmReason = e.payload.str("reason"))
        val nj = job.copy(
            instances = job.instances.map { if (it.id == instId) ni else it },
            committedCents = max(0, job.committedCents - release)
        )
        var ns = s.copy(
            jobs = s.jobs.map { if (it.id == jobId) nj else it },
            budgetCommittedCents = max(0, s.budgetCommittedCents - release),
            budgetAvailableCents = s.budgetAvailableCents + release
        )
        ns = addLedger(ns, e, "Trabajo rechazado: ${job.title}", base, refId = jobId)
        return ok(ns)
    }

    private fun cancelJob(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val jobId = e.payload.reqStr("jobId") ?: return fail(s, "missing_jobId")
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return fail(s, "job_not_found")
        if (!job.active || job.cancelled) return fail(s, "job_inactive")
        // Worked/completed jobs are historical accounting records: never cancel or delete them.
        if (job.instances.any { it.status != InstanceStatus.REJECTED }) return fail(s, "job_has_active_instances")
        val release = releasableCommitment(s, job.committedCents)
        val nj = job.copy(active = false, cancelled = true, committedCents = 0)
        // Cancelled jobs are not completed jobs; keep them only as internal tombstones (hidden from lists
        // and not added to the ledger/history, as requested). Release is capped by actual committed budget.
        val ns = s.copy(
            jobs = s.jobs.map { if (it.id == jobId) nj else it },
            budgetCommittedCents = max(0, s.budgetCommittedCents - release),
            budgetAvailableCents = s.budgetAvailableCents + release
        )
        return ok(ns)
    }

    /** GOV removes a job that has no real work (only rejected instances or none). Releases its commitment. */
    private fun deleteJob(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val jobId = e.payload.reqStr("jobId") ?: return fail(s, "missing_jobId")
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return fail(s, "job_not_found")
        if (job.instances.any { it.status != InstanceStatus.REJECTED }) return fail(s, "job_has_work")
        val release = if (job.active && !job.cancelled) releasableCommitment(s, job.committedCents) else 0L
        // Deleted jobs disappear completely from the app and are not written to the ledger/history.
        // Never returns more than the country actually had committed (cannot create money).
        val ns = s.copy(
            jobs = s.jobs.filter { it.id != jobId },
            budgetCommittedCents = max(0, s.budgetCommittedCents - release),
            budgetAvailableCents = s.budgetAvailableCents + release
        )
        return ok(ns)
    }

    private fun issuePayroll(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val jobId = e.payload.reqStr("jobId") ?: return fail(s, "missing_jobId")
        val instId = e.payload.reqStr("instanceId") ?: return fail(s, "missing_instanceId")
        val job = s.jobs.firstOrNull { it.id == jobId } ?: return fail(s, "job_not_found")
        val inst = job.instances.firstOrNull { it.id == instId } ?: return fail(s, "instance_not_found")
        if (inst.status != InstanceStatus.CONFIRMED) return fail(s, "invalid_status")
        if (job.payMode == "PAYROLL" && inst.payAt > 0 && e.createdAt < inst.payAt) return fail(s, "payroll_not_due")
        return settlePayrollInstance(s, jobId, instId, e, direct = false)
    }

    // ---- fines -----------------------------------------------------------
    private fun createFine(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        if (s.fines.any { it.id == id }) return fail(s, "duplicate_fine")
        val minorId = e.payload.reqStr("minorId") ?: return fail(s, "missing_minorId")
        if (activeMinor(s, minorId) == null) return fail(s, "minor_not_found")
        val title = e.payload.reqStr("title") ?: return fail(s, "missing_title")
        val reason = e.payload.reqStr("reason") ?: return fail(s, "missing_reason")
        val amount = e.payload.long("amountCents") ?: return fail(s, "missing_amountCents")
        if (amount <= 0) return fail(s, "invalid_amount")
        val fine = Fine(
            id = id, minorId = minorId, title = title, amountCents = amount,
            reason = reason, createdAt = e.createdAt, createdBy = e.authorDeviceId
        )
        var ns = s.copy(fines = s.fines + fine)
        val month = monthKey(e.createdAt, s.timezone)
        ns = updateMinorStats(ns, month, minorId) { it.copy(finesCreated = it.finesCreated + 1) }
        ns = addLedger(ns, e, "Multa creada para ${s.members.firstOrNull { it.deviceId == minorId }?.name ?: minorId}: $title (${money(amount, s.currency)})", amount, refId = id)
        return ok(ns)
    }

    private fun acceptFine(s: CountryState, e: EventInput): ReduceOutcome {
        val fineId = e.payload.reqStr("fineId") ?: return fail(s, "missing_fineId")
        val fine = s.fines.firstOrNull { it.id == fineId } ?: return fail(s, "fine_not_found")
        if (!isMinorAuthor(s, e, fine.minorId) || fine.status != FineStatus.PENDING) return fail(s, "forbidden_or_status")
        val acc = account(s, fine.minorId)
        val pay = min(fine.amountCents, mulDivHalfUp(acc.freeCents, 80, 100))
        val debt = fine.amountCents - pay
        val nf = fine.copy(
            paidCents = fine.paidCents + pay, debtCents = debt,
            status = if (debt == 0L) FineStatus.CLOSED else FineStatus.ACCEPTED,
            resolvedAt = if (debt == 0L) e.createdAt else fine.resolvedAt
        )
        var ns = s.copy(
            fines = s.fines.map { if (it.id == fineId) nf else it },
            budgetAvailableCents = s.budgetAvailableCents + pay
        )
        ns = withAccount(ns, acc.copy(freeCents = acc.freeCents - pay))
        ns = addLedger(ns, e, "Multa aceptada: ${fine.title} (pagado ${money(pay, s.currency)}, deuda ${money(debt, s.currency)})", pay, refId = fineId)
        return ok(ns)
    }

    private fun appealFine(s: CountryState, e: EventInput): ReduceOutcome {
        val fineId = e.payload.reqStr("fineId") ?: return fail(s, "missing_fineId")
        val fine = s.fines.firstOrNull { it.id == fineId } ?: return fail(s, "fine_not_found")
        if (!isMinorAuthor(s, e, fine.minorId) || fine.status != FineStatus.PENDING) return fail(s, "forbidden_or_status")
        val cost = mulDivHalfUp(fine.amountCents, s.taxBps, 20_000)
        val acc = account(s, fine.minorId)
        if (acc.freeCents < cost) return fail(s, "insufficient_free")
        val nf = fine.copy(status = FineStatus.APPEAL_PENDING, appealCostCents = cost, appealOpenedAt = e.createdAt)
        var ns = s.copy(
            fines = s.fines.map { if (it.id == fineId) nf else it },
            budgetAvailableCents = s.budgetAvailableCents + cost
        )
        ns = withAccount(ns, acc.copy(freeCents = acc.freeCents - cost))
        ns = addLedger(ns, e, "Apelación abierta: ${fine.title} (costo ${money(cost, s.currency)})", cost, refId = fineId)
        return ok(ns)
    }

    private fun resolveAppeal(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val fineId = e.payload.reqStr("fineId") ?: return fail(s, "missing_fineId")
        val fine = s.fines.firstOrNull { it.id == fineId } ?: return fail(s, "fine_not_found")
        if (fine.status != FineStatus.APPEAL_PENDING) return fail(s, "not_in_appeal")
        val outcome = e.payload.reqStr("outcome") ?: return fail(s, "missing_outcome")
        if (outcome !in listOf("ACCEPT", "REDUCE", "DENY")) return fail(s, "invalid_outcome")
        val extraBps = if (outcome == "DENY") 9000L else (e.payload.long("extraBps") ?: 0L)
        if (outcome != "DENY" && extraBps !in 0..8900) return fail(s, "invalid_extraBps")
        val extra = mulDivHalfUp(fine.amountCents, extraBps, BPS)
        val acc = account(s, fine.minorId)
        val pay = min(extra, acc.freeCents)
        val debt = extra - pay
        val nf = fine.copy(
            paidCents = fine.paidCents + pay, debtCents = debt,
            status = if (debt == 0L) FineStatus.CLOSED else FineStatus.DECIDED,
            resolution = outcome, resolvedAt = e.createdAt
        )
        var ns = s.copy(
            fines = s.fines.map { if (it.id == fineId) nf else it },
            budgetAvailableCents = s.budgetAvailableCents + pay
        )
        ns = withAccount(ns, acc.copy(freeCents = acc.freeCents - pay))
        ns = addLedger(ns, e, "Apelación resuelta ($outcome): ${fine.title} (cobro ${money(pay, s.currency)}, deuda ${money(debt, s.currency)})", pay, refId = fineId)
        return ok(ns)
    }

    private fun indultoFine(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val fineId = e.payload.reqStr("fineId") ?: return fail(s, "missing_fineId")
        val fine = s.fines.firstOrNull { it.id == fineId } ?: return fail(s, "fine_not_found")
        val full = e.payload.bool("full") ?: return fail(s, "missing_full")
        val reason = e.payload.str("reason")
        val nf: Fine = if (full) {
            fine.copy(debtCents = 0, status = FineStatus.CLOSED, resolution = "INDULTO_TOTAL", resolvedAt = e.createdAt)
        } else {
            val newAmount = e.payload.long("newAmountCents") ?: return fail(s, "missing_newAmountCents")
            if (newAmount <= 0 || newAmount > fine.amountCents) return fail(s, "invalid_newAmount")
            when (fine.status) {
                FineStatus.PENDING -> fine.copy(amountCents = newAmount)
                FineStatus.APPEAL_PENDING -> fine.copy(
                    amountCents = newAmount, debtCents = 0, status = FineStatus.CLOSED,
                    resolution = "INDULTO_PARCIAL", resolvedAt = e.createdAt
                )
                FineStatus.ACCEPTED, FineStatus.DECIDED -> {
                    val debt = max(0, newAmount - fine.paidCents)
                    if (debt == 0L) fine.copy(
                        amountCents = newAmount, debtCents = 0, status = FineStatus.CLOSED,
                        resolution = "INDULTO_PARCIAL", resolvedAt = e.createdAt
                    ) else fine.copy(amountCents = newAmount, debtCents = debt)
                }
                else -> return fail(s, "fine_already_closed")
            }
        }
        var ns = s.copy(fines = s.fines.map { if (it.id == fineId) nf else it })
        ns = addLedger(ns, e, (if (full) "Indulto total" else "Reducción del indulto") + ": ${fine.title} ${if (reason.isNotBlank()) "($reason)" else ""}", refId = fineId)
        return ok(ns)
    }

    private fun payFine(s: CountryState, e: EventInput): ReduceOutcome {
        val fineId = e.payload.reqStr("fineId") ?: return fail(s, "missing_fineId")
        val fine = s.fines.firstOrNull { it.id == fineId } ?: return fail(s, "fine_not_found")
        if (!isMinorAuthor(s, e, fine.minorId)) return fail(s, "forbidden")
        if (fine.debtCents <= 0) return fail(s, "no_debt")
        val wanted = e.payload.long("amountCents") ?: return fail(s, "missing_amountCents")
        if (wanted <= 0) return fail(s, "invalid_amount")
        val acc = account(s, fine.minorId)
        val pay = min(wanted, min(fine.debtCents, acc.freeCents))
        if (pay <= 0) return fail(s, "insufficient_free")
        val newDebt = fine.debtCents - pay
        val nf = fine.copy(
            debtCents = newDebt, paidCents = fine.paidCents + pay,
            status = if (newDebt == 0L) FineStatus.CLOSED else fine.status,
            resolvedAt = if (newDebt == 0L) e.createdAt else fine.resolvedAt
        )
        var ns = s.copy(
            fines = s.fines.map { if (it.id == fineId) nf else it },
            budgetAvailableCents = s.budgetAvailableCents + pay
        )
        ns = withAccount(ns, acc.copy(freeCents = acc.freeCents - pay))
        ns = addLedger(ns, e, "Pago voluntario de multa: ${fine.title} (${money(pay, s.currency)})", pay, refId = fineId)
        return ok(ns)
    }

    // ---- payment requests ------------------------------------------------

    /** Validates dynamic method form values; shared with the UI before proposing. */
    fun paymentFieldsError(method: PaymentMethod, fields: Map<String, String>): String? {
        val defs = method.formFields()
        val cleaned = fields.mapValues { it.value.trim() }.filterValues { it.isNotBlank() }
        for (f in defs) {
            val v = cleaned[f.key].orEmpty()
            val max = if (f.type == PaymentFieldType.PHOTO) 40_000 else 500
            if (v.length > max) return "invalid_field_value"
            if (f.required && v.isBlank()) return "missing_payment_field"
        }
        val hasPixCode = defs.any { it.key == "pix_code" }
        val hasPixQr = defs.any { it.key == "pix_qr" }
        if (hasPixCode && hasPixQr && cleaned["pix_code"].isNullOrBlank() && cleaned["pix_qr"].isNullOrBlank()) {
            return "missing_pix_data"
        }
        if (defs.isNotEmpty() && method.requiresAnyValue() && cleaned.isEmpty()) return "missing_payment_field"
        return null
    }

    private fun stripPaymentPhotos(req: PaymentRequest): PaymentRequest {
        val photoKeys = req.fieldDefs.filter { it.type == PaymentFieldType.PHOTO }.map { it.key }.toSet()
        if (photoKeys.isEmpty() || req.fields.keys.none { it in photoKeys }) return req
        return req.copy(fields = req.fields.filterKeys { it !in photoKeys })
    }

    private fun requestPayment(s: CountryState, e: EventInput): ReduceOutcome {
        if (activeMinor(s, e.authorDeviceId) == null) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        if (s.paymentRequests.any { it.id == id }) return fail(s, "duplicate_request")
        val amount = e.payload.long("amountCents") ?: return fail(s, "missing_amountCents")
        if (amount <= 0) return fail(s, "invalid_amount")
        val method = e.payload.reqStr("method") ?: return fail(s, "missing_method")
        val concept = e.payload.reqStr("concept") ?: return fail(s, "missing_concept")
        val methodDef = s.paymentMethods.firstOrNull { it.name == method }
        if (s.paymentMethods.isNotEmpty() && (methodDef == null || !methodDef.active)) return fail(s, "inactive_method")
        if (hasBlockingFine(s, e.authorDeviceId)) return fail(s, "blocking_fine")
        val acc = account(s, e.authorDeviceId)
        if (acc.freeCents < amount) return fail(s, "insufficient_free")
        val effectiveMethod = methodDef ?: PaymentMethod(method)
        val fieldDefs = effectiveMethod.formFields()
        val incoming = e.payload["fields"] as? JsonObject
        val values = mutableMapOf<String, String>()
        for (f in fieldDefs) {
            val v = (incoming?.get(f.key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (v.isNotBlank()) values[f.key] = v
        }
        val fieldErr = paymentFieldsError(effectiveMethod, values)
        if (fieldErr != null) return fail(s, fieldErr)
        val req = PaymentRequest(
            id = id, minorId = e.authorDeviceId, amountCents = amount, method = method,
            concept = concept, details = e.payload.str("details"),
            fields = values, fieldDefs = fieldDefs, status = PaymentStatus.REQUESTED,
            createdAt = e.createdAt
        )
        var ns = s.copy(paymentRequests = s.paymentRequests + req)
        ns = withAccount(ns, acc.copy(freeCents = acc.freeCents - amount, reservedCents = acc.reservedCents + amount))
        ns = addLedger(ns, e, "Solicitud de pago creada: $concept (${money(amount, s.currency)} reservado)", amount, refId = id)
        return ok(ns)
    }

    private fun cancelPayment(s: CountryState, e: EventInput): ReduceOutcome {
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        val req = s.paymentRequests.firstOrNull { it.id == id } ?: return fail(s, "request_not_found")
        if (req.minorId != e.authorDeviceId || activeMinor(s, e.authorDeviceId) == null) return fail(s, "forbidden")
        // Once Government approves the payment the minor can only follow its result; no cancel.
        if (req.status != PaymentStatus.REQUESTED) return fail(s, "invalid_status")
        val acc = account(s, req.minorId)
        val nr = stripPaymentPhotos(req.copy(status = PaymentStatus.CANCELLED))
        var ns = s.copy(paymentRequests = s.paymentRequests.map { if (it.id == id) nr else it })
        ns = withAccount(ns, acc.copy(reservedCents = max(0, acc.reservedCents - req.amountCents), freeCents = acc.freeCents + req.amountCents))
        ns = addLedger(ns, e, "Solicitud de pago cancelada: ${req.concept}", req.amountCents, refId = id)
        return ok(ns)
    }

    /** Executes the real payout immediately: debits real cash, consumes the reservation and marks PAID. */
    private fun payPaymentNow(s: CountryState, req: PaymentRequest, e: EventInput, reference: String): ReduceOutcome {
        if (hasBlockingFine(s, req.minorId)) return fail(s, "blocking_fine")
        val rate = effectiveRatePpm(s, e.createdAt)
        if (rate <= 0) return fail(s, "invalid_rate")
        val real = mulDivHalfUp(req.amountCents, PPM, rate)
        if (real > s.cajaCents) return fail(s, "insufficient_cash")
        val acc = account(s, req.minorId)
        val ref = reference.trim().ifBlank { "auto-${req.id.take(8)}" }
        val isGovAuthor = isGov(s, e)
        val isBankAuthor = isBank(s, e)
        val nr = stripPaymentPhotos(req.copy(
            status = PaymentStatus.PAID,
            settledBy = e.authorDeviceId,
            reference = ref,
            rateUsedPpm = rate,
            realAmountCents = real,
            govBy = if (isGovAuthor) e.authorDeviceId else req.govBy,
            bankBy = if (isBankAuthor) e.authorDeviceId else req.bankBy
        ))
        var ns = s.copy(
            paymentRequests = s.paymentRequests.map { if (it.id == req.id) nr else it },
            cajaCents = s.cajaCents - real
        )
        ns = withAccount(ns, acc.copy(reservedCents = max(0, acc.reservedCents - req.amountCents)))
        if (!coverageOk(ns, rate)) return fail(s, "coverage_below_100")
        ns = addLedger(ns, e, "Pago externo registrado: ${req.concept} (${money(req.amountCents, s.currency)} = ${money(real, "real")}, tasa $rate)", real, "REAL:${s.currency}", refId = req.id)
        return ok(ns)
    }

    private fun rejectPayment(s: CountryState, e: EventInput, req: PaymentRequest, byGov: Boolean, reason: String): ReduceOutcome {
        val nr = stripPaymentPhotos(req.copy(status = PaymentStatus.REJECTED, govBy = if (byGov) e.authorDeviceId else req.govBy, govReason = if (byGov) reason else req.govReason, bankBy = if (byGov) req.bankBy else e.authorDeviceId, bankReason = if (byGov) req.bankReason else reason))
        val acc = account(s, req.minorId)
        var ns = s.copy(paymentRequests = s.paymentRequests.map { if (it.id == req.id) nr else it })
        ns = withAccount(ns, acc.copy(reservedCents = max(0, acc.reservedCents - req.amountCents), freeCents = acc.freeCents + req.amountCents))
        val who = if (byGov) "Gobierno" else "Banco"
        ns = addLedger(ns, e, "Solicitud rechazada por $who: ${req.concept} (${money(req.amountCents, s.currency)}) $reason", req.amountCents, refId = req.id)
        return ok(ns)
    }

    /** Government approval pays immediately (one step, with PIN); rejection releases the reservation. */
    private fun govPayment(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isGov(s, e)) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        val req = s.paymentRequests.firstOrNull { it.id == id } ?: return fail(s, "request_not_found")
        if (req.status != PaymentStatus.REQUESTED) return fail(s, "invalid_status")
        val approve = e.payload.bool("approve") ?: return fail(s, "missing_approve")
        val reason = e.payload.str("reason")
        return if (approve) payPaymentNow(s, req, e, e.payload.str("reference")) else rejectPayment(s, e, req, byGov = true, reason = reason)
    }

    /** Bank can approve and pay a requested/legacy approved payment immediately, or reject it. */
    private fun bankPayment(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        val req = s.paymentRequests.firstOrNull { it.id == id } ?: return fail(s, "request_not_found")
        if (req.status !in listOf(PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY)) return fail(s, "invalid_status")
        val approve = e.payload.bool("approve") ?: return fail(s, "missing_approve")
        val reason = e.payload.str("reason")
        return if (approve) payPaymentNow(s, req, e, e.payload.str("reference")) else rejectPayment(s, e, req, byGov = false, reason = reason)
    }

    private fun seedPaymentMethods(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val existingNames = s.paymentMethods.map { it.name.lowercase() }.toSet()
        val missing = defaultPaymentMethods().filter { it.name.lowercase() !in existingNames }
        if (missing.isEmpty()) return fail(s, "methods_already_present")
        var ns = s.copy(paymentMethods = s.paymentMethods + missing)
        ns = addLedger(ns, e, "Métodos de pago integrados agregados: " + missing.joinToString(", ") { it.name })
        return ok(ns)
    }

    private fun savePaymentMethod(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val name = e.payload.reqStr("name")?.trim() ?: return fail(s, "missing_name")
        if (name.length > 40) return fail(s, "invalid_name")
        val active = e.payload.bool("active") ?: true
        val requireAny = e.payload.bool("requireAnyField") ?: false
        val arr = e.payload["fields"] as? JsonArray ?: return fail(s, "missing_payment_fields")
        if (arr.isEmpty() || arr.size > 10) return fail(s, "missing_payment_fields")
        val fields = mutableListOf<PaymentField>()
        val keys = mutableSetOf<String>()
        var photoCount = 0
        for (el in arr) {
            val obj = el as? JsonObject ?: return fail(s, "invalid_payment_field")
            val key = (obj["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            val label = (obj["label"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            val type = (obj["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            val required = (obj["required"] as? JsonPrimitive)?.booleanOrNull ?: false
            if (!Regex("[a-z0-9_]{1,32}").matches(key) || label.isBlank() || label.length > 60) return fail(s, "invalid_payment_field")
            if (type !in PaymentFieldType.ALL) return fail(s, "invalid_payment_field")
            if (!keys.add(key)) return fail(s, "duplicate_payment_field")
            if (type == PaymentFieldType.PHOTO) photoCount++
            if (photoCount > 1) return fail(s, "too_many_photo_fields")
            fields += PaymentField(key = key, label = label, type = type, required = required)
        }
        val existing = s.paymentMethods.firstOrNull { it.name.equals(name, ignoreCase = true) }
        val saved = PaymentMethod(name = existing?.name ?: name, active = active, fields = fields, requireAnyField = requireAny)
        val list = if (existing == null) s.paymentMethods + saved
        else s.paymentMethods.map { if (it.name == existing.name) saved else it }
        var ns = s.copy(paymentMethods = list)
        ns = addLedger(ns, e, "Método de pago guardado: ${saved.name} (${fields.size} campo(s))")
        return ok(ns)
    }

    private fun deletePaymentMethod(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val name = e.payload.reqStr("name")?.trim() ?: return fail(s, "missing_name")
        val existing = s.paymentMethods.firstOrNull { it.name == name } ?: return fail(s, "method_not_found")
        val ns = addLedger(s.copy(paymentMethods = s.paymentMethods.filter { it.name != existing.name }), e, "Método de pago eliminado: ${existing.name}")
        return ok(ns)
    }

    private fun settlePayment(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        val req = s.paymentRequests.firstOrNull { it.id == id } ?: return fail(s, "request_not_found")
        if (req.status != PaymentStatus.READY) return fail(s, "invalid_status")
        if (hasBlockingFine(s, req.minorId)) return fail(s, "blocking_fine")
        val outcome = e.payload.reqStr("outcome") ?: return fail(s, "missing_outcome")
        if (outcome != "PAID" && outcome != "FAILED") return fail(s, "invalid_outcome")
        val reference = e.payload.str("reference")
        val acc = account(s, req.minorId)
        if (outcome == "FAILED") {
            val nr = stripPaymentPhotos(req.copy(status = PaymentStatus.FAILED, settledBy = e.authorDeviceId, reference = reference))
            var ns = s.copy(paymentRequests = s.paymentRequests.map { if (it.id == id) nr else it })
            ns = withAccount(ns, acc.copy(reservedCents = max(0, acc.reservedCents - req.amountCents), freeCents = acc.freeCents + req.amountCents))
            ns = addLedger(ns, e, "Pago fallido: ${req.concept}", req.amountCents, refId = id)
            return ok(ns)
        }
        val rate = effectiveRatePpm(s, e.createdAt)
        val real = mulDivHalfUp(req.amountCents, PPM, rate)
        if (real > s.cajaCents) return fail(s, "insufficient_cash")
        val nr = stripPaymentPhotos(req.copy(
            status = PaymentStatus.PAID, settledBy = e.authorDeviceId, reference = reference,
            rateUsedPpm = rate, realAmountCents = real
        ))
        var ns = s.copy(
            paymentRequests = s.paymentRequests.map { if (it.id == id) nr else it },
            cajaCents = s.cajaCents - real
        )
        ns = withAccount(ns, acc.copy(reservedCents = max(0, acc.reservedCents - req.amountCents)))
        if (!coverageOk(ns, rate)) return fail(s, "coverage_below_100")
        ns = addLedger(ns, e, "Pago externo registrado: ${req.concept} (${money(req.amountCents, s.currency)} = ${money(real, "real")}, tasa $rate)", real, "REAL:${s.currency}", refId = id)
        return ok(ns)
    }

    // ---- transfers -------------------------------------------------------
    private fun requestTransfer(s: CountryState, e: EventInput): ReduceOutcome {
        if (activeMinor(s, e.authorDeviceId) == null) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        if (s.transfers.any { it.id == id }) return fail(s, "duplicate_transfer")
        val toId = e.payload.reqStr("toId") ?: return fail(s, "missing_toId")
        if (toId == e.authorDeviceId) return fail(s, "self_transfer")
        if (activeMinor(s, toId) == null) return fail(s, "recipient_not_minor")
        val amount = e.payload.long("amountCents") ?: return fail(s, "missing_amountCents")
        if (amount <= 0) return fail(s, "invalid_amount")
        if (hasBlockingFine(s, e.authorDeviceId)) return fail(s, "blocking_fine")
        val acc = account(s, e.authorDeviceId)
        if (acc.freeCents < amount) return fail(s, "insufficient_free")
        val tr = Transfer(id = id, fromId = e.authorDeviceId, toId = toId, amountCents = amount, status = "REQUESTED", createdAt = e.createdAt)
        var ns = s.copy(transfers = s.transfers + tr)
        ns = withAccount(ns, acc.copy(freeCents = acc.freeCents - amount, reservedCents = acc.reservedCents + amount))
        ns = addLedger(ns, e, "Transferencia solicitada: ${money(amount, s.currency)} a ${s.members.firstOrNull { it.deviceId == toId }?.name ?: toId}", amount, refId = id)
        return ok(ns)
    }

    private fun executeTransfer(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        val tr = s.transfers.firstOrNull { it.id == id } ?: return fail(s, "transfer_not_found")
        if (tr.status != "REQUESTED") return fail(s, "invalid_status")
        val fromAcc = account(s, tr.fromId)
        val failureReason = when {
            activeMinor(s, tr.fromId) == null -> "sender_inactive"
            activeMinor(s, tr.toId) == null -> "recipient_inactive"
            hasBlockingFine(s, tr.fromId) -> "blocking_fine"
            fromAcc.reservedCents < tr.amountCents -> "reserved_mismatch"
            else -> null
        }
        if (failureReason != null) {
            var ns = s.copy(transfers = s.transfers.map { if (it.id == id) tr.copy(status = "REJECTED", reason = failureReason) else it })
            ns = withAccount(ns, fromAcc.copy(reservedCents = max(0, fromAcc.reservedCents - tr.amountCents), freeCents = fromAcc.freeCents + tr.amountCents))
            ns = addLedger(ns, e, "Transferencia rechazada: $failureReason", tr.amountCents, refId = id)
            return ok(ns)
        }
        var ns = s.copy(transfers = s.transfers.map { if (it.id == id) tr.copy(status = "DONE", executedAt = e.createdAt) else it })
        ns = withAccount(ns, fromAcc.copy(reservedCents = fromAcc.reservedCents - tr.amountCents))
        val (credited, applied) = creditFreeWithDebtRule(ns, tr.toId, tr.amountCents)
        ns = credited
        ns = addLedger(ns, e, "Transferencia completada: ${money(tr.amountCents, s.currency)} de ${s.members.firstOrNull { it.deviceId == tr.fromId }?.name ?: tr.fromId} a ${s.members.firstOrNull { it.deviceId == tr.toId }?.name ?: tr.toId} (deuda cobrada ${money(applied, s.currency)})", tr.amountCents, refId = id)
        return ok(ns)
    }

    private fun rejectTransfer(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val id = e.payload.reqStr("id") ?: return fail(s, "missing_id")
        val tr = s.transfers.firstOrNull { it.id == id } ?: return fail(s, "transfer_not_found")
        if (tr.status != "REQUESTED") return fail(s, "invalid_status")
        val acc = account(s, tr.fromId)
        var ns = s.copy(transfers = s.transfers.map { if (it.id == id) tr.copy(status = "REJECTED", reason = e.payload.str("reason")) else it })
        ns = withAccount(ns, acc.copy(reservedCents = max(0, acc.reservedCents - tr.amountCents), freeCents = acc.freeCents + tr.amountCents))
        ns = addLedger(ns, e, "Transferencia rechazada: ${e.payload.str("reason")}", tr.amountCents, refId = id)
        return ok(ns)
    }

    // ---- bank: rate and cash --------------------------------------------
    private fun setRate(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val rate = e.payload.long("ratePpm") ?: return fail(s, "missing_ratePpm")
        val reason = e.payload.reqStr("reason") ?: return fail(s, "missing_reason")
        if (rate <= 0 || rate > 1_000_000_000_000L) return fail(s, "invalid_rate")
        if (!coverageOk(s, rate)) return fail(s, "coverage_below_100")
        // Materialize any already-effective pending rate before replacing it,
        // otherwise the old base rate would silently come back.
        val baseRate = effectiveRatePpm(s, e.createdAt)
        val pr = PendingRate(ratePpm = rate, effectiveAt = e.createdAt + DAY_MS, announcedAt = e.createdAt, reason = reason)
        var ns = s.copy(ratePpm = baseRate, pendingRate = pr)
        ns = addLedger(ns, e, "Tasa anunciada: $rate (vigente en 24 h): $reason")
        return ok(ns)
    }

    private fun moveCash(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val dir = e.payload.reqStr("direction") ?: return fail(s, "missing_direction")
        if (dir != "IN" && dir != "OUT") return fail(s, "invalid_direction")
        val amount = e.payload.long("amountCents") ?: return fail(s, "missing_amountCents")
        if (amount <= 0) return fail(s, "invalid_amount")
        val reason = e.payload.reqStr("reason") ?: return fail(s, "missing_reason")
        val rate = effectiveRatePpm(s, e.createdAt)
        val country = realToCountryCents(amount, rate)
        val month = monthKey(e.createdAt, s.timezone)
        val tr = tracker(s, month)
        var ns: CountryState
        if (dir == "IN") {
            // Single budget fund: income lands in available budget immediately (current month, or
            // carryover if the month is not approved yet). There is no separate "next month" bucket.
            ns = s.copy(
                cajaCents = s.cajaCents + amount,
                budgetAvailableCents = s.budgetAvailableCents + country
            )
            ns = withTracker(ns, month, tr.copy(cashInCents = tr.cashInCents + amount))
            ns = addLedger(ns, e, "Ingreso de caja real → presupuesto disponible: $reason", amount, "REAL:${s.currency}")
        } else {
            if (s.cajaCents < amount) return fail(s, "insufficient_cash")
            if (s.budgetAvailableCents < country) return fail(s, "insufficient_budget")
            ns = s.copy(
                cajaCents = s.cajaCents - amount,
                budgetAvailableCents = s.budgetAvailableCents - country
            )
            if (!coverageOk(ns, rate)) return fail(s, "coverage_below_100")
            ns = withTracker(ns, month, tr.copy(cashOutCents = tr.cashOutCents + amount))
            ns = addLedger(ns, e, "Retiro de caja real y del presupuesto: $reason", amount, "REAL:${s.currency}")
        }
        return ok(ns)
    }

    // ---- monthly close ---------------------------------------------------
    private fun closeMonth(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val month = e.payload.reqStr("month") ?: return fail(s, "missing_month")
        if (!Regex("\\d{4}-\\d{2}").matches(month)) return fail(s, "invalid_month")
        try {
            YearMonth.parse(month)
        } catch (ex: Exception) {
            return fail(s, "invalid_month")
        }
        val current = monthKey(e.createdAt, s.timezone)
        if (month >= current) return fail(s, "month_not_past")
        if (s.createdAt > 0 && month < monthKey(s.createdAt, s.timezone)) return fail(s, "month_before_country")
        if (s.lastClosedMonth.isNotEmpty() && month <= s.lastClosedMonth) return fail(s, "month_already_closed")
        // Closing is strictly sequential: the oldest finished month must be closed first.
        val expected = pendingCloseMonths(s, e.createdAt).firstOrNull()
        if (expected != null && month != expected) return fail(s, "month_out_of_order")
        val tr = tracker(s, month)
        val ids = (s.members.filter { it.role == Roles.MINOR && (it.active || tr.perMinor.containsKey(it.deviceId)) }.map { it.deviceId } +
            tr.perMinor.keys).distinct().sorted()
        var ns = s
        var totalRet = 0L
        val summaries = mutableListOf<MinorMonthSummary>()
        for (id in ids) {
            val m = s.members.firstOrNull { it.deviceId == id }
            val stats = tr.perMinor[id] ?: MinorMonthStats()
            val debtAtClose = totalDebtCents(s, id)
            var ret = 0L
            if (ns.goodCitizenEnabled && stats.finesCreated == 0 && debtAtClose == 0L && stats.taxCents > 0 && ns.cajaCents > 0 && ns.budgetAvailableCents > 0) {
                ret = min(mulDivHalfUp(stats.taxCents, 10, 100), ns.budgetAvailableCents)
                if (ret > 0) {
                    ns = ns.copy(budgetAvailableCents = ns.budgetAvailableCents - ret)
                    val acc = account(ns, id)
                    ns = withAccount(ns, acc.copy(freeCents = acc.freeCents + ret))
                    val ntr = tracker(ns, month)
                    val per = ntr.perMinor.toMutableMap()
                    per[id] = (per[id] ?: MinorMonthStats()).copy(retributionCents = (per[id]?.retributionCents ?: 0L) + ret)
                    ns = withTracker(ns, month, ntr.copy(perMinor = per))
                    totalRet += ret
                }
            }
            summaries += MinorMonthSummary(
                deviceId = id, name = m?.name ?: id,
                grossCents = stats.grossCents, taxCents = stats.taxCents,
                maintenanceCents = stats.maintenanceCents, freeCreditedCents = stats.freeCreditedCents,
                finesCreated = stats.finesCreated, debtAtCloseCents = debtAtClose, retributionCents = ret
            )
        }
        val summary = MonthSummary(
            month = month, closedAt = e.createdAt, closedBy = e.authorDeviceId, perMinor = summaries,
            retributionPaidCents = totalRet,
            budgetAvailableCents = ns.budgetAvailableCents,
            budgetCommittedCents = ns.budgetCommittedCents,
            cajaCents = ns.cajaCents,
            approvedMonth = ns.approvedMonth
        )
        ns = ns.copy(
            monthlySummaries = ns.monthlySummaries.filter { it.month != month } + summary,
            lastClosedMonth = month
        )
        ns = addLedger(
            ns, e,
            "Cierre mensual $month (arrastre a presupuesto disponible ${money(ns.budgetAvailableCents, s.currency)}, comprometido ${money(ns.budgetCommittedCents, s.currency)}, caja ${money(ns.cajaCents, s.currency)})" +
                if (totalRet > 0) " (retribución ${money(totalRet, s.currency)})" else "",
            totalRet, refId = month
        )
        return ok(ns)
    }

    /**
     * Months that are already finished and still not closed, oldest first.
     * Bank devices use this to close deterministically and automatically when they come online;
     * no extra vote is required because closing only applies rules that were already signed.
     */
    fun pendingCloseMonths(state: CountryState, nowMillis: Long): List<String> {
        val current = monthKey(nowMillis, state.timezone)
        val lastPossible = previousMonth(current)
        val createdMonth = if (state.createdAt > 0) monthKey(state.createdAt, state.timezone) else lastPossible
        var start = if (state.lastClosedMonth.isNotEmpty()) addMonths(state.lastClosedMonth, 1) else createdMonth
        if (start < createdMonth) start = createdMonth
        val out = mutableListOf<String>()
        var m = start
        var guard = 0
        while (m <= lastPossible && guard < 240) {
            out += m
            m = addMonths(m, 1)
            guard++
        }
        return out
    }

    // ---- adulthood settlement -------------------------------------------
    private fun settleMinor(s: CountryState, e: EventInput): ReduceOutcome {
        if (!isBank(s, e)) return fail(s, "forbidden")
        val minorId = e.payload.reqStr("minorId") ?: return fail(s, "missing_minorId")
        val m = activeMinor(s, minorId) ?: return fail(s, "minor_not_found")
        val acc = account(s, minorId)
        if (acc.reservedCents > 0) return fail(s, "has_reserved")
        if (s.paymentRequests.any { it.minorId == minorId && it.status in listOf(PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY) }) return fail(s, "has_pending_payment")
        if (s.transfers.any { it.fromId == minorId && it.status == "REQUESTED" }) return fail(s, "has_pending_transfer")

        var free = acc.freeCents
        val debt = totalDebtCents(s, minorId)
        val payDebts = min(free, debt)
        val (finesAfterDebt, applied) = applyDebtPayment(s.fines, minorId, payDebts)
        free -= applied
        var fines = finesAfterDebt
        // Forgive any remaining debt.
        fines = fines.map { f ->
            if (f.minorId == minorId && f.debtCents > 0) f.copy(
                debtCents = 0, status = FineStatus.CLOSED,
                resolution = "MAYORIA_EDAD_PERDONADA", resolvedAt = e.createdAt
            ) else f
        }
        val rate = effectiveRatePpm(s, e.createdAt)
        val real = countryToRealCentsFloor(free, rate)
        if (real > s.cajaCents) return fail(s, "insufficient_cash")
        var ns = s.copy(
            fines = fines,
            budgetAvailableCents = s.budgetAvailableCents + applied,
            cajaCents = s.cajaCents - real,
            members = s.members.map { if (it.deviceId == minorId) m.copy(settled = true) else it }
        )
        ns = withAccount(ns, acc.copy(freeCents = 0, reservedCents = 0))
        if (!coverageOk(ns, rate)) return fail(s, "coverage_below_100")
        ns = addLedger(ns, e, "Mayoría de edad: ${s.members.firstOrNull { it.deviceId == minorId }?.name ?: minorId} (deudas cobradas ${money(applied, s.currency)}, saldo pagado ${money(real, "real")}, deuda restante perdonada)", real, "REAL:${s.currency}", refId = minorId)
        return ok(ns)
    }
}
