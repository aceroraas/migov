package dev.raas.migov

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLogicTest {
    @Test fun offlineBannerAlwaysShowsPendingCount() {
        assertTrue(offlineBannerText("es", 0).contains("0 cambios pendientes"))
        assertTrue(offlineBannerText("es", 1).contains("1 cambio pendiente de enviar"))
        assertTrue(offlineBannerText("es", 7).contains("7 cambios pendientes de enviar"))
        assertTrue(offlineBannerText("pt", 1).contains("1 mudança pendente de envio"))
        assertTrue(offlineBannerText("pt", 3).contains("3 mudanças pendentes de envio"))
        assertTrue(offlineBannerText("es", 2).startsWith("Servidor caído: trabajando sin conexión. 2 cambios"))
    }

    @Test fun pinLocksAfterFiveFailedAttempts() {
        var attempts = 0
        var lockedUntil = 0L
        val now = 1_000_000L
        repeat(4) {
            val (a, until) = Repository.nextPinFailure(attempts, now + it)
            attempts = a
            lockedUntil = until
            assertTrue(lockedUntil == 0L)
        }
        assertEquals(4, attempts)
        val (a5, until5) = Repository.nextPinFailure(attempts, now + 10)
        assertEquals(0, a5)
        assertEquals(now + 10 + Repository.PIN_LOCK_MS, until5)
        assertTrue(until5 > now + 10)
    }

    @Test fun importantActionsAlwaysRequirePinEvenInAutoMode() {
        listOf(
            "job.publish", "payment.gov", "payment.bank", "payment.settle",
            "budget.approve", "cash.move", "minor.settle", "rate.set", "member.role.set", "member.recover",
            "job.cancel", "job.delete", "country.delete"
        ).forEach { type ->
            assertTrue("$type must require PIN in AUTO", Repository.requiresPinFor(type, "AUTO"))
            assertTrue("$type must require PIN in CONFIRM", Repository.requiresPinFor(type, "CONFIRM"))
        }
        // Normal low-impact actions follow the local policy.
        assertTrue(!Repository.requiresPinFor("job.accept", "AUTO"))
        assertTrue(!Repository.requiresPinFor("job.complete", "CONFIRM"))
        assertTrue(Repository.requiresPinFor("job.accept", "PIN"))
    }

    @Test fun roleBasedRelayPollingPolicy() {
        // Adults: one mailbox poll every 30 s online, 60 s offline.
        assertEquals(30_000L, Repository.pollDelayMs(Roles.GOVERNMENT, waitingForState = false, minorPending = false, online = true))
        assertEquals(30_000L, Repository.pollDelayMs(Roles.BANK, waitingForState = false, minorPending = false, online = true))
        assertEquals(60_000L, Repository.pollDelayMs(Roles.GOVERNMENT, waitingForState = false, minorPending = false, online = false))
        // Minor: one simple pull per minute, no aggressive bursts.
        assertEquals(60_000L, Repository.pollDelayMs(Roles.MINOR, waitingForState = false, minorPending = false, online = true))
        assertEquals(60_000L, Repository.pollDelayMs(Roles.MINOR, waitingForState = false, minorPending = true, online = true))
        assertEquals(60_000L, Repository.pollDelayMs(Roles.MINOR, waitingForState = false, minorPending = true, online = false))
        // Joining/recovering still waits quickly for the initial snapshot.
        assertEquals(2_500L, Repository.pollDelayMs(Roles.MINOR, waitingForState = true, minorPending = false, online = true))
        assertEquals(5_000L, Repository.pollDelayMs(Roles.BANK, waitingForState = true, minorPending = false, online = false))
    }

    @Test fun elapsedDurationIsReadableWithoutDates() {
        assertEquals("1 día, 2 horas", formatDuration("es", (26L * 3600L + 5L * 60L) * 1000L))
        assertEquals("3 horas, 15 min", formatDuration("es", (3L * 3600L + 15L * 60L) * 1000L))
        assertEquals("45 min", formatDuration("es", 45L * 60L * 1000L))
        assertEquals("menos de 1 min", formatDuration("es", 10_000L))
        assertEquals("1 dia, 2 horas", formatDuration("pt", (26L * 3600L) * 1000L))
    }

    @Test fun pendingOrDeletedMinorCanResetButActiveMinorCannot() {
        // Pending join has no local member yet, and a deleted/recovered account has localMemberRole null.
        assertTrue(Repository.canResetLocalAccount(null))
        assertTrue(Repository.canResetLocalAccount(Roles.OBSERVER))
        assertTrue(!Repository.canResetLocalAccount(Roles.MINOR))
    }

    @Test fun outOfOrderFundingErrorsAreRetriedNotDropped() {
        listOf("insufficient_cash", "insufficient_budget", "coverage_below_100", "insufficient_free", "budget_not_approved").forEach {
            assertTrue("$it must be retried", Repository.isTransientError(it))
        }
        // Permanent validation errors are still consumed/dropped immediately.
        assertTrue(!Repository.isTransientError("forbidden"))
        assertTrue(!Repository.isTransientError("month_already_closed"))
        assertTrue(!Repository.isTransientError("month_out_of_order"))
    }
}
