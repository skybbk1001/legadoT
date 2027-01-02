package io.legado.app.service

import io.legado.app.constant.AppLog
import io.legado.app.utils.externalCache
import splitties.init.appCtx
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Always-on, local-only lifecycle metadata, separate from optional full debug/HTTP logs.
 * Never pass scripts, cookies, headers, responses or exception messages to this API.
 * File IO and AppLog publication run on one daemon writer, not the service main thread.
 */
internal object AutoTaskDiagnostics {
    private val queue = AutoTaskDiagnosticQueue()
    private val folder = AutoTaskDiagnosticPolicy.Folder()
    private val started = AtomicBoolean()
    private val journal by lazy {
        // Exactly the directory already included by both About -> Save logs entry points.
        AutoTaskDiagnosticJournal(File(appCtx.externalCache, "logs"))
    }

    @Synchronized
    fun record(serviceId: String, event: String, details: String) {
        runCatching {
            val now = System.currentTimeMillis()
            folder.accept(AutoTaskDiagnosticPolicy.Entry(serviceId, event, details, now)).forEach { item ->
                queue.offer(AutoTaskDiagnosticJournal.format(item.serviceId, item.event, item.details, item.at))
            }
            if (started.compareAndSet(false, true)) {
                try {
                    Thread(::writeLoop, "AutoTaskDiagnostics").apply { isDaemon = true }.start()
                } catch (error: Throwable) {
                    started.set(false)
                    throw error
                }
            }
        }
        // Diagnostics must not stop or fail a scheduled task, including when storage is full.
    }

    private fun writeLoop() {
        while (true) {
            val line = try {
                queue.take()
            } catch (_: InterruptedException) {
                continue
            }
            val saved = runCatching { journal.append(line) }.getOrDefault(false)
            runCatching {
                val event = EVENT_PATTERN.find(line)?.groupValues?.get(1).orEmpty()
                if (AutoTaskDiagnosticPolicy.publishToAppLog(event)) {
                    AppLog.put(if (saved) line else "$line journalWriteFailed=true")
                }
            }
        }
    }

    private val EVENT_PATTERN = Regex("(?:^|\\s)event=([^\\s]+)")
}
