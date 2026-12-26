package dev.raas.migov

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ReducerTest {
    private val cid = "MIG-TEST"
    private val govId = "gov0000000000000001"
    private val bankId = "bank000000000000001"
    private val obsId = "obs0000000000000001"
    private val m1 = "min1000000000000001"
    private val m2 = "min2000000000000001"
    private val t0: Long = Instant.parse("2026-02-10T12:00:00Z").toEpochMilli()
    private val jan10: Long = Instant.parse("2026-01-10T12:00:00Z").toEpochMilli()

    private fun member(id: String, role: String, doc: String = "", username: String = "", settled: Boolean = false) =
        Member(
            deviceId = id, name = "Name-$id", role = role,
            sigPubKey = "sig-$id", encPubKey = "enc-$id",
            username = username, doc = doc, joinedAt = 0, active = true, settled = settled
        )

    private fun base(
        approvedMonth: String = "2026-02",
        free1: Long = 0,
        free2: Long = 0,
        caja: Long = 2_000_000,
        budget: Long = 100_000,
        taxBps: Long = 1000,
        maintBps: Long = 0,
        ratePpm: Long = 1_000_000,
        gov: String = govId,
        bank: String = bankId
    ): CountryState = CountryState(
        countryId = cid, name = "Test", currency = "BRL", timezone = "UTC",
        createdAt = 0, createdBy = gov,
        members = listOf(
            member(gov, Roles.GOVERNMENT),
            member(bank, Roles.BANK),
            member(obsId, Roles.OBSERVER),
            member(m1, Roles.MINOR, "D1", "u1"),
            member(m2, Roles.MINOR, "D2", "u2")
        ),
        accounts = mapOf(
            m1 to Account(m1, freeCents = free1),
            m2 to Account(m2, freeCents = free2)
        ),
        cajaCents = caja,
        budgetAvailableCents = budget,
        budgetCommittedCents = 0,
        approvedMonth = approvedMonth,
        ratePpm = ratePpm,
        taxBps = taxBps,
        maintenanceBps = maintBps,
        paymentMethods = defaultPaymentMethods(),
        goodCitizenEnabled = false
    )

    private fun ev(
        id: String,
        type: String,
        author: String,
        payload: JsonObject,
        at: Long = t0,
        country: String = cid
    ) = EventInput(id, country, author, at, type, payload)

    private fun apply(s: CountryState?, e: EventInput): CountryState {
        val out = Reducer.reduce(s, e)
        assertTrue("expected applied but got ${out.error}", out.applied)
        assertNull(out.error)
        return out.state!!
    }

    private fun fail(s: CountryState?, e: EventInput, expected: String? = null): String? {
        val out = Reducer.reduce(s, e)
        assertFalse("expected rejection", out.applied)
        assertNotNull(out.error)
        if (expected != null) assertEquals(expected, out.error)
        return out.error
    }

    private fun withFree(st: CountryState, id: String, free: Long): CountryState =
        st.copy(accounts = st.accounts + (id to (st.accounts[id] ?: Account(id)).copy(freeCents = free)))

    private fun addDebt(st: CountryState, minor: String, fineId: String, amount: Long, at: Long = t0): CountryState {
        var s = apply(st, ev("create-$fineId", "fine.create", govId, jsonObj(
            "id" to fineId, "minorId" to minor, "title" to "Multa", "amountCents" to amount, "reason" to "Motivo"
        ), at))
        s = apply(s, ev("accept-$fineId", "fine.accept", minor, jsonObj("fineId" to fineId), at + 1))
        return s
    }

    // ---------- bootstrap ----------

    @Test fun bootstrapCountryCreateAndStateSync() {
        val initial = base()
        val payload = jsonObj("state" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(initial)))
        val boot = apply(null, ev("boot-1", "country.create", govId, payload))
        assertEquals(initial, boot)
        // Bank can also bootstrap via state.sync if snapshot has a Government member.
        val boot2 = apply(null, ev("boot-2", "state.sync", bankId, payload))
        assertEquals(initial, boot2)
        // Anything else before bootstrap is rejected.
        fail(null, ev("x", "job.publish", govId, jsonObj()), "not_bootstrapped")
        // Author must be an active GOV/BANK member of the snapshot.
        fail(null, ev("boot-3", "country.create", m1, payload), "author_not_authority")
        fail(null, ev("boot-4", "country.create", obsId, payload), "author_not_authority")
        // Snapshot must have a Government member.
        val noGov = initial.copy(members = initial.members.filter { it.role != Roles.GOVERNMENT })
        val noGovPayload = jsonObj("state" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(noGov)))
        fail(null, ev("boot-5", "state.sync", bankId, noGovPayload), "no_government")
        // Wrong country.
        fail(null, ev("boot-6", "state.sync", bankId, payload, country = "OTHER"), "country_mismatch")
        // Already bootstrapped: create/sync are no-ops.
        val ready = base()
        fail(ready, ev("boot-7", "country.create", govId, payload), "already_bootstrapped")
        fail(ready, ev("boot-8", "state.sync", govId, payload), "already_bootstrapped")
        fail(ready, ev("boot-9", "unknown.type", govId, jsonObj()), "unknown_event")
        fail(ready, ev("boot-10", "member.added", govId, jsonObj()), "missing_member")
    }

    // ---------- members ----------

    @Test fun memberAddedRules() {
        val st = base()
        val m3 = member("min3000000000000001", Roles.MINOR, "D3", "u3")
        val m3Payload = jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(m3)))
        // Government adds minor; doc/username uniqueness.
        val after = apply(st, ev("m-add-1", "member.added", govId, m3Payload))
        assertTrue(after.members.any { it.deviceId == m3.deviceId })
        assertNotNull(after.accounts[m3.deviceId])
        // Duplicate device id.
        fail(after, ev("m-add-2", "member.added", govId, m3Payload), "duplicate_device")
        // Duplicate doc and duplicate username with another device.
        val dupDoc = member("min4000000000000001", Roles.MINOR, "d3", "u4")
        fail(after, ev("m-add-3", "member.added", govId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(dupDoc)))), "duplicate_doc")
        val dupUser = member("min5000000000000001", Roles.MINOR, "D5", "U3")
        fail(after, ev("m-add-4", "member.added", govId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(dupUser)))), "duplicate_username")
        // Minor needs doc + username.
        val noDoc = member("min6000000000000001", Roles.MINOR, "", "u6")
        fail(after, ev("m-add-5", "member.added", govId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(noDoc)))), "minor_requires_doc_username")
        // Bank can invite observer/minor but not government/bank.
        val obs2 = member("obs2000000000000001", Roles.OBSERVER)
        val afterBank = apply(after, ev("m-add-6", "member.added", bankId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(obs2)))))
        assertTrue(afterBank.members.any { it.deviceId == obs2.deviceId })
        val bank2 = member("bank200000000000001", Roles.BANK)
        fail(afterBank, ev("m-add-7", "member.added", bankId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(bank2)))), "bank_cannot_add_role")
        val gov2 = member("gov2000000000000001", Roles.GOVERNMENT)
        val afterGov2 = apply(after, ev("m-add-8", "member.added", govId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(gov2)))))
        assertTrue(afterGov2.members.any { it.deviceId == gov2.deviceId })
        // Max two active Government members.
        val gov3 = member("gov3000000000000001", Roles.GOVERNMENT)
        fail(afterGov2, ev("m-add-9", "member.added", govId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(gov3)))), "too_many_government")
        // Non-minor doc/username are ignored.
        val obsWithDoc = member("obs3000000000000001", Roles.OBSERVER, "DOC", "user")
        val afterObs = apply(st, ev("m-add-10", "member.added", govId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(obsWithDoc)))))
        val added = afterObs.members.first { it.deviceId == obsWithDoc.deviceId }
        assertEquals("", added.doc)
        assertEquals("", added.username)
        // Join request is not a state event.
        fail(st, ev("m-join", "member.join.request", obsId, jsonObj()), "not_state_event")
    }

    // ---------- rules ----------

    @Test fun rulesInflationAndRetribution() {
        var st = base(approvedMonth = "", taxBps = 1000, maintBps = 0)
        st = apply(st, ev("r1", "rules.set", govId, jsonObj("taxBps" to 1500L, "maintenanceBps" to 500L)))
        assertEquals(1500L, st.taxBps)
        assertEquals(500L, st.maintenanceBps)
        fail(st, ev("r2", "rules.set", bankId, jsonObj("taxBps" to 0L, "maintenanceBps" to 0L)), "forbidden")
        fail(st, ev("r3", "rules.set", govId, jsonObj("taxBps" to 6000L, "maintenanceBps" to 5000L)), "invalid_rates")
        fail(st, ev("r4", "rules.set", govId, jsonObj("taxBps" to -1L, "maintenanceBps" to 0L)), "invalid_rates")
        // Maintenance adjustment for a minor; then rules that would break limit are rejected.
        st = apply(st, ev("r5", "maintenance.adjust", govId, jsonObj("minorId" to m1, "extraBps" to 1000L, "reason" to "Cuidado")))
        assertEquals(1000L, st.maintenanceAdjustments[m1])
        fail(st, ev("r6", "maintenance.adjust", govId, jsonObj("minorId" to m1, "extraBps" to 8100L, "reason" to "x")), "exceeds_limit")
        fail(st, ev("r7", "rules.set", govId, jsonObj("taxBps" to 4600L, "maintenanceBps" to 4500L)), "adjustment_exceeds_limit")
        fail(st, ev("r8", "maintenance.adjust", govId, jsonObj("minorId" to obsId, "extraBps" to 10L, "reason" to "x")), "minor_not_found")
        // extra 0 removes adjustment
        st = apply(st, ev("r9", "maintenance.adjust", govId, jsonObj("minorId" to m1, "extraBps" to 0L, "reason" to "Fin")))
        assertFalse(st.maintenanceAdjustments.containsKey(m1))
        // Inflation set / clear; reason required.
        fail(st, ev("i0", "inflation.set", govId, jsonObj("bps" to 500L, "reason" to "", "reviewAt" to 0L)), "missing_reason")
        fail(st, ev("i1", "inflation.set", govId, jsonObj("bps" to 10001L, "reason" to "x", "reviewAt" to 0L)), "invalid_bps")
        st = apply(st, ev("i2", "inflation.set", govId, jsonObj("bps" to 250L, "reason" to "Sequía", "reviewAt" to 123L)))
        assertEquals(250L, st.inflationBps)
        assertEquals("Sequía", st.inflationReason)
        assertEquals(123L, st.inflationReviewAt)
        st = apply(st, ev("i3", "inflation.clear", govId, jsonObj()))
        assertEquals(0L, st.inflationBps)
        assertEquals("", st.inflationReason)
        // Retribution toggle.
        st = apply(st, ev("g1", "retribution.set", govId, jsonObj("enabled" to true)))
        assertTrue(st.goodCitizenEnabled)
        fail(st, ev("g2", "retribution.set", bankId, jsonObj("enabled" to false)), "forbidden")
        // Budget approve only current month.
        fail(st, ev("b0", "budget.approve", govId, jsonObj("month" to "2026-01")), "month_mismatch")
        st = apply(st, ev("b1", "budget.approve", govId, jsonObj("month" to "2026-02")))
        assertEquals("2026-02", st.approvedMonth)
        fail(st, ev("b2", "budget.approve", bankId, jsonObj("month" to "2026-02")), "forbidden")
    }

    // ---------- jobs & payroll ----------

    private fun publishJob(st: CountryState, id: String = "job-1", baseCents: Long = 10_000, open: Boolean = false, assignee: String? = m1, plazas: Int = 1, at: Long = t0, author: String = govId): CountryState =
        apply(st, ev("pub-$id", "job.publish", author, jsonObj(
            "id" to id, "title" to "Trabajo $id", "description" to "desc", "baseCents" to baseCents,
            "open" to open, "assigneeId" to assignee, "plazas" to plazas, "deadlineAt" to 0L
        ), at))

    private fun acceptedCompleted(st: CountryState, jobId: String = "job-1", minor: String = m1, acceptId: String = "acc-1", at: Long = t0): CountryState {
        var s = apply(st, ev(acceptId, "job.accept", minor, jsonObj("jobId" to jobId), at + 100))
        s = apply(s, ev("comp-$acceptId", "job.complete", minor, jsonObj("jobId" to jobId, "instanceId" to acceptId, "note" to "hecho"), at + 200))
        return s
    }

    @Test fun jobLifecycleAndPayrollMath() {
        var st = base()
        // Needs approved budget for current month.
        fail(base(approvedMonth = ""), ev("j0", "job.publish", govId, jsonObj(
            "id" to "jx", "title" to "X", "baseCents" to 1000L, "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L
        )), "budget_not_approved")
        fail(st, ev("j0b", "job.publish", govId, jsonObj(
            "id" to "jx", "title" to "X", "baseCents" to 200_000L, "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L
        )), "insufficient_budget")
        st = apply(st, ev("inf", "inflation.set", govId, jsonObj("bps" to 1000L, "reason" to "10%", "reviewAt" to 0L)))
        st = publishJob(st, baseCents = 10_000)
        assertEquals(90_000L, st.budgetAvailableCents)
        assertEquals(10_000L, st.budgetCommittedCents)
        val job = st.jobs.first()
        assertEquals(1000L, job.captureTaxBps)
        assertEquals(10_000L, job.committedCents)
        // Duplicate id rejected.
        fail(st, ev("pub-dup", "job.publish", govId, jsonObj("id" to "job-1", "title" to "D", "baseCents" to 1L, "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L)), "duplicate_job")
        // Only the assignee minor can accept a closed job.
        fail(st, ev("acc-wrong", "job.accept", m2, jsonObj("jobId" to "job-1")), "not_assigned")
        fail(st, ev("acc-gov", "job.accept", govId, jsonObj("jobId" to "job-1")), "forbidden")
        st = apply(st, ev("acc-1", "job.accept", m1, jsonObj("jobId" to "job-1"), t0 + 100))
        fail(st, ev("acc-1-dup", "job.accept", m1, jsonObj("jobId" to "job-1"), t0 + 101), "already_has_instance")
        fail(st, ev("conf-early", "job.confirm", govId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1", "percent" to 100, "reason" to "")), "invalid_status")
        st = apply(st, ev("comp-acc-1", "job.complete", m1, jsonObj("jobId" to "job-1", "instanceId" to "acc-1", "note" to "hecho"), t0 + 200))
        // Complete is only for the owner.
        fail(st, ev("comp-wrong", "job.complete", m2, jsonObj("jobId" to "job-1", "instanceId" to "acc-1", "note" to "x")), "forbidden")
        // Bank cannot confirm; Government cannot issue payroll.
        fail(st, ev("conf-bank", "job.confirm", bankId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1", "percent" to 100, "reason" to "")), "forbidden")
        fail(st, ev("pay-gov", "payroll.issue", govId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1")), "forbidden")
        // Invalid percent rejected.
        fail(st, ev("conf-0", "job.confirm", govId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1", "percent" to 0, "reason" to "")), "invalid_percent")
        fail(st, ev("conf-101", "job.confirm", govId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1", "percent" to 101, "reason" to "")), "invalid_percent")
        // Confirm captures inflation/tax/maintenance and does not move budget yet.
        st = apply(st, ev("conf-1", "job.confirm", govId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1", "percent" to 100, "reason" to "Bien"), t0 + 300))
        val inst = st.jobs.first().instances.first()
        assertEquals(InstanceStatus.CONFIRMED, inst.status)
        assertEquals(1000L, inst.inflationBps)
        assertEquals(1000L, inst.taxBps)
        assertEquals(0L, inst.maintenanceBps)
        assertEquals(10_000L, st.budgetCommittedCents)
        // Changing inflation/rules after confirmation does not alter captured values.
        st = apply(st, ev("inf2", "inflation.set", govId, jsonObj("bps" to 5000L, "reason" to "cambio", "reviewAt" to 0L)))
        st = apply(st, ev("rules2", "rules.set", govId, jsonObj("taxBps" to 0L, "maintenanceBps" to 0L)))
        st = apply(st, ev("payroll-1", "payroll.issue", bankId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1"), t0 + 400))
        assertEquals(0L, st.budgetCommittedCents)
        // base 10_000, inflation 10% -> gross 9000, tax 10% = 900, maint 0, free 8100.
        // budgetAvailable = 90000 + (10000-9000) + 900 + 0 = 91900.
        assertEquals(91_900L, st.budgetAvailableCents)
        assertEquals(8_100L, st.accounts[m1]!!.freeCents)
        val paid = st.jobs.first().instances.first()
        assertEquals(InstanceStatus.PAID, paid.status)
        assertEquals(9000L, paid.grossCents)
        assertEquals(900L, paid.taxCents)
        assertEquals(0L, paid.maintenanceCents)
        assertEquals(8100L, paid.freeCents)
        assertEquals(t0 + 400, paid.issuedAt)
        // Obligations are conserved relative to base: 91900 budget + 8100 free = 100000.
        assertEquals(100_000L, st.budgetAvailableCents + st.budgetCommittedCents + st.accounts.values.sumOf { it.freeCents + it.reservedCents })
        // Tracker recorded January? Event is Feb 10 UTC -> 2026-02 tracker.
        val stats = st.monthTrackers["2026-02"]!!.perMinor[m1]!!
        assertEquals(9000L, stats.grossCents)
        assertEquals(900L, stats.taxCents)
        assertEquals(8100L, stats.freeCreditedCents)
        // Payroll again must fail (already PAID).
        fail(st, ev("payroll-2", "payroll.issue", bankId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1")), "invalid_status")
    }

    @Test fun partialPayrollMaintenanceAdjustmentAndDebtGarnish() {
        var st = base(free1 = 0)
        st = apply(st, ev("inf", "inflation.set", govId, jsonObj("bps" to 1000L, "reason" to "x", "reviewAt" to 0L)))
        st = apply(st, ev("r", "rules.set", govId, jsonObj("taxBps" to 1000L, "maintenanceBps" to 500L)))
        st = publishJob(st, baseCents = 10_000)
        // Adjustment is applied at confirm time (500 + 600 = 1100 bps).
        st = apply(st, ev("adj", "maintenance.adjust", govId, jsonObj("minorId" to m1, "extraBps" to 600L, "reason" to "x")))
        st = acceptedCompleted(st)
        st = apply(st, ev("conf", "job.confirm", govId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1", "percent" to 50, "reason" to "mitad"), t0 + 300))
        val inst1 = st.jobs.first().instances.first()
        assertEquals(1000L, inst1.taxBps)
        assertEquals(1100L, inst1.maintenanceBps)
        // Create a fine and accept with zero free balance -> debt 2000.
        st = addDebt(st, m1, "fine-1", 2000L, t0 + 350)
        assertEquals(2000L, Reducer.totalDebtCents(st, m1))
        assertEquals(0L, st.accounts[m1]!!.freeCents)
        // Payroll: base 10000, 50% = 5000, inflation 10% -> gross 4500.
        // tax = 450, maintenance = 495, free = 3555.
        // Debt garnish = min(2000, 80% of 3555 = 2844) = 2000 -> debt 0, free credited 1555.
        st = apply(st, ev("pay", "payroll.issue", bankId, jsonObj("jobId" to "job-1", "instanceId" to "acc-1"), t0 + 400))
        val inst = st.jobs.first().instances.first()
        assertEquals(4500L, inst.grossCents)
        assertEquals(450L, inst.taxCents)
        assertEquals(495L, inst.maintenanceCents)
        assertEquals(3555L, inst.freeCents)
        assertEquals(0L, Reducer.totalDebtCents(st, m1))
        assertEquals(1555L, st.accounts[m1]!!.freeCents)
        // budget: 90000 + (10000-4500) + 450 + 495 + 2000 garnish = 98445
        assertEquals(98_445L, st.budgetAvailableCents)
        assertEquals(0L, st.budgetCommittedCents)
        // obligations still 100000 after the whole cycle (free 1555 + budget 98445).
        assertEquals(100_000L, st.budgetAvailableCents + st.accounts.values.sumOf { it.freeCents + it.reservedCents })
    }

    @Test fun openJobPlazasRejectCancelAndDeadline() {
        var st = base()
        st = publishJob(st, id = "open-1", baseCents = 5000, open = true, assignee = null, plazas = 2)
        assertEquals(10_000L, st.budgetCommittedCents)
        st = apply(st, ev("a1", "job.accept", m1, jsonObj("jobId" to "open-1"), t0 + 100))
        st = apply(st, ev("a2", "job.accept", m2, jsonObj("jobId" to "open-1"), t0 + 101))
        fail(st, ev("a3", "job.accept", m1, jsonObj("jobId" to "open-1"), t0 + 102), "already_active_instance")
        // m2 also accepted; a third minor would hit no_plazas. Use a fresh minor added by gov.
        val m3 = member("min3000000000000001", Roles.MINOR, "D3", "u3")
        st = apply(st, ev("add3", "member.added", govId, jsonObj("member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(m3)))))
        fail(st, ev("a4", "job.accept", m3.deviceId, jsonObj("jobId" to "open-1"), t0 + 103), "no_plazas")
        // Cannot cancel with active instances.
        fail(st, ev("cancel-1", "job.cancel", govId, jsonObj("jobId" to "open-1", "reason" to "x")), "job_has_active_instances")
        // Reject m1's instance releases one base; then cancel releases the remaining one.
        st = apply(st, ev("rej-1", "job.reject", govId, jsonObj("jobId" to "open-1", "instanceId" to "a1", "reason" to "no sirve"), t0 + 104))
        assertEquals(5000L, st.budgetCommittedCents)
        assertEquals(5000L, st.jobs.first().committedCents)
        assertEquals(95_000L, st.budgetAvailableCents)
        // m1 can accept again? No: instances has one rejected instance -> open job only blocks active statuses.
        st = apply(st, ev("a5", "job.accept", m1, jsonObj("jobId" to "open-1"), t0 + 105))
        assertEquals(3, st.jobs.first().instances.size) // consumed count includes rejected -> 3 > plazas? wait check below
    }

    @Test fun deadlineBlocksAcceptance() {
        // Publish with a deadline in the future, then accept after it.
        var st = base()
        st = apply(st, ev("pub-d", "job.publish", govId, jsonObj(
            "id" to "deadline-job", "title" to "T", "baseCents" to 1000L, "open" to false,
            "assigneeId" to m1, "plazas" to 1, "deadlineAt" to t0 + 500L
        )))
        fail(st, ev("acc-late", "job.accept", m1, jsonObj("jobId" to "deadline-job"), t0 + 600L), "job_expired")
        val ok = apply(st, ev("acc-ok", "job.accept", m1, jsonObj("jobId" to "deadline-job"), t0 + 500L))
        assertTrue(ok.jobs.first().instances.any { it.minorId == m1 })
    }

    @Test fun jobCancelWithoutActiveInstancesReleasesBudget() {
        var st = base()
        st = publishJob(st, baseCents = 5000, open = true, assignee = null, plazas = 2)
        assertEquals(90_000L, st.budgetAvailableCents)
        assertEquals(10_000L, st.budgetCommittedCents)
        st = apply(st, ev("can", "job.cancel", govId, jsonObj("jobId" to "job-1", "reason" to "ya no")))
        assertTrue(st.jobs.first().cancelled)
        assertFalse(st.jobs.first().active)
        assertEquals(0L, st.jobs.first().committedCents)
        assertEquals(100_000L, st.budgetAvailableCents)
        assertEquals(0L, st.budgetCommittedCents)
    }

    // ---------- fines ----------

    @Test fun fineAcceptPayAndBlocking() {
        var st = base(free1 = 5000)
        st = apply(st, ev("fc", "fine.create", govId, jsonObj("id" to "f1", "minorId" to m1, "title" to "Tarde", "amountCents" to 10_000L, "reason" to "Llegó tarde")))
        assertTrue(Reducer.hasBlockingFine(st, m1))
        assertEquals(1, st.monthTrackers["2026-02"]!!.perMinor[m1]!!.finesCreated)
        fail(st, ev("fc-dup", "fine.create", govId, jsonObj("id" to "f1", "minorId" to m2, "title" to "x", "amountCents" to 100L, "reason" to "x")), "duplicate_fine")
        fail(st, ev("fc-small", "fine.create", govId, jsonObj("id" to "f2", "minorId" to m1, "title" to "x", "amountCents" to 0L, "reason" to "x")), "invalid_amount")
        // Fine blocks payments and transfers.
        fail(st, ev("p-block", "payment.request", m1, jsonObj("id" to "pr", "amountCents" to 100L, "method" to "Pix", "concept" to "x", "details" to "")), "blocking_fine")
        fail(st, ev("t-block", "transfer.request", m1, jsonObj("id" to "tr", "toId" to m2, "amountCents" to 100L)), "blocking_fine")
        // Only owner can accept.
        fail(st, ev("fa-other", "fine.accept", m2, jsonObj("fineId" to "f1")), "forbidden_or_status")
        st = apply(st, ev("fa", "fine.accept", m1, jsonObj("fineId" to "f1")))
        // pay = min(10000, 80% of 5000 = 4000)
        val f = st.fines.first { it.id == "f1" }
        assertEquals(4000L, f.paidCents)
        assertEquals(6000L, f.debtCents)
        assertEquals(FineStatus.ACCEPTED, f.status)
        assertEquals(1000L, st.accounts[m1]!!.freeCents)
        assertEquals(104_000L, st.budgetAvailableCents)
        assertFalse(Reducer.hasBlockingFine(st, m1))
        // Voluntary payment, partial then full.
        st = apply(st, ev("fp1", "fine.pay", m1, jsonObj("fineId" to "f1", "amountCents" to 600L)))
        assertEquals(5400L, st.fines.first { it.id == "f1" }.debtCents)
        assertEquals(400L, st.accounts[m1]!!.freeCents)
        // Overpay is capped by free balance: only 400 is taken, debt stays 5000.
        st = apply(st, ev("fp2", "fine.pay", m1, jsonObj("fineId" to "f1", "amountCents" to 99_999L)))
        assertEquals(5000L, st.fines.first { it.id == "f1" }.debtCents)
        assertEquals(FineStatus.ACCEPTED, st.fines.first { it.id == "f1" }.status)
        assertEquals(0L, st.accounts[m1]!!.freeCents)
        // With enough free balance the rest is paid and the fine closes.
        st = withFree(st, m1, 6000)
        st = apply(st, ev("fp3", "fine.pay", m1, jsonObj("fineId" to "f1", "amountCents" to 99_999L)))
        assertEquals(0L, st.fines.first { it.id == "f1" }.debtCents)
        assertEquals(FineStatus.CLOSED, st.fines.first { it.id == "f1" }.status)
        assertEquals(1000L, st.accounts[m1]!!.freeCents)
        // Appeal flow on a separate fine.
        st = base(free1 = 2000)
        st = apply(st, ev("fc2", "fine.create", govId, jsonObj("id" to "f2", "minorId" to m1, "title" to "x", "amountCents" to 10_000L, "reason" to "x")))
        st = apply(st, ev("fap", "fine.appeal", m1, jsonObj("fineId" to "f2")))
        // cost = 10000 * 1000 / 20000 = 500
        val appealed = st.fines.first { it.id == "f2" }
        assertEquals(FineStatus.APPEAL_PENDING, appealed.status)
        assertEquals(500L, appealed.appealCostCents)
        assertEquals(1500L, st.accounts[m1]!!.freeCents)
        assertTrue(Reducer.hasBlockingFine(st, m1))
        fail(st, ev("facc-while-appeal", "fine.accept", m1, jsonObj("fineId" to "f2")), "forbidden_or_status")
        // DENY forces extraBps 9000 regardless of payload.
        st = apply(st, ev("fres", "fine.appeal.resolve", govId, jsonObj("fineId" to "f2", "outcome" to "DENY", "extraBps" to 100L, "reason" to "sin razón")))
        val denied = st.fines.first { it.id == "f2" }
        // extra = 9000; pay = min(9000, 1500) = 1500; debt = 7500
        assertEquals(1500L, denied.paidCents)
        assertEquals(7500L, denied.debtCents)
        assertEquals(FineStatus.DECIDED, denied.status)
        assertEquals("DENY", denied.resolution)
        assertEquals(0L, st.accounts[m1]!!.freeCents)
        assertEquals(102_000L, st.budgetAvailableCents) // 100000 + 500 appeal cost + 1500 forced collection
        // Indulto partial on DECIDED: new amount 2000, paid 1500 -> debt 500
        st = apply(st, ev("ind1", "fine.indulto", govId, jsonObj("fineId" to "f2", "full" to false, "newAmountCents" to 2000L, "reason" to "rebaja")))
        assertEquals(500L, st.fines.first { it.id == "f2" }.debtCents)
        assertEquals(FineStatus.DECIDED, st.fines.first { it.id == "f2" }.status)
        // Indulto total closes.
        st = apply(st, ev("ind2", "fine.indulto", govId, jsonObj("fineId" to "f2", "full" to true, "reason" to "perdón")))
        assertEquals(FineStatus.CLOSED, st.fines.first { it.id == "f2" }.status)
        assertEquals(0L, st.fines.first { it.id == "f2" }.debtCents)
        assertEquals("INDULTO_TOTAL", st.fines.first { it.id == "f2" }.resolution)
    }

    @Test fun appealAcceptReduceAndIndultoPartialStates() {
        // ACCEPT with 0 -> no debt, closed.
        var st = base(free1 = 5000)
        st = apply(st, ev("c", "fine.create", govId, jsonObj("id" to "f1", "minorId" to m1, "title" to "x", "amountCents" to 1000L, "reason" to "x")))
        st = apply(st, ev("a", "fine.appeal", m1, jsonObj("fineId" to "f1")))
        st = apply(st, ev("r", "fine.appeal.resolve", govId, jsonObj("fineId" to "f1", "outcome" to "ACCEPT", "extraBps" to 0L, "reason" to "ok")))
        assertEquals(FineStatus.CLOSED, st.fines.first { it.id == "f1" }.status)
        assertEquals(0L, st.fines.first { it.id == "f1" }.debtCents)
        // REDUCE with 50% and partial pay -> DECIDED with debt.
        st = base(free1 = 100)
        st = apply(st, ev("c", "fine.create", govId, jsonObj("id" to "f2", "minorId" to m1, "title" to "x", "amountCents" to 1000L, "reason" to "x")))
        st = apply(st, ev("a", "fine.appeal", m1, jsonObj("fineId" to "f2"))) // cost = 50 (tax 1000 -> 1000*1000/20000=50); free 50
        fail(st, ev("r-bad", "fine.appeal.resolve", govId, jsonObj("fineId" to "f2", "outcome" to "REDUCE", "extraBps" to 9000L, "reason" to "x")), "invalid_extraBps")
        st = apply(st, ev("r", "fine.appeal.resolve", govId, jsonObj("fineId" to "f2", "outcome" to "REDUCE", "extraBps" to 5000L, "reason" to "x")))
        val f2 = st.fines.first { it.id == "f2" }
        assertEquals(450L, f2.debtCents)
        assertEquals(50L, f2.paidCents)
        assertEquals(FineStatus.DECIDED, f2.status)
        // Partial indulto on PENDING changes amount and keeps PENDING; on APPEAL_PENDING closes.
        st = base(free1 = 1000)
        st = apply(st, ev("c", "fine.create", govId, jsonObj("id" to "f3", "minorId" to m1, "title" to "x", "amountCents" to 1000L, "reason" to "x")))
        st = apply(st, ev("i", "fine.indulto", govId, jsonObj("fineId" to "f3", "full" to false, "newAmountCents" to 400L, "reason" to "x")))
        assertEquals(400L, st.fines.first { it.id == "f3" }.amountCents)
        assertEquals(FineStatus.PENDING, st.fines.first { it.id == "f3" }.status)
        st = apply(st, ev("ap", "fine.appeal", m1, jsonObj("fineId" to "f3")))
        st = apply(st, ev("i2", "fine.indulto", govId, jsonObj("fineId" to "f3", "full" to false, "newAmountCents" to 200L, "reason" to "x")))
        assertEquals(FineStatus.CLOSED, st.fines.first { it.id == "f3" }.status)
        assertEquals("INDULTO_PARCIAL", st.fines.first { it.id == "f3" }.resolution)
        // Partial indulto on ACCEPTED can merge paid: newAmount <= paid -> CLOSED debt 0.
        st = base(free1 = 1000)
        st = apply(st, ev("c", "fine.create", govId, jsonObj("id" to "f4", "minorId" to m1, "title" to "x", "amountCents" to 1000L, "reason" to "x")))
        st = apply(st, ev("ac", "fine.accept", m1, jsonObj("fineId" to "f4"))) // pays 800, debt 200
        st = apply(st, ev("i", "fine.indulto", govId, jsonObj("fineId" to "f4", "full" to false, "newAmountCents" to 500L, "reason" to "x")))
        assertEquals(0L, st.fines.first { it.id == "f4" }.debtCents)
        assertEquals(FineStatus.CLOSED, st.fines.first { it.id == "f4" }.status)
    }

    // ---------- payments, rate, cash ----------

    @Test fun paymentRequestLifecycleAndImmediatePayout() {
        var st = base(free1 = 20_000, caja = 2_000_000)
        st = apply(st, ev("pr", "payment.request", m1, jsonObj("id" to "p1", "amountCents" to 5000L, "method" to "Pix", "concept" to "Libro", "details" to "", "fields" to jsonObj("pix_code" to "123"))))
        assertEquals(15_000L, st.accounts[m1]!!.freeCents)
        assertEquals(5000L, st.accounts[m1]!!.reservedCents)
        assertEquals(PaymentStatus.REQUESTED, st.paymentRequests.first().status)
        fail(st, ev("pr-badmethod", "payment.request", m1, jsonObj("id" to "p2", "amountCents" to 100L, "method" to "Bitcoin", "concept" to "x", "details" to "")), "inactive_method")
        fail(st, ev("pr-too-much", "payment.request", m1, jsonObj("id" to "p3", "amountCents" to 999_999L, "method" to "Pix", "concept" to "x", "details" to "")), "insufficient_free")
        // Cancel releases reservation.
        val canceled = apply(st, ev("pc", "payment.cancel", m1, jsonObj("id" to "p1")))
        assertEquals(20_000L, canceled.accounts[m1]!!.freeCents)
        assertEquals(0L, canceled.accounts[m1]!!.reservedCents)
        assertEquals(PaymentStatus.CANCELLED, canceled.paymentRequests.first().status)
        // Government reject releases reservation.
        st = canceled
        st = apply(st, ev("pr2", "payment.request", m1, jsonObj("id" to "p2", "amountCents" to 4000L, "method" to "Pix", "concept" to "x", "details" to "", "fields" to jsonObj("pix_code" to "123"))))
        st = apply(st, ev("gov-rej", "payment.gov", govId, jsonObj("id" to "p2", "approve" to false, "reason" to "no")))
        assertEquals(PaymentStatus.REJECTED, st.paymentRequests.first { it.id == "p2" }.status)
        assertEquals(20_000L, st.accounts[m1]!!.freeCents)
        // Happy path: request -> Government approves and PAYS immediately (one step).
        st = apply(st, ev("pr3", "payment.request", m1, jsonObj("id" to "p3", "amountCents" to 5000L, "method" to "Pix", "concept" to "Curso", "details" to "", "fields" to jsonObj("pix_code" to "123"))))
        val cajaBefore = st.cajaCents
        st = apply(st, ev("gov-ok", "payment.gov", govId, jsonObj("id" to "p3", "approve" to true, "reason" to "ok")))
        val paid = st.paymentRequests.first { it.id == "p3" }
        assertEquals(PaymentStatus.PAID, paid.status)
        assertEquals(1_000_000L, paid.rateUsedPpm)
        assertEquals(5000L, paid.realAmountCents)
        assertEquals(0L, st.accounts[m1]!!.reservedCents)
        assertEquals(15_000L, st.accounts[m1]!!.freeCents)
        assertEquals(cajaBefore - 5000L, st.cajaCents)
        assertEquals(govId, paid.govBy)
        assertEquals(govId, paid.settledBy)
        // Cannot approve or cancel an already paid request.
        fail(st, ev("bank-after", "payment.bank", bankId, jsonObj("id" to "p3", "approve" to true, "reason" to "")), "invalid_status")
        fail(st, ev("cancel-after", "payment.cancel", m1, jsonObj("id" to "p3")), "invalid_status")
        // Bank can also approve and pay directly on a fresh request.
        st = apply(st, ev("pr-bank", "payment.request", m1, jsonObj("id" to "p-bank", "amountCents" to 1000L, "method" to "Pix", "concept" to "Cine", "details" to "", "fields" to jsonObj("pix_code" to "999"))))
        val cajaBeforeBank = st.cajaCents
        st = apply(st, ev("bank-pay", "payment.bank", bankId, jsonObj("id" to "p-bank", "approve" to true, "reason" to "")))
        val bankPaid = st.paymentRequests.first { it.id == "p-bank" }
        assertEquals(PaymentStatus.PAID, bankPaid.status)
        assertEquals(1000L, bankPaid.realAmountCents)
        assertEquals(cajaBeforeBank - 1000L, st.cajaCents)
        assertEquals(14_000L, st.accounts[m1]!!.freeCents)
        // A new request cannot reserve more than the remaining free balance (14000).
        fail(st, ev("pr4", "payment.request", m1, jsonObj("id" to "p4", "amountCents" to 14_001L, "method" to "Pix", "concept" to "x", "details" to "")), "insufficient_free")
    }

    @Test fun paymentRejectionReleasesReservationAndBlockingFineBlocksApproval() {
        var st = base(free1 = 20_000, caja = 2_000_000)
        st = apply(st, ev("r", "payment.request", m1, jsonObj("id" to "p1", "amountCents" to 5000L, "method" to "Pix", "concept" to "x", "details" to "", "fields" to jsonObj("pix_code" to "123"))))
        st = apply(st, ev("fc", "fine.create", govId, jsonObj("id" to "f9", "minorId" to m1, "title" to "x", "amountCents" to 100L, "reason" to "x")))
        // A blocking fine prevents immediate approval/payment and does not move money.
        fail(st, ev("gov-block", "payment.gov", govId, jsonObj("id" to "p1", "approve" to true, "reason" to "")), "blocking_fine")
        fail(st, ev("bank-block", "payment.bank", bankId, jsonObj("id" to "p1", "approve" to true, "reason" to "")), "blocking_fine")
        assertEquals(PaymentStatus.REQUESTED, st.paymentRequests.first().status)
        assertEquals(2_000_000L, st.cajaCents)
        // Indulto closes the fine; Bank rejection returns the reservation.
        st = apply(st, ev("ind", "fine.indulto", govId, jsonObj("fineId" to "f9", "full" to true, "reason" to "x")))
        st = apply(st, ev("bank-rej", "payment.bank", bankId, jsonObj("id" to "p1", "approve" to false, "reason" to "no")))
        assertEquals(PaymentStatus.REJECTED, st.paymentRequests.first().status)
        assertEquals(0L, st.accounts[m1]!!.reservedCents)
        assertEquals(20_000L, st.accounts[m1]!!.freeCents)
        assertEquals(2_000_000L, st.cajaCents)
    }

    @Test fun rateNoticeCoverageAndEffectiveRate() {
        // obligations = 100000, caja = 200000 -> at rate 1 coverage 200%.
        var st = base(caja = 200_000, budget = 100_000, ratePpm = 1_000_000)
        fail(st, ev("rate-low", "rate.set", bankId, jsonObj("ratePpm" to 400_000L, "reason" to "low")), "coverage_below_100")
        fail(st, ev("rate-zero", "rate.set", bankId, jsonObj("ratePpm" to 0L, "reason" to "zero")), "invalid_rate")
        fail(st, ev("rate-gov", "rate.set", govId, jsonObj("ratePpm" to 2_000_000L, "reason" to "x")), "forbidden")
        fail(st, ev("rate-noreason", "rate.set", bankId, jsonObj("ratePpm" to 2_000_000L, "reason" to "")), "missing_reason")
        st = apply(st, ev("rate-1", "rate.set", bankId, jsonObj("ratePpm" to 2_000_000L, "reason" to "inflación"), t0))
        assertEquals(1_000_000L, st.ratePpm)
        assertEquals(2_000_000L, st.pendingRate!!.ratePpm)
        assertEquals(t0 + 86_400_000L, st.pendingRate!!.effectiveAt)
        assertEquals(1_000_000L, Reducer.effectiveRatePpm(st, t0 + 86_399_999L))
        assertEquals(2_000_000L, Reducer.effectiveRatePpm(st, t0 + 86_400_000L))
        // New announcement after maturity must materialize the old pending rate.
        val later = t0 + 2 * 86_400_000L
        st = apply(st, ev("rate-2", "rate.set", bankId, jsonObj("ratePpm" to 3_000_000L, "reason" to "otra"), later))
        assertEquals(2_000_000L, st.ratePpm)
        assertEquals(3_000_000L, st.pendingRate!!.ratePpm)
        assertEquals(2_000_000L, Reducer.effectiveRatePpm(st, later + 1))
        assertEquals(3_000_000L, Reducer.effectiveRatePpm(st, later + 86_400_000L))
        // Coverage check uses the new rate.
        fail(base(caja = 40_000, budget = 100_000, ratePpm = 1_000_000), ev("r2", "rate.set", bankId, jsonObj("ratePpm" to 2_000_000L, "reason" to "x")), "coverage_below_100")
    }

    @Test fun cashMoveInOutAndCoverage() {
        var st = base(caja = 200_000, budget = 100_000, ratePpm = 2_000_000)
        // IN 10000 real -> country = 10000 * 2 = 20000 cents; caja +10000, budget +20000.
        st = apply(st, ev("in", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 10_000L, "reason" to "aporte")))
        assertEquals(210_000L, st.cajaCents)
        assertEquals(120_000L, st.budgetAvailableCents)
        // OUT 5000 real -> country 10000; caja -5000, budget -10000.
        st = apply(st, ev("out", "cash.move", bankId, jsonObj("direction" to "OUT", "amountCents" to 5000L, "reason" to "retiro")))
        assertEquals(205_000L, st.cajaCents)
        assertEquals(110_000L, st.budgetAvailableCents)
        fail(st, ev("bad-dir", "cash.move", bankId, jsonObj("direction" to "SIDEWAYS", "amountCents" to 100L, "reason" to "x")), "invalid_direction")
        fail(st, ev("no-reason", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 100L, "reason" to "")), "missing_reason")
        fail(st, ev("no-cash", "cash.move", bankId, jsonObj("direction" to "OUT", "amountCents" to 999_999L, "reason" to "x")), "insufficient_cash")
        fail(st, ev("gov-cash", "cash.move", govId, jsonObj("direction" to "IN", "amountCents" to 100L, "reason" to "x")), "forbidden")
    }

    // ---------- transfers ----------

    @Test fun transfersAndGarnishment() {
        var st = base(free1 = 10_000, free2 = 0)
        st = apply(st, ev("tr", "transfer.request", m1, jsonObj("id" to "t1", "toId" to m2, "amountCents" to 3000L)))
        assertEquals(7000L, st.accounts[m1]!!.freeCents)
        assertEquals(3000L, st.accounts[m1]!!.reservedCents)
        assertEquals("REQUESTED", st.transfers.first().status)
        fail(st, ev("self", "transfer.request", m1, jsonObj("id" to "t2", "toId" to m1, "amountCents" to 100L)), "self_transfer")
        fail(st, ev("to-obs", "transfer.request", m1, jsonObj("id" to "t3", "toId" to obsId, "amountCents" to 100L)), "recipient_not_minor")
        // m2 has a debt of 2000 before receiving the transfer.
        st = addDebt(st, m2, "f2", 2000L, t0 + 10)
        st = apply(st, ev("exec", "transfer.execute", bankId, jsonObj("id" to "t1")))
        assertEquals("DONE", st.transfers.first().status)
        assertEquals(0L, st.accounts[m1]!!.reservedCents)
        // Garnish = min(2000, 80% of 3000 = 2400) = 2000; m2 gets 1000 free.
        assertEquals(0L, Reducer.totalDebtCents(st, m2))
        assertEquals(1000L, st.accounts[m2]!!.freeCents)
        assertEquals(102_000L, st.budgetAvailableCents) // base 100000 + 2000 garnish
        // A blocked sender causes automatic rejection and release on execute.
        var st2 = base(free1 = 5000)
        st2 = apply(st2, ev("tr2", "transfer.request", m1, jsonObj("id" to "t4", "toId" to m2, "amountCents" to 2000L)))
        st2 = apply(st2, ev("fc", "fine.create", govId, jsonObj("id" to "f3", "minorId" to m1, "title" to "x", "amountCents" to 100L, "reason" to "x")))
        st2 = apply(st2, ev("exec2", "transfer.execute", bankId, jsonObj("id" to "t4")))
        assertEquals("REJECTED", st2.transfers.first { it.id == "t4" }.status)
        assertEquals(5000L, st2.accounts[m1]!!.freeCents)
        assertEquals(0L, st2.accounts[m1]!!.reservedCents)
        // Explicit reject releases the sender reservation.
        var st3 = base(free1 = 5000)
        st3 = apply(st3, ev("tr3", "transfer.request", m1, jsonObj("id" to "t5", "toId" to m2, "amountCents" to 2000L)))
        st3 = apply(st3, ev("rej", "transfer.reject", bankId, jsonObj("id" to "t5", "reason" to "no")))
        assertEquals("REJECTED", st3.transfers.first().status)
        assertEquals(5000L, st3.accounts[m1]!!.freeCents)
        assertEquals(0L, st3.accounts[m1]!!.reservedCents)
    }

    // ---------- monthly close ----------

    private fun withTracker(st: CountryState, month: String, m1tax: Long, m1fines: Int, m2tax: Long, m2fines: Int): CountryState =
        st.copy(monthTrackers = mapOf(month to MonthTracker(month, mapOf(
            m1 to MinorMonthStats(grossCents = m1tax * 10, taxCents = m1tax, finesCreated = m1fines),
            m2 to MinorMonthStats(grossCents = m2tax * 10, taxCents = m2tax, finesCreated = m2fines)
        ))))

    @Test fun monthCloseSummariesAndGoodCitizenRetribution() {
        // Feb 10 2026 closes January 2026.
        var st = withTracker(base(caja = 500_000, budget = 100_000), "2026-01", m1tax = 5000, m1fines = 0, m2tax = 4000, m2fines = 1)
        st = apply(st, ev("ret", "retribution.set", govId, jsonObj("enabled" to true)))
        fail(st, ev("close-current", "month.close", bankId, jsonObj("month" to "2026-02")), "month_not_past")
        fail(st, ev("close-gov", "month.close", govId, jsonObj("month" to "2026-01")), "forbidden")
        fail(st, ev("close-bad", "month.close", bankId, jsonObj("month" to "2026-13")), "invalid_month")
        st = apply(st, ev("close", "month.close", bankId, jsonObj("month" to "2026-01")))
        assertEquals("2026-01", st.lastClosedMonth)
        val summary = st.monthlySummaries.first { it.month == "2026-01" }
        assertEquals(2, summary.perMinor.size)
        // m1 eligible: 10% of 5000 = 500; m2 has a fine -> 0.
        assertEquals(500L, summary.retributionPaidCents)
        assertEquals(500L, summary.perMinor.first { it.deviceId == m1 }.retributionCents)
        assertEquals(0L, summary.perMinor.first { it.deviceId == m2 }.retributionCents)
        assertEquals(99_500L, st.budgetAvailableCents)
        assertEquals(500L, st.accounts[m1]!!.freeCents)
        assertEquals(500L, st.monthTrackers["2026-01"]!!.perMinor[m1]!!.retributionCents)
        // Closing the same month again or older is rejected.
        fail(st, ev("close-again", "month.close", bankId, jsonObj("month" to "2026-01")), "month_already_closed")
        // March can close February; January guard prevents closing older than lastClosed.
        fail(st, ev("close-old", "month.close", bankId, jsonObj("month" to "2025-12")), "month_already_closed")
        // Retribution disabled -> no payment.
        var st2 = withTracker(base(), "2026-01", m1tax = 5000, m1fines = 0, m2tax = 0, m2fines = 0)
        st2 = apply(st2, ev("close2", "month.close", bankId, jsonObj("month" to "2026-01")))
        assertEquals(0L, st2.monthlySummaries.first().retributionPaidCents)
        // No cash -> no retribution even if enabled.
        var st3 = withTracker(base(caja = 0, budget = 100_000), "2026-01", m1tax = 5000, m1fines = 0, m2tax = 0, m2fines = 0)
        st3 = apply(st3, ev("ret3", "retribution.set", govId, jsonObj("enabled" to true)))
        st3 = apply(st3, ev("close3", "month.close", bankId, jsonObj("month" to "2026-01")))
        assertEquals(0L, st3.monthlySummaries.first().retributionPaidCents)
        // Budget available caps retribution and only pays what exists.
        var st4 = withTracker(base(caja = 500_000, budget = 300), "2026-01", m1tax = 5000, m1fines = 0, m2tax = 2000, m2fines = 0)
        st4 = apply(st4, ev("ret4", "retribution.set", govId, jsonObj("enabled" to true)))
        st4 = apply(st4, ev("close4", "month.close", bankId, jsonObj("month" to "2026-01")))
        // m1 wants 500 gets 300; m2 then gets 0 (budget exhausted).
        val s4 = st4.monthlySummaries.first()
        assertEquals(300L, s4.retributionPaidCents)
        assertEquals(300L, s4.perMinor.first { it.deviceId == m1 }.retributionCents)
        assertEquals(0L, s4.perMinor.first { it.deviceId == m2 }.retributionCents)
        // Debt at close disqualifies even with no fines created in the month.
        var st5 = withTracker(base(), "2026-01", m1tax = 5000, m1fines = 0, m2tax = 0, m2fines = 0)
        st5 = withTracker(addDebt(withFree(st5, m1, 0), m1, "f-debt", 1000L, jan10), "2026-01", m1tax = 5000, m1fines = 0, m2tax = 0, m2fines = 0)
        st5 = apply(st5, ev("ret5", "retribution.set", govId, jsonObj("enabled" to true)))
        st5 = apply(st5, ev("close5", "month.close", bankId, jsonObj("month" to "2026-01")))
        assertEquals(0L, st5.monthlySummaries.first().retributionPaidCents)
    }

    // ---------- adulthood settlement ----------

    @Test fun minorSettlementPaysDebtThenBalanceAndForgivesRest() {
        // Case A: free 12000, debt 5000 -> pays debt 5000, pays remaining 7000 real, settled, no forgiveness.
        var st = addDebt(withFree(base(caja = 500_000), m1, 12_000), m1, "f1", 5000L, t0)
        st = apply(st, ev("settle", "minor.settle", bankId, jsonObj("minorId" to m1)))
        assertEquals(true, st.members.first { it.deviceId == m1 }.settled)
        assertEquals(0L, st.accounts[m1]!!.freeCents)
        assertEquals(0L, st.accounts[m1]!!.reservedCents)
        assertEquals(0L, Reducer.totalDebtCents(st, m1))
        assertEquals(FineStatus.CLOSED, st.fines.first { it.id == "f1" }.status)
        assertEquals(500_000L - 7000L, st.cajaCents)
        assertEquals(105_000L, st.budgetAvailableCents) // +5000 debt payment
        // Case B: free 10000, debt 20000 -> pays 10000, forgives remaining 10000, real paid 0.
        var st2 = addDebt(withFree(base(caja = 500_000), m1, 10_000), m1, "f2", 20_000L, t0)
        st2 = apply(st2, ev("settle2", "minor.settle", bankId, jsonObj("minorId" to m1)))
        val f2 = st2.fines.first { it.id == "f2" }
        assertEquals(10_000L, f2.paidCents)
        assertEquals(0L, f2.debtCents)
        assertEquals(FineStatus.CLOSED, f2.status)
        assertEquals("MAYORIA_EDAD_PERDONADA", f2.resolution)
        assertEquals(0L, st2.accounts[m1]!!.freeCents)
        assertEquals(500_000L, st2.cajaCents)
        assertEquals(110_000L, st2.budgetAvailableCents)
        // Reserved balance or pending payment/transfer blocks settlement.
        val reserved = withFree(base(), m1, 1000).let { it.copy(accounts = it.accounts + (m1 to Account(m1, 1000, 100))) }
        fail(reserved, ev("s-res", "minor.settle", bankId, jsonObj("minorId" to m1)), "has_reserved")
        val pendingPay = withFree(base(), m1, 5000).let { s ->
            s.copy(paymentRequests = listOf(PaymentRequest("pp", m1, 1000L, "Pix", "x")))
        }
        fail(pendingPay, ev("s-pay", "minor.settle", bankId, jsonObj("minorId" to m1)), "has_pending_payment")
        val pendingTrState = withFree(base(), m2, 5000).let { s ->
            s.copy(transfers = listOf(Transfer("tt", m2, m1, 1000L)))
        }
        fail(pendingTrState, ev("s-tr", "minor.settle", bankId, jsonObj("minorId" to m2)), "has_pending_transfer")
        // Only Bank can settle.
        fail(base(), ev("s-gov", "minor.settle", govId, jsonObj("minorId" to m1)), "forbidden")
    }

    // ---------- helpers / math ----------

    @Test fun helpersTimeAndCoverage() {
        assertEquals("2026-02", Reducer.monthKey(t0, "UTC"))
        // 2026-02-01T02:00Z is still January 31 in Sao Paulo (UTC-3).
        val edge = Instant.parse("2026-02-01T02:00:00Z").toEpochMilli()
        assertEquals("2026-01", Reducer.monthKey(edge, "America/Sao_Paulo"))
        assertEquals("2026-02", Reducer.monthKey(edge, "UTC"))
        assertEquals("2026-01", Reducer.monthKey(edge, "Invalid/Zone"))
        assertEquals("2026-12", Reducer.addMonths("2026-11", 1))
        assertEquals("2027-01", Reducer.addMonths("2026-12", 1))
        assertEquals("2025-12", Reducer.previousMonth("2026-01"))
        // Half-up rounding.
        assertEquals(1L, Reducer.mulDivHalfUp(1, 1, 2))
        assertEquals(0L, Reducer.mulDivHalfUp(1, 1, 3))
        assertEquals(2L, Reducer.mulDivHalfUp(1, 5, 3)) // 1.666 -> 2
        assertEquals(500L, Reducer.realToCountryCents(1000, 500_000))
        assertEquals(1000L, Reducer.countryToRealCents(500, 500_000))
        assertEquals(1L, Reducer.countryToRealCentsFloor(3, 2_000_000)) // 1.5 floor 1
        // Coverage: obligations 0 -> 100%; else caja * rate >= obligations * 1e6.
        val zero = base(caja = 0, budget = 0, free1 = 0, free2 = 0, ratePpm = 500_000)
        assertTrue(Reducer.coverageOk(zero, 500_000))
        assertEquals(100.0, Reducer.coveragePercent(zero, 500_000)!!, 0.0001)
        val st = base(caja = 150_000, budget = 100_000, ratePpm = 1_000_000)
        assertTrue(Reducer.coverageOk(st, 1_000_000))
        assertEquals(150.0, Reducer.coveragePercent(st, 1_000_000)!!, 0.001)
        assertFalse(Reducer.coverageOk(st, 500_000))
        assertEquals(null, Reducer.coveragePercent(st, 0))
        assertEquals(100_000L, Reducer.obligationsCents(st))
        // disability: negative caja fails coverage.
        assertFalse(Reducer.coverageOk(st.copy(cajaCents = -1), 1_000_000))
        // Fine helper blocking states.
        val fineState = base().copy(fines = listOf(
            Fine("a", m1, "t", 100, status = FineStatus.PENDING),
            Fine("b", m1, "t", 100, status = FineStatus.ACCEPTED, debtCents = 50),
            Fine("c", m2, "t", 100, status = FineStatus.APPEAL_PENDING)
        ))
        assertTrue(Reducer.hasBlockingFine(fineState, m1))
        assertTrue(Reducer.hasBlockingFine(fineState, m2))
        assertEquals(50L, Reducer.totalDebtCents(fineState, m1))
        assertEquals(0L, Reducer.totalDebtCents(fineState, m2))
    }

    private fun addMemberState(st: CountryState, m: Member, author: String = govId): CountryState =
        apply(st, ev("add-${m.deviceId}", "member.added", author, jsonObj(
            "member" to kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(m))
        )))

    private fun memberPayload(m: Member) =
        kotlinx.serialization.json.Json.parseToJsonElement(AppJson.encodeToString(m))

    // ---------- roles, member config, recovery ----------

    @Test fun roleModuleVisibilityMatrix() {
        val all = listOf("home", "jobs", "fines", "payments", "transfers", "bank", "gov", "members", "ledger", "settings")
        assertTrue(all.all { Roles.canSeeModule(Roles.GOVERNMENT, it) })
        assertEquals(
            setOf("home", "bank", "jobs", "payments", "transfers", "settings"),
            all.filter { Roles.canSeeModule(Roles.BANK, it) }.toSet()
        )
        assertEquals(listOf("home", "bank", "jobs", "payments", "transfers", "settings"), modulesFor(Roles.BANK))
        // Bank must not see fines, payments, members, ledger or government modules.
        listOf("fines", "members", "ledger", "gov").forEach {
            assertFalse(Roles.canSeeModule(Roles.BANK, it))
        }
        // Every role's nav comes from the single modulesFor function.
        listOf(Roles.GOVERNMENT, Roles.BANK, Roles.OBSERVER, Roles.MINOR, "UNKNOWN").forEach { r ->
            assertEquals(modulesFor(r).toSet(), all.filter { Roles.canSeeModule(r, it) }.toSet())
        }
        assertEquals(
            setOf("home", "members", "ledger", "settings"),
            all.filter { Roles.canSeeModule(Roles.OBSERVER, it) }.toSet()
        )
        assertEquals(
            setOf("home", "jobs", "fines", "payments", "transfers", "settings"),
            all.filter { Roles.canSeeModule(Roles.MINOR, it) }.toSet()
        )
        assertEquals(setOf("home", "settings"), all.filter { Roles.canSeeModule("UNKNOWN", it) }.toSet())
        assertTrue(Roles.isReadOnly(Roles.OBSERVER))
        listOf(Roles.GOVERNMENT, Roles.BANK, Roles.MINOR, "UNKNOWN").forEach { assertFalse(Roles.isReadOnly(it)) }
    }

    @Test fun hardEventRolePolicyMatrix() {
        val govEvents = listOf(
            "member.role.set", "member.update", "member.delete", "rules.set", "maintenance.adjust", "inflation.set", "inflation.clear",
            "retribution.set", "budget.approve", "job.publish", "job.confirm", "job.reject", "job.cancel",
            "fine.create", "fine.appeal.resolve", "fine.indulto", "payment.gov",
            "app.update.approve", "app.update.cancel"
        )
        val minorEvents = listOf(
            "job.accept", "job.complete", "fine.accept", "fine.appeal", "fine.pay",
            "payment.request", "payment.cancel", "transfer.request"
        )
        val bankEvents = listOf(
            "payroll.issue", "payment.bank", "payment.settle", "payment.method.save", "payment.method.delete", "payment.method.seed",
            "transfer.execute", "transfer.reject",
            "rate.set", "cash.move", "month.close", "minor.settle"
        )
        val sharedEvents = listOf("member.added", "member.recover")
        govEvents.forEach {
            assertTrue(Roles.canCreateEvent(Roles.GOVERNMENT, it))
            assertFalse(Roles.canCreateEvent(Roles.BANK, it))
            assertFalse(Roles.canCreateEvent(Roles.MINOR, it))
            assertFalse(Roles.canCreateEvent(Roles.OBSERVER, it))
        }
        minorEvents.forEach {
            assertTrue(Roles.canCreateEvent(Roles.MINOR, it))
            assertFalse(Roles.canCreateEvent(Roles.GOVERNMENT, it))
            assertFalse(Roles.canCreateEvent(Roles.BANK, it))
            assertFalse(Roles.canCreateEvent(Roles.OBSERVER, it))
        }
        bankEvents.forEach {
            assertTrue(Roles.canCreateEvent(Roles.BANK, it))
            assertFalse(Roles.canCreateEvent(Roles.GOVERNMENT, it))
            assertFalse(Roles.canCreateEvent(Roles.MINOR, it))
            assertFalse(Roles.canCreateEvent(Roles.OBSERVER, it))
        }
        sharedEvents.forEach {
            assertTrue(Roles.canCreateEvent(Roles.GOVERNMENT, it))
            assertTrue(Roles.canCreateEvent(Roles.BANK, it))
            assertFalse(Roles.canCreateEvent(Roles.MINOR, it))
            assertFalse(Roles.canCreateEvent(Roles.OBSERVER, it))
        }
        // Reducer is the hard gate even if a screen calls with a forbidden role.
        val st = base()
        fail(st, ev("gate-bank-gov", "rules.set", bankId, jsonObj("taxBps" to 1000L, "maintenanceBps" to 0L)), "forbidden")
        fail(st, ev("gate-gov-bank", "cash.move", govId, jsonObj("direction" to "IN", "amountCents" to 100L, "reason" to "x")), "forbidden")
        fail(st, ev("gate-bank-minor", "payment.request", bankId, jsonObj("id" to "p1", "amountCents" to 100L, "method" to "Pix", "concept" to "x", "details" to "")), "forbidden")
        fail(st, ev("gate-observer", "member.role.set", obsId, jsonObj("memberId" to obsId, "role" to Roles.BANK)), "forbidden")
        fail(st, ev("gate-minor-gov", "budget.approve", m1, jsonObj("month" to "2026-02")), "forbidden")
        assertTrue(Roles.canCreateEvent(Roles.GOVERNMENT, "app.update.status"))
        assertTrue(Roles.canCreateEvent(Roles.BANK, "app.update.status"))
        assertTrue(Roles.canCreateEvent(Roles.MINOR, "app.update.status"))
        assertFalse(Roles.canCreateEvent(Roles.OBSERVER, "app.update.status"))
    }

    @Test fun memberRoleChangeRules() {
        val st = base()
        fail(st, ev("r-bank", "member.role.set", bankId, jsonObj("memberId" to obsId, "role" to Roles.BANK)), "forbidden")
        fail(st, ev("r-minor-target", "member.role.set", govId, jsonObj("memberId" to m1, "role" to Roles.OBSERVER)), "cannot_change_minor_role")
        fail(st, ev("r-minor-new", "member.role.set", govId, jsonObj("memberId" to obsId, "role" to Roles.MINOR)), "cannot_change_minor_role")
        fail(st, ev("r-invalid", "member.role.set", govId, jsonObj("memberId" to obsId, "role" to "KING")), "invalid_role")
        fail(st, ev("r-same", "member.role.set", govId, jsonObj("memberId" to obsId, "role" to Roles.OBSERVER)), "same_role")
        fail(st, ev("r-missing-role", "member.role.set", govId, jsonObj("memberId" to obsId)), "missing_role")
        fail(st, ev("r-missing-member", "member.role.set", govId, jsonObj("role" to Roles.BANK)), "missing_memberId")
        fail(st, ev("r-notfound", "member.role.set", govId, jsonObj("memberId" to "nope", "role" to Roles.BANK)), "member_not_found")

        val obsToBank = apply(st, ev("r-ok", "member.role.set", govId, jsonObj("memberId" to obsId, "role" to Roles.BANK, "reason" to "tesorería")))
        assertEquals(Roles.BANK, obsToBank.members.first { it.deviceId == obsId }.role)
        assertEquals("member.role.set", obsToBank.ledger.last().type)
        assertEquals(obsId, obsToBank.ledger.last().refId)
        // Never 0 Governments.
        fail(st, ev("r-last", "member.role.set", govId, jsonObj("memberId" to govId, "role" to Roles.OBSERVER)), "last_government")
        // Two Governments: demoting one is fine, promoting a third is not.
        val gov2 = member("gov2000000000000001", Roles.GOVERNMENT)
        val twoGov = addMemberState(st, gov2)
        fail(twoGov, ev("r-max", "member.role.set", govId, jsonObj("memberId" to bankId, "role" to Roles.GOVERNMENT)), "too_many_government")
        val oneGov = apply(twoGov, ev("r-demote", "member.role.set", govId, jsonObj("memberId" to govId, "role" to Roles.BANK)))
        assertEquals(1, oneGov.members.count { it.role == Roles.GOVERNMENT && it.active })
        assertEquals(Roles.BANK, oneGov.members.first { it.deviceId == govId }.role)
        val twoGovAgain = apply(oneGov, ev("r-promote", "member.role.set", gov2.deviceId, jsonObj("memberId" to obsId, "role" to Roles.GOVERNMENT)))
        assertEquals(2, twoGovAgain.members.count { it.role == Roles.GOVERNMENT && it.active })
        // Settled member cannot have its role changed.
        val settled = st.copy(members = st.members.map { if (it.deviceId == obsId) it.copy(settled = true) else it })
        fail(settled, ev("r-settled", "member.role.set", govId, jsonObj("memberId" to obsId, "role" to Roles.BANK)), "member_not_found")
    }

    @Test fun memberProfileUpdateRules() {
        val st = base()
        fail(st, ev("u-bank", "member.update", bankId, jsonObj("memberId" to m1, "name" to "X")), "forbidden")
        fail(st, ev("u-blank", "member.update", govId, jsonObj("memberId" to m1, "name" to " ")), "invalid_name")
        fail(st, ev("u-long", "member.update", govId, jsonObj("memberId" to m1, "name" to "a".repeat(81))), "invalid_name")
        fail(st, ev("u-notfound", "member.update", govId, jsonObj("memberId" to "x", "name" to "X")), "member_not_found")

        val renamed = apply(st, ev("u-obs", "member.update", govId, jsonObj("memberId" to obsId, "name" to "Abuela", "username" to "x", "doc" to "y")))
        val obs = renamed.members.first { it.deviceId == obsId }
        assertEquals("Abuela", obs.name)
        assertEquals("", obs.username)
        assertEquals("", obs.doc)

        fail(st, ev("u-dup-user", "member.update", govId, jsonObj("memberId" to m1, "name" to "N", "username" to "@U2", "doc" to "D1")), "duplicate_username")
        fail(st, ev("u-dup-doc", "member.update", govId, jsonObj("memberId" to m1, "name" to "N", "username" to "u1", "doc" to "d2")), "duplicate_doc")
        fail(st, ev("u-future", "member.update", govId, jsonObj("memberId" to m1, "name" to "N", "username" to "u1", "doc" to "D1", "birthDate" to "2026-02-11")), "invalid_birthdate")
        fail(st, ev("u-baddate", "member.update", govId, jsonObj("memberId" to m1, "name" to "N", "username" to "u1", "doc" to "D1", "birthDate" to "10/02/2015")), "invalid_birthdate")
        fail(st, ev("u-userlen", "member.update", govId, jsonObj("memberId" to m1, "name" to "N", "username" to "u".repeat(33), "doc" to "D1")), "invalid_member_fields")

        val updated = apply(st, ev("u-ok", "member.update", govId, jsonObj(
            "memberId" to m1, "name" to "Ana", "username" to "@ana", "doc" to "D9", "birthDate" to "2015-05-01"
        )))
        val ana = updated.members.first { it.deviceId == m1 }
        assertEquals("Ana", ana.name)
        assertEquals("ana", ana.username)
        assertEquals("D9", ana.doc)
        assertEquals("2015-05-01", ana.birthDate)
        assertEquals("member.update", updated.ledger.last().type)
        // Defaults keep previous values when blank.
        val kept = apply(updated, ev("u-keep", "member.update", govId, jsonObj("memberId" to m1, "name" to "Ana María", "username" to "", "doc" to "", "birthDate" to "")))
        val ana2 = kept.members.first { it.deviceId == m1 }
        assertEquals("Ana María", ana2.name)
        assertEquals("ana", ana2.username)
        assertEquals("D9", ana2.doc)
        assertEquals("2015-05-01", ana2.birthDate)
        val settled = st.copy(members = st.members.map { if (it.deviceId == m1) it.copy(settled = true) else it })
        fail(settled, ev("u-settled", "member.update", govId, jsonObj("memberId" to m1, "name" to "Z")), "member_not_found")
    }

    @Test fun memberRecoveryRemapsReferencesAndKeepsProfile() {
        var st = base(free1 = 5000, caja = 500_000, budget = 100_000)
        st = publishJob(st, id = "job-rec", baseCents = 1000, at = t0 + 1)
        st = apply(st, ev("acc-rec", "job.accept", m1, jsonObj("jobId" to "job-rec"), t0 + 10))
        // Requests must be created before the blocking fine exists.
        st = apply(st, ev("pay-rec", "payment.request", m1, jsonObj("id" to "p-rec", "amountCents" to 1000L, "method" to "Pix", "concept" to "C", "details" to "", "fields" to jsonObj("pix_code" to "123")), t0 + 20))
        st = apply(st, ev("tr-rec", "transfer.request", m1, jsonObj("id" to "t-rec", "toId" to m2, "amountCents" to 500L), t0 + 30))
        st = apply(st, ev("fine-rec", "fine.create", govId, jsonObj("id" to "f-rec", "minorId" to m1, "title" to "T", "amountCents" to 1000L, "reason" to "R"), t0 + 40))
        st = apply(st, ev("in-rec", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 1000L, "reason" to "x"), t0 + 50))
        st = apply(st, ev("plan-rec", "budget.approve", govId, jsonObj("month" to "2026-02", "projectedIncomeCents" to 1000L, "note" to "n"), t0 + 60))
        st = withTracker(st, "2026-01", m1tax = 500, m1fines = 0, m2tax = 0, m2fines = 0)
        st = apply(st, ev("close-rec", "month.close", bankId, jsonObj("month" to "2026-01"), t0 + 70))
        st = apply(st, ev("res-rec", "maintenance.adjust", govId, jsonObj("minorId" to m1, "extraBps" to 100L, "reason" to "x"), t0 + 75))

        val newId = "min1rec0000000000001"
        val replacement = Member(deviceId = newId, name = "ignored", role = Roles.MINOR, sigPubKey = "sig-new-m1", encPubKey = "enc-new-m1")
        val payload = jsonObj("oldDeviceId" to m1, "member" to memberPayload(replacement))

        fail(st, ev("rec-minor-author", "member.recover", m2, payload, t0 + 80), "forbidden")
        fail(st, ev("rec-missing-old", "member.recover", govId, jsonObj("member" to memberPayload(replacement)), t0 + 80), "missing_oldDeviceId")
        fail(st, ev("rec-missing-member", "member.recover", govId, jsonObj("oldDeviceId" to m1), t0 + 80), "missing_member")
        fail(st, ev("rec-notfound", "member.recover", govId, jsonObj("oldDeviceId" to "nope", "member" to memberPayload(replacement)), t0 + 80), "member_not_found")
        fail(st, ev("rec-same", "member.recover", govId, jsonObj("oldDeviceId" to m1, "member" to memberPayload(replacement.copy(deviceId = m1))), t0 + 80), "same_device")
        fail(st, ev("rec-dup-device", "member.recover", govId, jsonObj("oldDeviceId" to m1, "member" to memberPayload(replacement.copy(deviceId = m2))), t0 + 80), "duplicate_device")
        fail(st, ev("rec-dup-key", "member.recover", govId, jsonObj("oldDeviceId" to m1, "member" to memberPayload(replacement.copy(sigPubKey = "sig-$govId"))), t0 + 80), "duplicate_key")
        fail(st, ev("rec-role", "member.recover", govId, jsonObj("oldDeviceId" to m1, "member" to memberPayload(replacement.copy(role = Roles.OBSERVER))), t0 + 80), "invalid_role")
        fail(st, ev("rec-blank", "member.recover", govId, jsonObj("oldDeviceId" to m1, "member" to memberPayload(replacement.copy(sigPubKey = ""))), t0 + 80), "invalid_member_fields")
        val settled = st.copy(members = st.members.map { if (it.deviceId == m1) it.copy(settled = true) else it })
        fail(settled, ev("rec-settled", "member.recover", govId, payload, t0 + 80), "member_not_found")
        // Bank cannot recover a Government member.
        val govReplacement = Member(deviceId = "gov1rec0000000000001", name = "G", role = Roles.GOVERNMENT, sigPubKey = "sig-new-gov", encPubKey = "enc-new-gov")
        fail(st, ev("rec-bank-gov", "member.recover", bankId, jsonObj("oldDeviceId" to govId, "member" to memberPayload(govReplacement)), t0 + 80), "forbidden")

        val rec = apply(st, ev("rec-ok", "member.recover", govId, payload, t0 + 90))
        assertTrue(rec.members.none { it.deviceId == m1 })
        val m = rec.members.first { it.deviceId == newId }
        assertEquals(Roles.MINOR, m.role)
        assertEquals("Name-$m1", m.name)
        assertEquals("u1", m.username)
        assertEquals("D1", m.doc)
        assertEquals("sig-new-m1", m.sigPubKey)
        assertEquals("enc-new-m1", m.encPubKey)
        assertTrue(m.active)
        assertFalse(m.settled)
        // Account balances, reservations and maintenance adjustments remapped.
        assertFalse(rec.accounts.containsKey(m1))
        assertEquals(st.accounts[m1]!!.freeCents, rec.accounts[newId]!!.freeCents)
        assertEquals(st.accounts[m1]!!.reservedCents, rec.accounts[newId]!!.reservedCents)
        assertEquals(newId, rec.accounts[newId]!!.deviceId)
        assertEquals(100L, rec.maintenanceAdjustments[newId])
        assertFalse(rec.maintenanceAdjustments.containsKey(m1))
        // Jobs, fines, payments, transfers.
        val job = rec.jobs.first { it.id == "job-rec" }
        assertEquals(newId, job.assigneeId)
        assertEquals(newId, job.instances.first().minorId)
        assertEquals(newId, rec.fines.first { it.id == "f-rec" }.minorId)
        assertEquals(newId, rec.paymentRequests.first { it.id == "p-rec" }.minorId)
        assertEquals(newId, rec.transfers.first { it.id == "t-rec" }.fromId)
        // Trackers, summaries, ledger.
        assertTrue(rec.monthTrackers["2026-01"]!!.perMinor.containsKey(newId))
        assertFalse(rec.monthTrackers["2026-01"]!!.perMinor.containsKey(m1))
        assertTrue(rec.monthlySummaries.first { it.month == "2026-01" }.perMinor.any { it.deviceId == newId })
        assertTrue(rec.ledger.none { it.actorId == m1 || it.refId == m1 })
        assertTrue(rec.ledger.any { it.actorId == newId })
        assertEquals("member.recover", rec.ledger.last().type)
        assertEquals(newId, rec.ledger.last().refId)
        // Old device key no longer matches the active member list.
        assertTrue(rec.members.none { it.sigPubKey == "sig-$m1" })
    }

    @Test fun recoveringGovernmentRemapsCreatedByAndBudgetPlan() {
        val gov2Id = "gov2000000000000001"
        var st = addMemberState(base(), member(gov2Id, Roles.GOVERNMENT))
        st = apply(st, ev("plan-g", "budget.approve", govId, jsonObj("month" to "2026-02", "projectedIncomeCents" to 100L)))
        val newGovId = "gov1rec0000000000001"
        val replacement = Member(deviceId = newGovId, name = "G", role = Roles.GOVERNMENT, sigPubKey = "sig-new-gov", encPubKey = "enc-new-gov")
        val rec = apply(st, ev("rec-gov", "member.recover", gov2Id, jsonObj("oldDeviceId" to govId, "member" to memberPayload(replacement)), t0 + 5))
        assertTrue(rec.members.any { it.deviceId == newGovId && it.role == Roles.GOVERNMENT && it.active })
        assertTrue(rec.members.none { it.deviceId == govId })
        assertEquals(newGovId, rec.createdBy)
        assertEquals(newGovId, rec.budgetPlans["2026-02"]!!.approvedBy)
        assertEquals(2, rec.members.count { it.role == Roles.GOVERNMENT && it.active }) // newGov + gov2
    }

    @Test fun recoveryGrantSignEncodeDecodeAndValidate() {
        val seed = Crypto.randomBytes(32)
        val pub = Crypto.b64(Crypto.ed25519PublicFromSeed(seed))
        val dev = Crypto.deviceIdFromSigPub(pub)
        val g = RecoveryGrant(
            grantId = "grant-1",
            countryId = cid,
            memberId = m1,
            memberName = "Ana",
            memberRole = Roles.MINOR,
            inviterDeviceId = dev,
            inviterName = "Abuelo",
            inviterSigPubKey = pub,
            inviterEncPubKey = "enc-x",
            relayUrl = "https://relay.example",
            expiresAt = 2_000_000L
        )
        assertFalse(verifyRecoveryGrant(g))
        val signed = signRecoveryGrant(g, seed)
        assertTrue(verifyRecoveryGrant(signed))
        val code = encodeRecoveryGrant(signed)
        assertTrue(code.startsWith(RECOVERY_PREFIX))
        assertEquals(signed, decodeRecoveryGrant(code))
        // Raw JSON is accepted; invite prefix is rejected.
        assertNull(decodeRecoveryGrant(code.replaceFirst(RECOVERY_PREFIX, INVITE_PREFIX)))
        assertNull(decodeRecoveryGrant("basura"))
        // Any tampering invalidates the signature.
        assertFalse(verifyRecoveryGrant(signed.copy(memberRole = Roles.GOVERNMENT)))
        assertFalse(verifyRecoveryGrant(signed.copy(expiresAt = signed.expiresAt + 1)))
        assertFalse(verifyRecoveryGrant(signed.copy(memberId = m2)))
        assertFalse(verifyRecoveryGrant(signed.copy(signature = "")))
        val otherPub = Crypto.b64(Crypto.ed25519PublicFromSeed(Crypto.randomBytes(32)))
        val wrongKey = signed.copy(inviterSigPubKey = otherPub, inviterDeviceId = Crypto.deviceIdFromSigPub(otherPub))
        assertFalse(verifyRecoveryGrant(signRecoveryGrant(wrongKey, seed)))
    }

    @Test fun minorOwnAvatarAndPrivacyHelpers() {
        var st = base(free1 = 5000, caja = 300_000, budget = 100_000)
        st = apply(st, ev("av-1", "member.avatar", m1, jsonObj("avatar" to "FOTO-M1")))
        assertEquals("FOTO-M1", st.members.first { it.deviceId == m1 }.avatar)
        assertEquals("member.avatar", st.ledger.last().type)
        fail(st, ev("av-obs", "member.avatar", obsId, jsonObj("avatar" to "x")), "forbidden")
        fail(st, ev("av-big", "member.avatar", m1, jsonObj("avatar" to "x".repeat(20001))), "invalid_member_fields")
        assertTrue(Roles.canCreateEvent(Roles.MINOR, "member.avatar"))
        assertFalse(Roles.canCreateEvent(Roles.OBSERVER, "member.avatar"))

        // Minor movement helper: only own actions, fines, jobs, payments and transfers; no country cash/rules.
        var mv = base(free1 = 5000)
        mv = apply(mv, ev("cash-global", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 10_000L, "reason" to "x")))
        mv = apply(mv, ev("rule-global", "rules.set", govId, jsonObj("taxBps" to 1000L, "maintenanceBps" to 0L)))
        mv = apply(mv, ev("fine-m1", "fine.create", govId, jsonObj("id" to "f1", "minorId" to m1, "title" to "M1", "amountCents" to 100L, "reason" to "x")))
        mv = apply(mv, ev("fine-m2", "fine.create", govId, jsonObj("id" to "f2", "minorId" to m2, "title" to "M2", "amountCents" to 100L, "reason" to "x")))
        mv = apply(mv, ev("m1-act", "fine.accept", m1, jsonObj("fineId" to "f1")))
        val m1Mov = Reducer.minorMovements(mv, m1)
        assertTrue(m1Mov.any { it.type == "fine.create" && it.refId == "f1" })
        assertTrue(m1Mov.any { it.type == "fine.accept" && it.actorId == m1 })
        assertTrue(m1Mov.none { it.refId == "f2" })
        assertTrue(m1Mov.none { it.type == "cash.move" || it.type == "rules.set" })

        // Bank auto-payroll helper: confirmed instances are pending until payroll is issued.
        var jobSt = base(approvedMonth = "2026-02")
        jobSt = publishJob(jobSt, id = "job-auto", baseCents = 1000, at = t0 + 1)
        jobSt = acceptedCompleted(jobSt, jobId = "job-auto", acceptId = "acc-auto", at = t0 + 10)
        jobSt = apply(jobSt, ev("conf-auto", "job.confirm", govId, jsonObj("jobId" to "job-auto", "instanceId" to "acc-auto", "percent" to 100, "reason" to ""), t0 + 20))
        assertEquals(listOf("job-auto" to "acc-auto"), Reducer.pendingPayroll(jobSt))
        jobSt = apply(jobSt, ev("pay-auto", "payroll.issue", bankId, jsonObj("jobId" to "job-auto", "instanceId" to "acc-auto"), t0 + 30))
        assertTrue(Reducer.pendingPayroll(jobSt).isEmpty())
        assertTrue(jobSt.accounts[m1]!!.freeCents > 0)
    }

    @Test fun paymentMethodFormsPixPhotoTemporaryAndNoCancelAfterApproval() {
        var st = base(free1 = 20_000)
        // Bank configures a method with a required text field and one photo field.
        st = apply(st, ev("m-save", "payment.method.save", bankId, jsonObj(
            "name" to "Pix",
            "active" to true,
            "requireAnyField" to true,
            "fields" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.buildJsonObject {
                    put("key", kotlinx.serialization.json.JsonPrimitive("pix_code")); put("label", kotlinx.serialization.json.JsonPrimitive("Código Pix")); put("type", kotlinx.serialization.json.JsonPrimitive("text")); put("required", kotlinx.serialization.json.JsonPrimitive(false))
                })
                add(kotlinx.serialization.json.buildJsonObject {
                    put("key", kotlinx.serialization.json.JsonPrimitive("pix_qr")); put("label", kotlinx.serialization.json.JsonPrimitive("Foto QR")); put("type", kotlinx.serialization.json.JsonPrimitive("photo")); put("required", kotlinx.serialization.json.JsonPrimitive(false))
                })
            }
        )))
        fail(st, ev("m-gov", "payment.method.save", govId, jsonObj("name" to "X", "fields" to kotlinx.serialization.json.buildJsonArray { })), "forbidden")
        val pix = st.paymentMethods.first { it.name == "Pix" }
        assertEquals(listOf("pix_code", "pix_qr"), pix.fields.map { it.key })

        // Pix without code nor QR photo is rejected.
        fail(st, ev("p-none", "payment.request", m1, jsonObj("id" to "p-none", "amountCents" to 1000L, "method" to "Pix", "concept" to "x", "details" to "", "fields" to jsonObj("pix_holder" to "Ana"))), "missing_pix_data")
        // Pix with QR photo is accepted and photo is visible in the immutable request snapshot.
        val photo = "QUJD"
        st = apply(st, ev("p-photo", "payment.request", m1, jsonObj("id" to "p-photo", "amountCents" to 1000L, "method" to "Pix", "concept" to "Libro", "details" to "", "fields" to jsonObj("pix_qr" to photo))))
        val req = st.paymentRequests.first { it.id == "p-photo" }
        assertEquals(photo, req.fields["pix_qr"])
        assertEquals(2, req.fieldDefs.size)
        // Government approves and pays immediately; minor can no longer cancel; photo is stripped.
        st = apply(st, ev("p-gov", "payment.gov", govId, jsonObj("id" to "p-photo", "approve" to true, "reason" to "")))
        val paid = st.paymentRequests.first { it.id == "p-photo" }
        assertEquals(PaymentStatus.PAID, paid.status)
        fail(st, ev("p-cancel", "payment.cancel", m1, jsonObj("id" to "p-photo")), "invalid_status")
        assertTrue(paid.fields["pix_qr"] == null)
        assertEquals("Libro", paid.codeOrConcept())
        assertTrue(paid.realAmountCents > 0)
        // Rejected request also strips photo and returns reserved money.
        st = apply(st, ev("p-rej-req", "payment.request", m1, jsonObj("id" to "p-rej", "amountCents" to 2000L, "method" to "Pix", "concept" to "Cine", "details" to "", "fields" to jsonObj("pix_code" to "000201", "pix_qr" to photo))))
        val beforeRejectFree = st.accounts[m1]!!.freeCents
        st = apply(st, ev("p-rej", "payment.gov", govId, jsonObj("id" to "p-rej", "approve" to false, "reason" to "no")))
        val rejected = st.paymentRequests.first { it.id == "p-rej" }
        assertEquals(PaymentStatus.REJECTED, rejected.status)
        assertTrue(rejected.fields["pix_qr"] == null)
        assertEquals(beforeRejectFree + 2000L, st.accounts[m1]!!.freeCents)
        // Minor cancel is only allowed while REQUESTED.
        st = apply(st, ev("p-req2", "payment.request", m1, jsonObj("id" to "p-req2", "amountCents" to 1000L, "method" to "Pix", "concept" to "x", "details" to "", "fields" to jsonObj("pix_code" to "123"))))
        st = apply(st, ev("p-cancel2", "payment.cancel", m1, jsonObj("id" to "p-req2")))
        assertEquals(PaymentStatus.CANCELLED, st.paymentRequests.first { it.id == "p-req2" }.status)
    }

    private fun PaymentRequest.codeOrConcept(): String = concept

    @Test fun builtInPaymentMethodsSeedAndRealCashPayout() {
        var st = base(free1 = 20_000, caja = 1_000_000, ratePpm = 2_000_000)
            .copy(paymentMethods = listOf(PaymentMethod("Pix")))
        st = apply(st, ev("seed", "payment.method.seed", bankId, jsonObj()))
        assertTrue(st.paymentMethods.any { it.name == "Pago Móvil" })
        assertTrue(st.paymentMethods.any { it.name == "Transferencia bancaria" })
        assertEquals(listOf("pm_banco", "pm_cedula", "pm_telefono", "monto"), st.paymentMethods.first { it.name == "Pago Móvil" }.fields.map { it.key })
        assertTrue(st.paymentMethods.first { it.name == "Transferencia bancaria" }.fields.any { it.key == "tb_cuenta" })
        fail(st, ev("seed-bank", "payment.method.seed", govId, jsonObj()), "forbidden")
        fail(st, ev("seed-again", "payment.method.seed", bankId, jsonObj()), "methods_already_present")
        // Pago Móvil requires bank code, cédula, phone and real amount field; amount shown/validated.
        fail(st, ev("pm-missing", "payment.request", m1, jsonObj("id" to "pm0", "amountCents" to 2000L, "method" to "Pago Móvil", "concept" to "Recarga", "details" to "", "fields" to jsonObj("pm_banco" to "0102"))), "missing_payment_field")
        st = apply(st, ev("pm-req", "payment.request", m1, jsonObj("id" to "pm1", "amountCents" to 2000L, "method" to "Pago Móvil", "concept" to "Recarga", "details" to "", "fields" to jsonObj("pm_banco" to "0102", "pm_cedula" to "V123", "pm_telefono" to "04141234567", "monto" to "1.00 real"))))
        val req = st.paymentRequests.first { it.id == "pm1" }
        assertEquals("1.00 real", req.fields["monto"])
        assertEquals("0102", req.fields["pm_banco"])
        // Rate 2 BRL per 1 real => 2000 BRL = 1000 real cents; immediate payout debits that from real cash.
        val cajaBefore = st.cajaCents
        st = apply(st, ev("pm-pay", "payment.gov", govId, jsonObj("id" to "pm1", "approve" to true, "reason" to "")))
        val paid = st.paymentRequests.first { it.id == "pm1" }
        assertEquals(PaymentStatus.PAID, paid.status)
        assertEquals(2_000_000L, paid.rateUsedPpm)
        assertEquals(1000L, paid.realAmountCents)
        assertEquals(cajaBefore - 1000L, st.cajaCents)
        assertEquals(0L, st.accounts[m1]!!.reservedCents)
    }

    @Test fun memberDeleteEraseOrReturnMoneyAndLedgerDecimalDescriptions() {
        assertEquals("2.00 BRL", Reducer.money(200, "BRL"))
        assertEquals("150.00 BRL", Reducer.money(15_000, "BRL"))
        var st = base(free1 = 15_000, caja = 300_000, budget = 100_000)
        st = apply(st, ev("pr-desc", "payment.request", m1, jsonObj("id" to "p-desc", "amountCents" to 200L, "method" to "Pix", "concept" to "Chicle", "details" to "", "fields" to jsonObj("pix_code" to "123"))))
        assertTrue(st.ledger.last().description.contains("2.00 BRL reservado"))
        assertFalse(st.ledger.last().description.contains("200 reservado"))
        // Pending payment blocks deletion.
        fail(st, ev("del-pending", "member.delete", govId, jsonObj("memberId" to m1, "moneyAction" to "budget")), "member_has_pending")
        // Cancel it, then only Government can delete; cannot delete self; action required/valid.
        st = apply(st, ev("cancel-desc", "payment.cancel", m1, jsonObj("id" to "p-desc")))
        fail(st, ev("del-bank", "member.delete", bankId, jsonObj("memberId" to m1, "moneyAction" to "erase")), "forbidden")
        fail(st, ev("del-self", "member.delete", govId, jsonObj("memberId" to govId, "moneyAction" to "erase")), "cannot_delete_self")
        fail(st, ev("del-missing", "member.delete", govId, jsonObj("memberId" to m1)), "missing_money_action")
        fail(st, ev("del-badaction", "member.delete", govId, jsonObj("memberId" to m1, "moneyAction" to "other")), "invalid_money_action")
        fail(st, ev("del-notfound", "member.delete", govId, jsonObj("memberId" to "nope", "moneyAction" to "erase")), "member_not_found")
        // Erase: balance disappears, country budget unchanged.
        val erased = apply(st, ev("del-erase", "member.delete", govId, jsonObj("memberId" to m1, "moneyAction" to "erase")))
        assertTrue(erased.members.none { it.deviceId == m1 })
        assertFalse(erased.accounts.containsKey(m1))
        assertEquals(100_000L, erased.budgetAvailableCents)
        assertTrue(erased.ledger.last().description.contains("eliminado 150.00 BRL"))
        // Return to available budget: budget increases by the member's free balance.
        val returned = apply(st, ev("del-budget", "member.delete", govId, jsonObj("memberId" to m1, "moneyAction" to "budget")))
        assertTrue(returned.members.none { it.deviceId == m1 })
        assertFalse(returned.accounts.containsKey(m1))
        assertEquals(115_000L, returned.budgetAvailableCents)
        assertTrue(returned.ledger.last().description.contains("retribuido al presupuesto 150.00 BRL"))
        // Member with open fine cannot be deleted.
        val withFine = apply(st, ev("fine-open", "fine.create", govId, jsonObj("id" to "fo", "minorId" to m1, "title" to "T", "amountCents" to 100L, "reason" to "R")))
        fail(withFine, ev("del-fine", "member.delete", govId, jsonObj("memberId" to m1, "moneyAction" to "erase")), "member_has_pending")
    }

    @Test fun appUpdateAnnouncementRules() {
        var st = base()
        val sha = "a".repeat(64)
        val url = "https://github.com/aceroraas/migov/releases/download/v1.2.0/migov-v1.2.0.apk"
        fail(st, ev("up-bank", "app.update.approve", bankId, jsonObj("versionCode" to 3L, "versionName" to "1.2.0", "apkUrl" to url, "sha256" to sha)), "forbidden")
        fail(st, ev("up-url", "app.update.approve", govId, jsonObj("versionCode" to 3L, "versionName" to "1.2.0", "apkUrl" to "https://evil.example/a.apk", "sha256" to sha)), "invalid_apk_url")
        fail(st, ev("up-sha", "app.update.approve", govId, jsonObj("versionCode" to 3L, "versionName" to "1.2.0", "apkUrl" to url, "sha256" to "xyz")), "invalid_sha256")
        fail(st, ev("up-code", "app.update.approve", govId, jsonObj("versionCode" to 0L, "versionName" to "1.2.0", "apkUrl" to url, "sha256" to sha)), "invalid_version")
        st = apply(st, ev("up-ok", "app.update.approve", govId, jsonObj("versionCode" to 3L, "versionName" to "1.2.0", "apkUrl" to url, "sha256" to sha, "required" to true, "notes" to "Fix")))
        val approved = st.approvedUpdate!!
        assertEquals(3L, approved.versionCode)
        assertEquals("1.2.0", approved.versionName)
        assertTrue(approved.required)
        assertEquals(govId, approved.approvedBy)
        // Devices report their update status (minor allowed, observer forbidden).
        st = apply(st, ev("up-status", "app.update.status", m1, jsonObj("versionCode" to 3L, "versionName" to "1.2.0", "status" to "DOWNLOADING", "detail" to "")))
        assertEquals("DOWNLOADING", st.appUpdates.getValue(m1).status)
        fail(st, ev("up-status-obs", "app.update.status", obsId, jsonObj("versionCode" to 3L, "versionName" to "1.2.0", "status" to "READY")), "forbidden")
        fail(st, ev("up-status-bad", "app.update.status", m1, jsonObj("versionCode" to 3L, "versionName" to "1.2.0", "status" to "WHATEVER")), "invalid_status")
        // Cannot announce an older version than the already approved one.
        fail(st, ev("up-old", "app.update.approve", govId, jsonObj("versionCode" to 2L, "versionName" to "1.1.0", "apkUrl" to url, "sha256" to sha)), "old_update_version")
        // Government can withdraw the announcement; non-government cannot.
        fail(st, ev("up-cancel-bank", "app.update.cancel", bankId, jsonObj()), "forbidden")
        val canceled = apply(st, ev("up-cancel", "app.update.cancel", govId, jsonObj()))
        assertNull(canceled.approvedUpdate)
        // Without a new announcement, nothing is forced again.
        fail(canceled, ev("up-cancel-again", "app.update.cancel", govId, jsonObj()), "no_update")
    }

    @Test fun governmentAndBankCanBeCombinedOnOneMember() {
        var st = base()
        // Government promotes its own member to Government+Bank: can now author both kinds of events.
        st = apply(st, ev("combine-gov", "member.role.set", govId, jsonObj(
            "memberId" to govId,
            "roles" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(Roles.GOVERNMENT))
                add(kotlinx.serialization.json.JsonPrimitive(Roles.BANK))
            }
        )))
        val combined = st.members.first { it.deviceId == govId }
        assertEquals(Roles.GOVERNMENT, combined.role)
        assertTrue(combined.hasRole(Roles.GOVERNMENT))
        assertTrue(combined.hasRole(Roles.BANK))
        assertEquals(Roles.GOVERNMENT + "+" + Roles.BANK, Roles.GOVERNMENT + "+" + Roles.BANK)
        st = apply(st, ev("comb-cash", "cash.move", govId, jsonObj("direction" to "IN", "amountCents" to 1000L, "reason" to "aporte")))
        assertEquals(2_001_000L, st.cajaCents)
        st = apply(st, ev("comb-rules", "rules.set", govId, jsonObj("taxBps" to 1200L, "maintenanceBps" to 100L)))
        assertEquals(1200L, st.taxBps)
        st = apply(st, ev("comb-method", "payment.method.save", govId, jsonObj(
            "name" to "Efectivo", "active" to true, "requireAnyField" to true,
            "fields" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.buildJsonObject {
                    put("key", kotlinx.serialization.json.JsonPrimitive("nota")); put("label", kotlinx.serialization.json.JsonPrimitive("Nota")); put("type", kotlinx.serialization.json.JsonPrimitive("text")); put("required", kotlinx.serialization.json.JsonPrimitive(true))
                })
            }
        )))
        assertTrue(st.paymentMethods.any { it.name == "Efectivo" })
        // Modules union: combined sees everything; single Government/Bank stay as before.
        assertTrue(Roles.modulesForRoles(combined.effectiveRoles()).containsAll(listOf("gov", "bank", "members", "fines")))
        // Combining Observer with another role is rejected.
        fail(st, ev("comb-bad", "member.role.set", govId, jsonObj(
            "memberId" to bankId,
            "roles" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(Roles.BANK))
                add(kotlinx.serialization.json.JsonPrimitive(Roles.OBSERVER))
            }
        )), "invalid_role_combination")
        // Minors can never be combined or change role.
        fail(st, ev("comb-minor", "member.role.set", govId, jsonObj(
            "memberId" to m1,
            "roles" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(Roles.GOVERNMENT))
            }
        )), "cannot_change_minor_role")
        // Bank can be promoted to Government+Bank too (result would have 2 Governments).
        val promoted = apply(st, ev("comb-bank", "member.role.set", govId, jsonObj(
            "memberId" to bankId,
            "roles" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(Roles.GOVERNMENT))
                add(kotlinx.serialization.json.JsonPrimitive(Roles.BANK))
            }
        )))
        val b = promoted.members.first { it.deviceId == bankId }
        assertTrue(b.hasRole(Roles.GOVERNMENT) && b.hasRole(Roles.BANK))
        assertEquals(2, promoted.members.count { it.hasRole(Roles.GOVERNMENT) && it.active })
    }

    @Test fun recurringOpenJobVacanciesArePerOccurrenceDay() {
        var st = base(approvedMonth = "2026-02", caja = 1_000_000, budget = 100_000)
        st = apply(st, ev("pub-rec-open", "job.publish", govId, jsonObj(
            "id" to "rec-open", "title" to "Reparto", "description" to "", "baseCents" to 1000L,
            "open" to true, "assigneeId" to null, "plazas" to 1, "deadlineAt" to 0L,
            "payMode" to "DIRECT", "payDay" to 0,
            "repeatDays" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(3)); add(kotlinx.serialization.json.JsonPrimitive(5))
            },
            "maxPerMinor" to 1
        ), t0))
        val wed = "rec-open-2026-02-11"
        val fri = "rec-open-2026-02-13"
        // Someone takes Wednesday's occurrence: only that Wednesday is occupied, not all Wednesdays/Fridays.
        st = apply(st, ev("rec-wed-m1", "job.accept", m1, jsonObj("jobId" to wed), t0 + 10))
        fail(st, ev("rec-wed-m2", "job.accept", m2, jsonObj("jobId" to wed), t0 + 11), "no_plazas")
        st = apply(st, ev("rec-fri-m2", "job.accept", m2, jsonObj("jobId" to fri), t0 + 12))
        // Another Wednesday (next week) is independent and still free for m1/m2.
        st = apply(st, ev("rec-wed2-m2", "job.accept", m2, jsonObj("jobId" to "rec-open-2026-02-18"), t0 + 13))
        assertEquals(1, st.jobs.first { it.id == wed }.instances.size)
        assertEquals(1, st.jobs.first { it.id == fri }.instances.size)
        assertEquals(1, st.jobs.first { it.id == "rec-open-2026-02-18" }.instances.size)
        // A 2-plaza open job lets two different minors take it independently.
        st = apply(st, ev("pub-two", "job.publish", govId, jsonObj(
            "id" to "two-slots", "title" to "Dos plazas", "description" to "", "baseCents" to 1000L,
            "open" to true, "assigneeId" to null, "plazas" to 2, "deadlineAt" to 0L,
            "payMode" to "DIRECT", "payDay" to 0, "maxPerMinor" to 1
        ), t0 + 20))
        val m3 = member("min3000000000000001", Roles.MINOR, "D3", "u3")
        st = apply(st, ev("add-m3", "member.added", govId, jsonObj("member" to memberPayload(m3))))
        st = apply(st, ev("two-m1", "job.accept", m1, jsonObj("jobId" to "two-slots"), t0 + 30))
        st = apply(st, ev("two-m2", "job.accept", m2, jsonObj("jobId" to "two-slots"), t0 + 31))
        fail(st, ev("two-m3", "job.accept", m3.deviceId, jsonObj("jobId" to "two-slots"), t0 + 32), "no_plazas")
        assertEquals(2, st.jobs.first { it.id == "two-slots" }.instances.map { it.minorId }.toSet().size)
    }

    @Test fun jobCancelDeleteOnlyForUnworkedAndNeverInHistory() {
        var st = base(approvedMonth = "2026-02", budget = 100_000)
        st = apply(st, ev("pub-del", "job.publish", govId, jsonObj(
            "id" to "del-1", "title" to "Directo", "description" to "", "baseCents" to 1000L,
            "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L,
            "payMode" to "DIRECT", "payDay" to 0
        ), t0))
        fail(st, ev("del-bank", "job.delete", bankId, jsonObj("jobId" to "del-1")), "forbidden")
        // A real accepted delivery can neither be cancelled nor deleted.
        var working = apply(st, ev("acc-del", "job.accept", m1, jsonObj("jobId" to "del-1"), t0 + 10))
        fail(working, ev("can-work", "job.cancel", govId, jsonObj("jobId" to "del-1")), "job_has_active_instances")
        fail(working, ev("del-work", "job.delete", govId, jsonObj("jobId" to "del-1")), "job_has_work")
        working = apply(working, ev("comp-del", "job.complete", m1, jsonObj("jobId" to "del-1", "instanceId" to "acc-del", "note" to "ok"), t0 + 20))
        working = apply(working, ev("conf-del", "job.confirm", govId, jsonObj("jobId" to "del-1", "instanceId" to "acc-del", "percent" to 100, "reason" to ""), t0 + 30))
        assertTrue(working.jobs.first { it.id == "del-1" }.instances.any { it.status == InstanceStatus.PAID })
        // Paid/completed jobs are read-only historical accounting records.
        fail(working, ev("can-paid", "job.cancel", govId, jsonObj("jobId" to "del-1")), "job_has_active_instances")
        fail(working, ev("del-paid", "job.delete", govId, jsonObj("jobId" to "del-1")), "job_has_work")

        // Cancel an unworked open job: releases budget, marks cancelled, and writes no ledger/history entry.
        var openSt = apply(st, ev("pub-open-del", "job.publish", govId, jsonObj(
            "id" to "open-del", "title" to "Abierto", "description" to "", "baseCents" to 2000L,
            "open" to true, "assigneeId" to null, "plazas" to 2, "deadlineAt" to 0L,
            "payMode" to "DIRECT", "payDay" to 0
        ), t0 + 1))
        assertEquals(95_000L, openSt.budgetAvailableCents)
        assertEquals(5000L, openSt.budgetCommittedCents)
        val ledgerBeforeCancel = openSt.ledger.size
        val cancelled = apply(openSt, ev("can-open", "job.cancel", govId, jsonObj("jobId" to "open-del", "reason" to "x"), t0 + 2))
        val cj = cancelled.jobs.first { it.id == "open-del" }
        assertTrue(cj.cancelled)
        assertFalse(cj.active)
        assertEquals(0L, cj.committedCents)
        assertEquals(1000L, cancelled.budgetCommittedCents)
        assertEquals(99_000L, cancelled.budgetAvailableCents)
        assertEquals(ledgerBeforeCancel, cancelled.ledger.size)
        // Deleting a cancelled/unworked job removes it completely and is not written to history either.
        val deletedCancelled = apply(cancelled, ev("del-cancelled", "job.delete", govId, jsonObj("jobId" to "open-del"), t0 + 3))
        assertTrue(deletedCancelled.jobs.none { it.id == "open-del" })
        assertEquals(ledgerBeforeCancel, deletedCancelled.ledger.size)

        // Delete an active unworked job directly: removes it and releases its commitment.
        var fresh = base(approvedMonth = "2026-02", budget = 100_000)
        fresh = apply(fresh, ev("pub-del2", "job.publish", govId, jsonObj(
            "id" to "del-2", "title" to "Borrar", "description" to "", "baseCents" to 1500L,
            "open" to true, "assigneeId" to null, "plazas" to 1, "deadlineAt" to 0L,
            "payMode" to "PAYROLL", "payDay" to 5
        ), t0 + 4))
        val ledgerBeforeDelete = fresh.ledger.size
        val afterDelete = apply(fresh, ev("del-direct", "job.delete", govId, jsonObj("jobId" to "del-2"), t0 + 5))
        assertTrue(afterDelete.jobs.none { it.id == "del-2" })
        assertEquals(100_000L, afterDelete.budgetAvailableCents)
        assertEquals(0L, afterDelete.budgetCommittedCents)
        assertEquals(ledgerBeforeDelete, afterDelete.ledger.size)
    }

    @Test fun publishRecurringBlockedWhenTotalExceedsAvailableBudget() {
        val st = base(approvedMonth = "2026-02", caja = 1_000_000, budget = 5000)
        // Tue 2026-02-10 + Wed/Fri through end of February = 6 occurrences x 1000 = 6000 > 5000.
        fail(st, ev("pub-over", "job.publish", govId, jsonObj(
            "id" to "over", "title" to "Extra", "description" to "", "baseCents" to 1000L,
            "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L,
            "payMode" to "DIRECT", "payDay" to 0,
            "repeatDays" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(3)); add(kotlinx.serialization.json.JsonPrimitive(5))
            },
            "maxPerMinor" to 1
        ), t0), "insufficient_budget")
        assertTrue(st.jobs.isEmpty())
        assertEquals(5000L, st.budgetAvailableCents)
        assertEquals(0L, st.budgetCommittedCents)
    }

    @Test fun cancelAndDeleteNeverReturnMoreThanCommittedBudget() {
        var st = base(approvedMonth = "2026-02", caja = 1_000_000, budget = 100_000)
        st = apply(st, ev("pub-cap", "job.publish", govId, jsonObj(
            "id" to "cap-1", "title" to "Cap", "description" to "", "baseCents" to 10_000L,
            "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L,
            "payMode" to "DIRECT", "payDay" to 0
        ), t0))
        assertEquals(90_000L, st.budgetAvailableCents)
        assertEquals(10_000L, st.budgetCommittedCents)
        // Corrupted/legacy state where total committed (3000) is lower than the job commitment (10000):
        // cancelling may only release the 3000 that really existed, never create money.
        val broken = st.copy(budgetCommittedCents = 3000L)
        val obligationsBefore = Reducer.obligationsCents(broken)
        val cancelled = apply(broken, ev("cancel-cap", "job.cancel", govId, jsonObj("jobId" to "cap-1", "reason" to "x"), t0 + 1))
        assertEquals(93_000L, cancelled.budgetAvailableCents)
        assertEquals(0L, cancelled.budgetCommittedCents)
        assertEquals(obligationsBefore, Reducer.obligationsCents(cancelled))
        // Same cap for direct deletion of an active unused job.
        val broken2 = st.copy(budgetCommittedCents = 2500L)
        val obligationsBefore2 = Reducer.obligationsCents(broken2)
        val deleted = apply(broken2, ev("delete-cap", "job.delete", govId, jsonObj("jobId" to "cap-1"), t0 + 2))
        assertTrue(deleted.jobs.none { it.id == "cap-1" })
        assertEquals(92_500L, deleted.budgetAvailableCents)
        assertEquals(0L, deleted.budgetCommittedCents)
        assertEquals(obligationsBefore2, Reducer.obligationsCents(deleted))
    }

    @Test fun openJobMaxPerMinorAppliesPerDayOnSameOccurrence() {
        var st = base(approvedMonth = "2026-02", free1 = 0, caja = 1_000_000, budget = 100_000)
        st = apply(st, ev("pub-day", "job.publish", govId, jsonObj(
            "id" to "open-day", "title" to "Diario", "description" to "", "baseCents" to 1000L,
            "open" to true, "assigneeId" to null, "plazas" to 5, "deadlineAt" to 0L,
            "payMode" to "DIRECT", "payDay" to 0, "maxPerMinor" to 2
        ), t0))
        // First attempt accepted, still active -> cannot accept a second simultaneous one.
        st = apply(st, ev("d-acc1", "job.accept", m1, jsonObj("jobId" to "open-day"), t0 + 10))
        fail(st, ev("d-acc-while-active", "job.accept", m1, jsonObj("jobId" to "open-day"), t0 + 11), "already_active_instance")
        st = apply(st, ev("d-comp1", "job.complete", m1, jsonObj("jobId" to "open-day", "instanceId" to "d-acc1", "note" to "ok"), t0 + 20))
        st = apply(st, ev("d-conf1", "job.confirm", govId, jsonObj("jobId" to "open-day", "instanceId" to "d-acc1", "percent" to 100, "reason" to ""), t0 + 25))
        // After completing/approving the first, one more is allowed today (maxPerMinor=2).
        st = apply(st, ev("d-acc2", "job.accept", m1, jsonObj("jobId" to "open-day"), t0 + 30))
        st = apply(st, ev("d-comp2", "job.complete", m1, jsonObj("jobId" to "open-day", "instanceId" to "d-acc2", "note" to "ok"), t0 + 40))
        st = apply(st, ev("d-conf2", "job.confirm", govId, jsonObj("jobId" to "open-day", "instanceId" to "d-acc2", "percent" to 100, "reason" to ""), t0 + 45))
        fail(st, ev("d-acc3", "job.accept", m1, jsonObj("jobId" to "open-day"), t0 + 50), "max_instances_reached")
        // Another minor is unaffected by m1's daily limit.
        st = apply(st, ev("d-acc-m2", "job.accept", m2, jsonObj("jobId" to "open-day"), t0 + 60))
        assertEquals(3, st.jobs.first { it.id == "open-day" }.instances.size)
    }

    @Test fun jobDirectPaymentAndScheduledPayrollFlow() {
        var st = base(approvedMonth = "2026-02", free1 = 0, caja = 1_000_000, budget = 100_000)
        // Direct payment: Government confirms and the minor is paid in the same event.
        st = apply(st, ev("pub-direct", "job.publish", govId, jsonObj(
            "id" to "job-direct", "title" to "Directo", "description" to "", "baseCents" to 10_000L,
            "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L,
            "payMode" to "DIRECT", "payDay" to 0, "maxPerMinor" to 1
        ), t0 + 1))
        st = acceptedCompleted(st, jobId = "job-direct", acceptId = "acc-direct", at = t0 + 10)
        val cajaBefore = st.cajaCents
        st = apply(st, ev("conf-direct", "job.confirm", govId, jsonObj("jobId" to "job-direct", "instanceId" to "acc-direct", "percent" to 100, "reason" to ""), t0 + 20))
        val directInst = st.jobs.first { it.id == "job-direct" }.instances.first()
        assertEquals(InstanceStatus.PAID, directInst.status)
        assertEquals(9000L, st.accounts[m1]!!.freeCents)
        assertEquals(0L, st.budgetCommittedCents)
        assertEquals(cajaBefore - 10_000L, st.cajaCents)
        assertTrue(Reducer.pendingPayroll(st).isEmpty())
        assertTrue(st.ledger.any { it.description.startsWith("Pago directo:") })

        // Payroll: confirm schedules payAt for the next chosen weekday; not paid before that date.
        st = apply(st, ev("pub-pay", "job.publish", govId, jsonObj(
            "id" to "job-pay", "title" to "Nómina", "description" to "", "baseCents" to 10_000L,
            "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L,
            "payMode" to "PAYROLL", "payDay" to 5, "maxPerMinor" to 1
        ), t0 + 30))
        st = acceptedCompleted(st, jobId = "job-pay", acceptId = "acc-pay", at = t0 + 40)
        st = apply(st, ev("conf-pay", "job.confirm", govId, jsonObj("jobId" to "job-pay", "instanceId" to "acc-pay", "percent" to 100, "reason" to ""), t0 + 50))
        val payInst = st.jobs.first { it.id == "job-pay" }.instances.first()
        // t0 = Tuesday 2026-02-10 UTC; next Friday start of day = 2026-02-13T00:00:00Z.
        val friday = Instant.parse("2026-02-13T00:00:00Z").toEpochMilli()
        assertEquals(InstanceStatus.CONFIRMED, payInst.status)
        assertEquals(friday, payInst.payAt)
        assertTrue(Reducer.pendingPayroll(st, friday - 1).isEmpty())
        assertTrue(Reducer.pendingPayroll(st, friday).any { it.first == "job-pay" })
        fail(st, ev("pay-early", "payroll.issue", bankId, jsonObj("jobId" to "job-pay", "instanceId" to "acc-pay"), t0 + 60), "payroll_not_due")
        st = apply(st, ev("pay-due", "payroll.issue", bankId, jsonObj("jobId" to "job-pay", "instanceId" to "acc-pay"), friday + 1))
        assertEquals(InstanceStatus.PAID, st.jobs.first { it.id == "job-pay" }.instances.first().status)
        assertEquals(18_000L, st.accounts[m1]!!.freeCents)
    }

    @Test fun recurringJobCreatesAutomaticDatesAndRespectsMaxPerMinor() {
        var st = base(approvedMonth = "2026-02", caja = 1_000_000, budget = 100_000)
        // t0 is Tuesday 2026-02-10; repeat Wednesday (3) and Friday (5) -> Wed 11 and Fri 13.
        st = apply(st, ev("pub-rep", "job.publish", govId, jsonObj(
            "id" to "weekly", "title" to "Semanal", "description" to "", "baseCents" to 1000L,
            "open" to false, "assigneeId" to m1, "plazas" to 1, "deadlineAt" to 0L,
            "payMode" to "PAYROLL", "payDay" to 5,
            "repeatDays" to kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(3)); add(kotlinx.serialization.json.JsonPrimitive(5))
            },
            "maxPerMinor" to 1
        ), t0))
        val occurrences = st.jobs.filter { it.seriesId == "weekly" }
        // From Tuesday 2026-02-10 to the end of February: Wednesdays 11/18/25 and Fridays 13/20/27.
        assertEquals(
            listOf("weekly-2026-02-11", "weekly-2026-02-13", "weekly-2026-02-18", "weekly-2026-02-20", "weekly-2026-02-25", "weekly-2026-02-27"),
            occurrences.map { it.id }
        )
        assertEquals(6000L, st.budgetCommittedCents)
        assertEquals(94_000L, st.budgetAvailableCents)
        assertEquals(1, occurrences.first().maxPerMinor)
        assertEquals(listOf(3, 5), occurrences.first().repeatDays)
        // Minor sees this week's occurrences (11 and 13) but not next week's (18+); direct jobs always visible.
        val friThisWeek = occurrences.first { it.id == "weekly-2026-02-13" }
        val nextWeek = occurrences.first { it.id == "weekly-2026-02-18" }
        assertTrue(Reducer.minorCanSeeJob(friThisWeek, t0, "UTC"))
        assertFalse(Reducer.minorCanSeeJob(nextWeek, t0, "UTC"))
        assertTrue(Reducer.minorCanSeeJob(friThisWeek.copy(repeatDays = emptyList()), t0, "UTC"))
        val wed = occurrences.first { it.id == "weekly-2026-02-11" }
        st = apply(st, ev("acc-wed", "job.accept", m1, jsonObj("jobId" to wed.id), t0 + 100))
        assertEquals(1, st.jobs.first { it.id == wed.id }.instances.size)
        // maxPerMinor applies per day/occurrence: Friday (another day/job) is still allowed.
        st = apply(st, ev("acc-fri", "job.accept", m1, jsonObj("jobId" to friThisWeek.id), t0 + 200))
        assertEquals(1, st.jobs.first { it.id == friThisWeek.id }.instances.size)
    }

    // ---------- budget plan, cash tracker, month close order ----------

    @Test fun budgetPlanApprovalSnapshotAndNoMoneyMovement() {
        var st = base(approvedMonth = "", caja = 300_000, budget = 100_000)
        fail(st, ev("b-bank", "budget.approve", bankId, jsonObj("month" to "2026-02")), "forbidden")
        fail(st, ev("b-wrong", "budget.approve", govId, jsonObj("month" to "2026-01")), "month_mismatch")
        fail(st, ev("b-missing", "budget.approve", govId, jsonObj()), "missing_month")
        fail(st, ev("b-neg", "budget.approve", govId, jsonObj("month" to "2026-02", "projectedIncomeCents" to -1L)), "invalid_amount")
        fail(st, ev("b-note", "budget.approve", govId, jsonObj("month" to "2026-02", "note" to "x".repeat(281))), "note_too_long")

        val approved = apply(st, ev("b-ok", "budget.approve", govId, jsonObj("month" to "2026-02", "projectedIncomeCents" to 50_000L, "note" to "  Plan familiar  ")))
        assertEquals("2026-02", approved.approvedMonth)
        val plan = approved.budgetPlans["2026-02"]!!
        assertEquals(govId, plan.approvedBy)
        assertEquals(t0, plan.approvedAt)
        assertEquals(100_000L, plan.availableAtApprovalCents)
        assertEquals(0L, plan.committedAtApprovalCents)
        assertEquals(50_000L, plan.projectedIncomeCents)
        assertEquals("Plan familiar", plan.note)
        // Approving is an authorization gate only: no money moves.
        assertEquals(300_000L, approved.cajaCents)
        assertEquals(100_000L, approved.budgetAvailableCents)
        assertEquals(0L, approved.budgetCommittedCents)
        assertEquals(st.accounts, approved.accounts)
        assertEquals("budget.approve", approved.ledger.last().type)
        // The approved month enables publishing jobs.
        val withJob = publishJob(approved, id = "job-b", baseCents = 20_000)
        assertEquals(20_000L, withJob.budgetCommittedCents)
        // Cash income lands in available budget; re-approving refreshes the plan snapshot.
        val withCash = apply(withJob, ev("b-cash", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 10_000L, "reason" to "aporte"), t0 + 1))
        val re = apply(withCash, ev("b-re", "budget.approve", govId, jsonObj("month" to "2026-02", "projectedIncomeCents" to 60_000L), t0 + 2))
        val plan2 = re.budgetPlans["2026-02"]!!
        assertEquals(90_000L, plan2.availableAtApprovalCents)
        assertEquals(20_000L, plan2.committedAtApprovalCents)
        assertEquals(60_000L, plan2.projectedIncomeCents)
        assertEquals(govId, plan2.approvedBy)
        assertTrue(re.ledger.last().description.contains("actualizado"))
    }

    @Test fun budgetCannotBeApprovedWithoutCashOrAvailableBudget() {
        val noCash = base(approvedMonth = "", caja = 0, budget = 0)
        fail(noCash, ev("b-nocash", "budget.approve", govId, jsonObj("month" to "2026-02")), "no_cash_for_budget")
        val budgetNoCash = base(approvedMonth = "", caja = 0, budget = 100_000)
        fail(budgetNoCash, ev("b-nocaja", "budget.approve", govId, jsonObj("month" to "2026-02")), "no_cash_for_budget")
        val cashNoBudget = base(approvedMonth = "", caja = 300_000, budget = 0)
        fail(cashNoBudget, ev("b-nobudget", "budget.approve", govId, jsonObj("month" to "2026-02")), "budget_empty")
        // After Bank registers cash, Government can approve and the plan snapshot has funds.
        val funded = apply(cashNoBudget, ev("cash-b", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 10_000L, "reason" to "aporte")))
        val approved = apply(funded, ev("b-ok", "budget.approve", govId, jsonObj("month" to "2026-02")))
        assertEquals("2026-02", approved.approvedMonth)
        assertEquals(10_000L, approved.budgetPlans.getValue("2026-02").availableAtApprovalCents)
    }

    @Test fun cashMoveUpdatesTrackerAndRejectsBudgetOverdraw() {
        var st = base(caja = 300_000, budget = 100_000, ratePpm = 2_000_000)
        st = apply(st, ev("cin", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 5000L, "reason" to "x"), t0))
        assertEquals(305_000L, st.cajaCents)
        assertEquals(110_000L, st.budgetAvailableCents)
        assertEquals(5000L, st.monthTrackers["2026-02"]!!.cashInCents)
        assertEquals(0L, st.monthTrackers["2026-02"]!!.cashOutCents)
        assertEquals("REAL:BRL", st.ledger.last().currency)
        st = apply(st, ev("cout", "cash.move", bankId, jsonObj("direction" to "OUT", "amountCents" to 2000L, "reason" to "y"), t0 + 1))
        assertEquals(303_000L, st.cajaCents)
        assertEquals(106_000L, st.budgetAvailableCents)
        assertEquals(5000L, st.monthTrackers["2026-02"]!!.cashInCents)
        assertEquals(2000L, st.monthTrackers["2026-02"]!!.cashOutCents)
        // Tracker is per month in the country's timezone.
        val march = Instant.parse("2026-03-02T12:00:00Z").toEpochMilli()
        val m = apply(st, ev("cin-mar", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 1000L, "reason" to "x"), march))
        assertEquals(1000L, m.monthTrackers["2026-03"]!!.cashInCents)
        assertEquals(5000L, m.monthTrackers["2026-02"]!!.cashInCents)
        // OUT cannot overdraw available budget even when real cash exists.
        val low = base(caja = 300_000, budget = 10_000, ratePpm = 1_000_000)
        fail(low, ev("cout-bad", "cash.move", bankId, jsonObj("direction" to "OUT", "amountCents" to 15_000L, "reason" to "x")), "insufficient_budget")
        fail(low, ev("cin-missing", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 100L)), "missing_reason")
        fail(low, ev("cin-dir", "cash.move", bankId, jsonObj("amountCents" to 100L, "reason" to "x")), "missing_direction")
        fail(low, ev("cin-zero", "cash.move", bankId, jsonObj("direction" to "IN", "amountCents" to 0L, "reason" to "x")), "invalid_amount")
    }

    @Test fun monthCloseOrderSnapshotsAndPendingList() {
        val nov = Instant.parse("2025-11-15T12:00:00Z").toEpochMilli()
        val baseNov = base(caja = 300_000, budget = 100_000, approvedMonth = "2026-02").copy(createdAt = nov)
        assertEquals(listOf("2025-11", "2025-12", "2026-01"), Reducer.pendingCloseMonths(baseNov, t0))
        assertEquals(listOf("2025-11", "2025-12", "2026-01"), Reducer.pendingCloseMonths(baseNov.copy(lastClosedMonth = "2025-10"), t0))
        assertEquals(listOf("2025-12", "2026-01"), Reducer.pendingCloseMonths(baseNov.copy(lastClosedMonth = "2025-11"), t0))
        assertEquals(emptyList<String>(), Reducer.pendingCloseMonths(baseNov.copy(lastClosedMonth = "2026-01"), t0))
        val feb = Instant.parse("2026-02-05T12:00:00Z").toEpochMilli()
        assertEquals(emptyList<String>(), Reducer.pendingCloseMonths(baseNov.copy(createdAt = feb), t0))

        fail(baseNov, ev("c-current", "month.close", bankId, jsonObj("month" to "2026-02")), "month_not_past")
        fail(baseNov, ev("c-future", "month.close", bankId, jsonObj("month" to "2026-03")), "month_not_past")
        fail(baseNov, ev("c-before", "month.close", bankId, jsonObj("month" to "2025-10")), "month_before_country")
        fail(baseNov, ev("c-format", "month.close", bankId, jsonObj("month" to "2026-1")), "invalid_month")
        fail(baseNov, ev("c-ym", "month.close", bankId, jsonObj("month" to "2026-13")), "invalid_month")
        fail(baseNov, ev("c-missing", "month.close", bankId, jsonObj()), "missing_month")
        fail(baseNov, ev("c-order", "month.close", bankId, jsonObj("month" to "2026-01")), "month_out_of_order")
        fail(baseNov, ev("c-gov", "month.close", govId, jsonObj("month" to "2025-11")), "forbidden")

        var st = withTracker(baseNov, "2025-11", m1tax = 5000, m1fines = 0, m2tax = 0, m2fines = 0)
        st = apply(st, ev("r-on", "retribution.set", govId, jsonObj("enabled" to true), t0 + 1))
        st = publishJob(st, id = "job-c", baseCents = 10_000, at = t0 + 2)
        val beforeCloseBudget = st.budgetAvailableCents
        assertEquals(90_000L, beforeCloseBudget)
        st = apply(st, ev("c-nov", "month.close", bankId, jsonObj("month" to "2025-11"), t0 + 10))
        assertEquals("2025-11", st.lastClosedMonth)
        val sNov = st.monthlySummaries.first { it.month == "2025-11" }
        assertEquals(500L, sNov.retributionPaidCents)
        assertEquals(500L, sNov.perMinor.first { it.deviceId == m1 }.retributionCents)
        assertEquals("2026-02", sNov.approvedMonth)
        assertEquals(bankId, sNov.closedBy)
        assertEquals(10_000L, sNov.budgetCommittedCents)
        assertEquals(300_000L, sNov.cajaCents)
        assertEquals(89_500L, sNov.budgetAvailableCents)
        // Snapshot is the post-close state: carryover stays available, nothing is reset.
        assertEquals(89_500L, st.budgetAvailableCents)
        assertEquals(10_000L, st.budgetCommittedCents)
        assertEquals(500L, st.accounts[m1]!!.freeCents)
        assertTrue(st.ledger.last().description.contains("Cierre mensual 2025-11"))
        fail(st, ev("c-nov-again", "month.close", bankId, jsonObj("month" to "2025-11"), t0 + 11), "month_already_closed")
        fail(st, ev("c-jan-early", "month.close", bankId, jsonObj("month" to "2026-01"), t0 + 12), "month_out_of_order")
        st = apply(st, ev("c-dec", "month.close", bankId, jsonObj("month" to "2025-12"), t0 + 13))
        st = apply(st, ev("c-jan", "month.close", bankId, jsonObj("month" to "2026-01"), t0 + 14))
        assertEquals("2026-01", st.lastClosedMonth)
        assertEquals(3, st.monthlySummaries.size)
        assertTrue(Reducer.pendingCloseMonths(st, t0 + 20).isEmpty())
        assertEquals(listOf("2025-11", "2025-12", "2026-01"), st.monthlySummaries.map { it.month })
    }

}
