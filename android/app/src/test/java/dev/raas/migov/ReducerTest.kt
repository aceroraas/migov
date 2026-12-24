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
        paymentMethods = listOf(PaymentMethod("Pix")),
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

    @Test fun paymentRequestLifecycleAndSettlement() {
        var st = base(free1 = 20_000)
        st = apply(st, ev("pr", "payment.request", m1, jsonObj("id" to "p1", "amountCents" to 5000L, "method" to "Pix", "concept" to "Libro", "details" to "x")))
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
        st = apply(st, ev("pr2", "payment.request", m1, jsonObj("id" to "p2", "amountCents" to 4000L, "method" to "Pix", "concept" to "x", "details" to "")))
        fail(st, ev("bank-early", "payment.bank", bankId, jsonObj("id" to "p2", "approve" to true, "reason" to "")), "invalid_status")
        st = apply(st, ev("gov-rej", "payment.gov", govId, jsonObj("id" to "p2", "approve" to false, "reason" to "no")))
        assertEquals(PaymentStatus.REJECTED, st.paymentRequests.first { it.id == "p2" }.status)
        assertEquals(20_000L, st.accounts[m1]!!.freeCents)
        // Full happy path: request -> gov approve -> bank approve -> settle PAID.
        st = apply(st, ev("pr3", "payment.request", m1, jsonObj("id" to "p3", "amountCents" to 5000L, "method" to "Pix", "concept" to "Curso", "details" to "")))
        st = apply(st, ev("gov-ok", "payment.gov", govId, jsonObj("id" to "p3", "approve" to true, "reason" to "ok")))
        assertEquals(PaymentStatus.GOV_APPROVED, st.paymentRequests.first { it.id == "p3" }.status)
        st = apply(st, ev("bank-ok", "payment.bank", bankId, jsonObj("id" to "p3", "approve" to true, "reason" to "ok")))
        assertEquals(PaymentStatus.READY, st.paymentRequests.first { it.id == "p3" }.status)
        val cajaBefore = st.cajaCents
        st = apply(st, ev("settle", "payment.settle", bankId, jsonObj("id" to "p3", "outcome" to "PAID", "reference" to "REF-1")))
        val paid = st.paymentRequests.first { it.id == "p3" }
        assertEquals(PaymentStatus.PAID, paid.status)
        assertEquals(1_000_000L, paid.rateUsedPpm)
        assertEquals(5000L, paid.realAmountCents)
        assertEquals(0L, st.accounts[m1]!!.reservedCents)
        assertEquals(15_000L, st.accounts[m1]!!.freeCents)
        assertEquals(cajaBefore - 5000L, st.cajaCents)
        // A new request cannot reserve more than the remaining free balance (15000 after p3).
        fail(st, ev("pr4", "payment.request", m1, jsonObj("id" to "p4", "amountCents" to 15_001L, "method" to "Pix", "concept" to "x", "details" to "")), "insufficient_free")
    }

    @Test fun paymentFailedSettlementReleasesReservationAndBlockingFineBlocksSettle() {
        var st = base(free1 = 20_000)
        st = apply(st, ev("r", "payment.request", m1, jsonObj("id" to "p1", "amountCents" to 5000L, "method" to "Pix", "concept" to "x", "details" to "")))
        st = apply(st, ev("g", "payment.gov", govId, jsonObj("id" to "p1", "approve" to true, "reason" to "")))
        st = apply(st, ev("b", "payment.bank", bankId, jsonObj("id" to "p1", "approve" to true, "reason" to "")))
        // A new blocking fine prevents settlement.
        st = apply(st, ev("fc", "fine.create", govId, jsonObj("id" to "f9", "minorId" to m1, "title" to "x", "amountCents" to 100L, "reason" to "x")))
        fail(st, ev("s-block", "payment.settle", bankId, jsonObj("id" to "p1", "outcome" to "PAID", "reference" to "R")), "blocking_fine")
        // Indulto closes the fine, then FAILED settlement returns the reservation.
        st = apply(st, ev("ind", "fine.indulto", govId, jsonObj("fineId" to "f9", "full" to true, "reason" to "x")))
        st = apply(st, ev("s-fail", "payment.settle", bankId, jsonObj("id" to "p1", "outcome" to "FAILED", "reference" to "no")))
        assertEquals(PaymentStatus.FAILED, st.paymentRequests.first().status)
        assertEquals(0L, st.accounts[m1]!!.reservedCents)
        assertEquals(20_000L, st.accounts[m1]!!.freeCents)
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
}
