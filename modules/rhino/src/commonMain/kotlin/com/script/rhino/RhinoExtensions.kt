package com.script.rhino

import java.io.Closeable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.htmlunit.corejs.javascript.Context
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

val rhinoContext: RhinoContext
    get() = Context.getCurrentContext() as RhinoContext

val rhinoContextOrNull: RhinoContext?
    get() = Context.getCurrentContext() as? RhinoContext

/** Request-owned native resources are closed when the outermost script evaluation exits. */
interface RhinoRequestResourceOwner {
    fun closeRhinoRequestResources()
}

/** Close request-owned resources attached to this script context, if any. */
internal fun closeRhinoRequestResources(context: CoroutineContext?) {
    context?.fold(Unit) { _, element ->
        (element as? RhinoRequestResourceOwner)?.let { owner ->
            runCatching { owner.closeRhinoRequestResources() }
        }
        Unit
    }
}

@Suppress("LEAKED_IN_PLACE_LAMBDA", "WRONG_INVOCATION_KIND")
@OptIn(ExperimentalContracts::class)
inline fun <T> suspendContinuation(crossinline block: suspend CoroutineScope.() -> T): T {
    contract {
        callsInPlace(block, InvocationKind.EXACTLY_ONCE)
    }
    val cx = Context.enter()
    try {
        val pending = cx.captureContinuation()
        pending.applicationState = suspend {
            supervisorScope {
                block()
            }
        }
        throw pending
    } catch (e: IllegalStateException) {
        return runBlocking { block() }
    } finally {
        Context.exit()
    }
}

inline fun <T> runScriptWithContext(context: CoroutineContext, block: () -> T): T {
    val rhinoContext = enterRhinoContext()
    val previousCoroutineContext = rhinoContext.coroutineContext
    rhinoContext.coroutineContext = context.minusKey(ContinuationInterceptor)
    try {
        return block()
    } finally {
        rhinoContext.coroutineContext = previousCoroutineContext
        Context.exit()
    }
}

suspend inline fun <T> runScriptWithContext(block: () -> T): T {
    return runScriptWithContext(coroutineContext, block)
}

@PublishedApi
internal fun enterRhinoContext(): RhinoContext {
    RhinoScriptEngine
    val context = Context.enter()
    if (context is RhinoContext) {
        return context
    }
    Context.exit()
    throw IllegalStateException(
        "线程已绑定非 RhinoContext: ${context.javaClass.name}"
    )
}
