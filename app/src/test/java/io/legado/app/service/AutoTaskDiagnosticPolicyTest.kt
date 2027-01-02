package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AutoTaskDiagnosticPolicyTest {
    @Test
    fun onlyNoOpProbeEventsAreHiddenFromAppLog() {
        listOf(
            "alarm.repair_skipped", "alarm.continuation_skipped",
            "recovery.execution_resumed", "recovery.worker_enter",
        ).forEach { assertFalse(AutoTaskDiagnosticPolicy.publishToAppLog(it)) }
        listOf(
            "alarm.plan", "alarm.scheduled", "alarm.received", "alarm.delivery", "alarm.stale", "alarm.early",
            "alarm.cancelled", "alarm.schedule_failed", "alarm.repair_failed", "alarm.continuation_failed",
            "wake.dispatched", "recovery.foreground", "recovery.system_event", "recovery.worker_failed",
            "batch.started", "task.failed", "service.started", "process.exit", "execution.failed",
            "dispatch.failed", "checkpoint.invalid", "new.future_event",
        ).forEach { assertTrue("$it must remain visible", AutoTaskDiagnosticPolicy.publishToAppLog(it)) }
    }

    @Test
    fun foldsRepeatedRepairProbeAndReportsSuppressedCountBeforeImportantEvent() {
        val folder = AutoTaskDiagnosticPolicy.Folder()
        assertEquals(1, folder.accept(repair(at = 10_000)).size)
        repeat(3) { assertTrue(folder.accept(repair(at = 11_000L + it)).isEmpty()) }
        val flushed = folder.accept(entry("alarm.scheduled", at = 12_000))
        assertEquals(
            listOf("alarm.repair_skipped:reason=workmanager why=plan_pending suppressed=3", "alarm.scheduled:ok"),
            flushed.map { "${it.event}:${it.details}" },
        )
    }

    @Test
    fun changedPlanIsImmediatelyReleasedAndOldCountIsSummarized() {
        val folder = AutoTaskDiagnosticPolicy.Folder()
        folder.accept(repair(at = 100))
        assertTrue(folder.accept(repair(at = 101)).isEmpty())
        folder.accept(repair(primary = 201, recovery = 300, at = 101)).also { released ->
            assertEquals("reason=workmanager why=plan_pending suppressed=1", released.first().details)
            assertEquals(1, released.count { it.event == "alarm.repair_skipped" && it.details.contains("primaryAt=201") })
        }
        assertTrue(folder.accept(repair(primary = 201, recovery = 300, at = 102)).isEmpty())
    }

    @Test
    fun interleavedRepairReasonsFoldIndependentlyAndKeepSummaryContext() {
        val folder = AutoTaskDiagnosticPolicy.Folder()
        assertEquals(1, folder.accept(repair(reason = "execution_resumed", at = 100)).size)
        assertEquals(1, folder.accept(repair(reason = "workmanager", at = 101)).size)
        repeat(2) { offset ->
            assertTrue(folder.accept(repair(reason = "execution_resumed", at = 102L + offset * 2)).isEmpty())
            assertTrue(folder.accept(repair(reason = "workmanager", at = 103L + offset * 2)).isEmpty())
        }

        val flushed = folder.accept(entry("alarm.scheduled", at = 110))
        assertEquals(
            setOf(
                "reason=execution_resumed why=plan_pending suppressed=2",
                "reason=workmanager why=plan_pending suppressed=2",
            ),
            flushed.filter { it.event == "alarm.repair_skipped" }.map { it.details }.toSet(),
        )
    }

    @Test
    fun windowExpiryAndClockRollbackReleaseNewProbe() {
        val folder = AutoTaskDiagnosticPolicy.Folder(quietWindowMs = 100)
        assertEquals(1, folder.accept(worker(at = 1_000)).size)
        assertTrue(folder.accept(worker(at = 1_050)).isEmpty())
        val expired = folder.accept(worker(at = 1_200))
        assertEquals(listOf("suppressed=1", "attempt=0"), expired.map { it.details })
        assertTrue(folder.accept(worker(at = 1_210)).isEmpty())
        assertEquals(listOf("suppressed=1", "attempt=0"), folder.accept(worker(at = 900)).map { it.details })
        assertTrue(folder.accept(worker(at = 910)).isEmpty())
        assertEquals("suppressed=1", folder.flush().single().details)
    }

    @Test
    fun concurrentDuplicateProbesAreSerializedAndCounted() {
        val folder = AutoTaskDiagnosticPolicy.Folder()
        folder.accept(worker(at = 50_000))
        val executor = Executors.newFixedThreadPool(8)
        try {
            val futures = (1..100).map { executor.submit { folder.accept(worker(at = 50_001)) } }
            futures.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals("suppressed=100", folder.flush().single().details)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun repair(primary: Long = 200, recovery: Long = 300, at: Long, reason: String = "workmanager") = entry(
        "alarm.repair_skipped", "reason=$reason why=plan_pending primaryAt=$primary recoveryAt=$recovery needsRecovery=false", at,
    )

    private fun worker(at: Long) = entry("recovery.worker_enter", "attempt=0", at)

    private fun entry(event: String, details: String = "ok", at: Long) =
        AutoTaskDiagnosticPolicy.Entry("scheduler-1", event, details, at)
}
