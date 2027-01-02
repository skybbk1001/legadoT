package io.legado.app.service

import io.legado.app.model.AutoTaskRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTaskAlarmClockPolicyTest {
    @Test
    fun updateAndPruneKeepOnlyExplicitlyEnabledExistingIds() {
        val enabled = AutoTaskAlarmClockPolicy.update(setOf("a"), "b", true)
        assertEquals(setOf("a", "b"), enabled)
        assertEquals(setOf("b"), AutoTaskAlarmClockPolicy.update(enabled, "a", false))
        assertEquals(setOf("b"), AutoTaskAlarmClockPolicy.prune(setOf("b", "stale"), setOf("b", "c")))
    }

    @Test
    fun tiedEarliestRuleEnablesAlarmClockForSharedBatch() {
        val rules = listOf(
            AutoTaskRule(id = "normal", cron = "0 9 * * *"),
            AutoTaskRule(id = "strong", cron = "0 9 * * *"),
            AutoTaskRule(id = "later", cron = "0 10 * * *"),
        )
        val next = AutoTaskAlarmClockPolicy.selectNextWake(rules, setOf("strong"), 1_700_000_000_000L)!!
        assertTrue(next.useAlarmClock)
    }

    @Test
    fun ordinaryRuleOnlyDoesNotUseAlarmClock() {
        val rules = listOf(AutoTaskRule(id = "normal", cron = "0 9 * * *"))
        val next = AutoTaskAlarmClockPolicy.selectNextWake(rules, emptySet(), 1_700_000_000_000L)!!
        assertFalse(next.useAlarmClock)
    }

    @Test
    fun optedInRuleOnlyUsesAlarmClock() {
        val rules = listOf(AutoTaskRule(id = "strong", cron = "0 9 * * *"))
        val next = AutoTaskAlarmClockPolicy.selectNextWake(rules, setOf("strong"), 1_700_000_000_000L)!!
        assertTrue(next.useAlarmClock)
    }

    @Test
    fun laterOptedInRuleDoesNotUpgradeEarlierBatch() {
        val rules = listOf(
            AutoTaskRule(id = "normal", cron = "0 9 * * *"),
            AutoTaskRule(id = "strong", cron = "0 10 * * *"),
        )
        val next = AutoTaskAlarmClockPolicy.selectNextWake(rules, setOf("strong"), 1_700_000_000_000L)!!
        assertFalse(next.useAlarmClock)
    }

    @Test
    fun disabledOptedInRuleDoesNotEnableAlarmClock() {
        val rules = listOf(
            AutoTaskRule(id = "normal", cron = "0 9 * * *"),
            AutoTaskRule(id = "strong", cron = "0 9 * * *", enable = false),
        )
        val next = AutoTaskAlarmClockPolicy.selectNextWake(rules, setOf("strong"), 1_700_000_000_000L)!!
        assertFalse(next.useAlarmClock)
    }

    @Test
    fun invalidCronRuleIsIgnored() {
        val rules = listOf(
            AutoTaskRule(id = "invalid", cron = "not a cron"),
            AutoTaskRule(id = "normal", cron = "0 9 * * *"),
        )
        val next = AutoTaskAlarmClockPolicy.selectNextWake(rules, setOf("invalid"), 1_700_000_000_000L)!!
        assertFalse(next.useAlarmClock)
    }

    @Test
    fun updateRemovalIsIdempotent() {
        val enabled = AutoTaskAlarmClockPolicy.update(emptySet(), "a", true)
        assertEquals(setOf("a"), AutoTaskAlarmClockPolicy.update(enabled, "a", true))
        val removed = AutoTaskAlarmClockPolicy.update(enabled, "a", false)
        assertTrue(removed.isEmpty())
        assertTrue(AutoTaskAlarmClockPolicy.update(removed, "a", false).isEmpty())
    }
}
