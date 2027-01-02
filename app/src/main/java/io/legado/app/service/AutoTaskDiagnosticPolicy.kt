package io.legado.app.service

/** Pure JVM policy for routing and conservatively folding repetitive diagnostic probes. */
internal object AutoTaskDiagnosticPolicy {
    private val silentEvents = setOf(
        "alarm.repair_skipped",
        "alarm.continuation_skipped",
        "recovery.execution_resumed",
        "recovery.worker_enter",
    )

    fun publishToAppLog(event: String): Boolean = event !in silentEvents

    internal data class Entry(val serviceId: String, val event: String, val details: String, val at: Long)

    /** One first line per key/window; summaries are emitted before unrelated events or a new key. */
    internal class Folder(
        private val quietWindowMs: Long = 60 * 60 * 1_000L,
        private val maxKeys: Int = 128,
    ) {
        private data class Key(val serviceId: String, val event: String, val scope: String, val normalized: String)
        private data class Pending(val firstAt: Long, var lastAt: Long, var suppressed: Long, val context: String)

        private val pending = LinkedHashMap<Key, Pending>(16, 0.75f, true)

        init {
            require(quietWindowMs > 0)
            require(maxKeys > 0)
        }

        @Synchronized
        fun accept(entry: Entry): List<Entry> {
            val key = keyOf(entry)
            if (key == null) return flushAll() + entry

            val result = ArrayList<Entry>(2)
            val previous = pending[key]
            if (previous != null) {
                val elapsed = entry.at - previous.firstAt
                if (elapsed >= 0 && elapsed < quietWindowMs) {
                    previous.lastAt = entry.at
                    previous.suppressed++
                    return emptyList()
                }
                pending.remove(key)
                summary(key, previous)?.let(result::add)
            }

            // A changed normalized plan is immediately observable and closes the old count.
            val sameServiceEvent = pending.keys.filter {
                it.serviceId == entry.serviceId && it.event == entry.event && it.scope == key.scope
            }
            sameServiceEvent.forEach { old -> pending.remove(old)?.let { summary(old, it)?.let(result::add) } }
            result += entry
            pending[key] = Pending(entry.at, entry.at, 0, summaryContext(entry.details))
            while (pending.size > maxKeys) {
                val eldest = pending.entries.iterator().next()
                pending.remove(eldest.key)
                summary(eldest.key, eldest.value)?.let(result::add)
            }
            return result
        }

        @Synchronized
        fun flush(): List<Entry> = flushAll()

        private fun flushAll(): List<Entry> = pending.entries.mapNotNull { (key, value) -> summary(key, value) }
            .also { pending.clear() }

        private fun summary(key: Key, value: Pending): Entry? =
            if (value.suppressed == 0L) null else Entry(
                key.serviceId,
                key.event,
                listOf(value.context, "suppressed=${value.suppressed}").filter { it.isNotEmpty() }.joinToString(" "),
                value.lastAt,
            )

        private fun keyOf(entry: Entry): Key? {
            if (!publishableProbe(entry.event)) return null
            val scope: String
            val normalized = when (entry.event) {
                "alarm.repair_skipped" -> {
                    scope = field(entry.details, "reason")
                    fields(entry.details, "reason", "why", "primaryAt", "recoveryAt", "needsRecovery")
                }
                "alarm.continuation_skipped" -> {
                    scope = field(entry.details, "reason")
                    fields(entry.details, "reason", "why", "plannedNext")
                }
                "recovery.execution_resumed", "recovery.worker_enter" -> {
                    scope = "event"
                    "event"
                }
                else -> return null
            }
            return Key(entry.serviceId, entry.event, scope, normalized)
        }

        private fun publishableProbe(event: String): Boolean = event in silentEvents

        private fun fields(details: String, vararg names: String): String = names.joinToString("|") { name ->
            "$name=${field(details, name)}"
        }

        private fun summaryContext(details: String): String = listOf("reason", "why")
            .mapNotNull { name -> field(details, name).takeIf { it.isNotEmpty() }?.let { "$name=$it" } }
            .joinToString(" ")

        private fun field(details: String, name: String): String =
            Regex("(?:^|\\s)$name=([^\\s]+)").find(details)?.groupValues?.get(1).orEmpty()
    }
}
