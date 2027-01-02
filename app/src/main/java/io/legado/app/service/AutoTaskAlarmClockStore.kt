package io.legado.app.service

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.model.AutoTaskRule
import io.legado.app.utils.CronSchedule
import io.legado.app.utils.getPrefStringSet
import io.legado.app.utils.putPrefStringSet
import splitties.init.appCtx

object AutoTaskAlarmClockStore {
    fun isEnabled(context: Context = appCtx, ruleId: String): Boolean = ruleId in getEnabledIds(context)

    fun setEnabled(context: Context = appCtx, ruleId: String, enabled: Boolean) {
        val ids = AutoTaskAlarmClockPolicy.update(getEnabledIds(context), ruleId, enabled)
        context.putPrefStringSet(PreferKey.autoTaskAlarmClockIds, ids.toMutableSet())
    }

    fun remove(context: Context = appCtx, ruleIds: Collection<String>) {
        if (ruleIds.isEmpty()) return
        val remaining = getEnabledIds(context) - ruleIds.toSet()
        context.putPrefStringSet(PreferKey.autoTaskAlarmClockIds, remaining.toMutableSet())
    }

    fun getEnabledIds(context: Context = appCtx): Set<String> {
        val stored = context.getPrefStringSet(PreferKey.autoTaskAlarmClockIds)?.toSet().orEmpty()
        return stored
    }

    fun prune(context: Context = appCtx, validRuleIds: Set<String>): Set<String> {
        val stored = getEnabledIds(context)
        val pruned = AutoTaskAlarmClockPolicy.prune(stored, validRuleIds)
        if (pruned != stored) {
            context.putPrefStringSet(PreferKey.autoTaskAlarmClockIds, pruned.toMutableSet())
        }
        return pruned
    }
}

internal object AutoTaskAlarmClockPolicy {
    data class NextWakePlan(val triggerAt: Long, val useAlarmClock: Boolean)

    fun update(ids: Set<String>, id: String, enabled: Boolean): Set<String> = when {
        id.isBlank() -> ids
        enabled -> ids + id
        else -> ids - id
    }

    fun prune(ids: Set<String>, existingIds: Set<String>): Set<String> = ids intersect existingIds

    fun selectNextWake(
        rules: List<AutoTaskRule>,
        alarmClockIds: Set<String>,
        now: Long,
    ): NextWakePlan? {
        val candidates = rules.asSequence()
            .filter { it.enable }
            .mapNotNull { rule ->
                CronSchedule.parse(rule.cron?.trim().orEmpty())?.nextTimeAfter(now)?.let { rule.id to it }
            }
            .toList()
        val earliest = candidates.minOfOrNull { it.second } ?: return null
        return NextWakePlan(earliest, candidates.any { (id, at) -> at == earliest && id in alarmClockIds })
    }
}
