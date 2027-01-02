package com.script.rhino

import com.script.CompiledScript
import com.script.ScriptException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.htmlunit.corejs.javascript.Context
import org.htmlunit.corejs.javascript.ContinuationPending
import org.htmlunit.corejs.javascript.RhinoException
import org.htmlunit.corejs.javascript.Script
import org.htmlunit.corejs.javascript.Scriptable
import org.htmlunit.corejs.javascript.Undefined
import org.htmlunit.corejs.javascript.VarScope
import java.io.IOException
import kotlin.coroutines.CoroutineContext

internal class RhinoCompiledScript(
    private val script: Script,
    private val source: String,
    private val sourceName: String,
) : CompiledScript() {

    override fun eval(scope: VarScope, coroutineContext: CoroutineContext?): Any? =
        eval(scope, coroutineContext, Undefined.SCRIPTABLE_UNDEFINED)

    internal fun eval(scope: VarScope, coroutineContext: CoroutineContext?, thisObj: Scriptable): Any? {
        val cx = Context.enter() as RhinoContext
        val previousCoroutineContext = cx.coroutineContext
        val previousAllowScriptRun = cx.allowScriptRun
        val ownsTopLevelEvaluation = cx.recursiveCount == 0
        if (coroutineContext != null &&
            (coroutineContext[Job] != null || ownsTopLevelEvaluation)
        ) {
            cx.coroutineContext = coroutineContext
        }
        cx.allowScriptRun = true
        cx.recursiveCount++
        val result: Any?
        try {
            cx.checkRecursive()
            val ret = script.exec(cx, scope, thisObj)
            result = RhinoScriptEngine.unwrapReturnValue(ret)
        } catch (re: RhinoException) {
            throw RhinoScriptEngine.createScriptException(re, source, sourceName)
        } finally {
            if (ownsTopLevelEvaluation) {
                closeRhinoRequestResources(cx.coroutineContext)
            }
            cx.coroutineContext = previousCoroutineContext
            // 内置库可能由正在执行的规则首次读取，返回时保留外层执行状态。
            cx.allowScriptRun = previousAllowScriptRun
            cx.recursiveCount--
            Context.exit()
        }
        return result
    }

    override suspend fun evalSuspend(scope: VarScope): Any? {
        val cx = Context.enter() as RhinoContext
        Context.exit()
        val ownsTopLevelEvaluation = cx.recursiveCount == 0
        val previousCoroutineContext = cx.coroutineContext
        val evaluationCoroutineContext = currentCoroutineContext()
        if (evaluationCoroutineContext[Job] != null || ownsTopLevelEvaluation) {
            cx.coroutineContext = evaluationCoroutineContext
        }
        var ret: Any?
        withContext(RhinoContextElement(cx)) {
            cx.allowScriptRun = true
            cx.recursiveCount++
            try {
                cx.checkRecursive()
                try {
                    ret = cx.executeScriptWithContinuations(script, scope)
                } catch (e: ContinuationPending) {
                    var pending = e
                    while (true) {
                        try {
                            @Suppress("UNCHECKED_CAST")
                            val suspendFunction = pending.applicationState as suspend () -> Any?
                            val functionResult = suspendFunction()
                            val continuation = pending.continuation
                            ret = cx.resumeContinuation(continuation, scope, functionResult)
                            break
                        } catch (e: ContinuationPending) {
                            pending = e
                        }
                    }
                }
            } catch (re: RhinoException) {
                throw RhinoScriptEngine.createScriptException(re, source, sourceName)
            } catch (var14: IOException) {
                throw ScriptException(var14)
            } finally {
                cx.allowScriptRun = false
                cx.recursiveCount--
                if (ownsTopLevelEvaluation) closeRhinoRequestResources(cx.coroutineContext)
                cx.coroutineContext = previousCoroutineContext
            }
        }
        return RhinoScriptEngine.unwrapReturnValue(ret)
    }

}
