package com.script.rhino

import com.script.ScriptBindings
import org.htmlunit.corejs.javascript.CompilerEnvirons
import org.htmlunit.corejs.javascript.Context
import org.htmlunit.corejs.javascript.Parser
import org.htmlunit.corejs.javascript.ScriptableObject
import org.htmlunit.corejs.javascript.Undefined
import org.htmlunit.corejs.javascript.ast.ArrayLiteral
import org.htmlunit.corejs.javascript.ast.Assignment
import org.htmlunit.corejs.javascript.ast.AstNode
import org.htmlunit.corejs.javascript.ast.Name
import org.htmlunit.corejs.javascript.ast.ObjectLiteral
import org.htmlunit.corejs.javascript.ast.ObjectProperty
import org.htmlunit.corejs.javascript.ast.Spread
import org.htmlunit.corejs.javascript.ast.SpreadObjectProperty
import org.htmlunit.corejs.javascript.ast.VariableDeclaration
import java.util.function.Consumer
import java.util.function.Supplier
import kotlin.coroutines.CoroutineContext

/** 可跨请求复用的库脚本和常量名，不持有运行时作用域、函数或对象。 */
class CompiledLibrary(js: String) {
    private val script = RhinoScriptEngine.compileSource(js)
    private val constants = collectConstants(js)

    /** 仅用于形如 `var name = ...` 的单导出内置库。读写都落在本次请求，不能缓存实例。 */
    fun installLazyExport(scope: ScriptBindings, name: String) {
        var initialized = false
        var value: Any? = Undefined.instance
        scope.globalThis.defineProperty(name, Supplier {
            if (!initialized) {
                // 初始化期间再次读取时与普通 var 一样返回 undefined。沿用当前规则的协程上下文。
                initialized = true
                try {
                    eval(scope, null)
                } catch (e: Throwable) {
                    initialized = false
                    throw e
                }
            }
            value
        }, Consumer { replacement ->
            value = replacement
            initialized = true
        }, ScriptableObject.PERMANENT)
    }

    fun eval(scope: ScriptBindings, coroutineContext: CoroutineContext?) {
        // 与 Context.evaluateString 一致：库的顶层 this 是本次库的 globalThis。
        val global = scope.globalThis
        script.eval(scope, coroutineContext, global)
        for (name in constants) {
            if (global.has(name, global)) {
                global.setAttributes(name, global.getAttributes(name) or ScriptableObject.READONLY)
            }
        }
    }
}

private fun collectConstants(js: String): List<String> {
    if ("const" !in js) return emptyList()
    val names = mutableListOf<String>()

    // HtmlUnit 将 const 解析成 let，编译后已无法区分。只按顶层声明的源码位置
    // 恢复只读属性，不匹配注释、字符串或函数局部变量，也不冻结常量引用的对象。
    Context.enter().use { cx ->
        val env = CompilerEnvirons().apply { initFromContext(cx) }
        val root = Parser(env).parse(js, "jsLib", 1)
        for (node in root) {
            if (node is VariableDeclaration && js.startsWith("const", node.absolutePosition)) {
                node.variables.forEach { names.collectNames(it.target) }
            }
        }
    }
    return names
}

private fun MutableList<String>.collectNames(target: AstNode) {
    when (target) {
        is Name -> add(target.identifier)
        is ArrayLiteral -> target.elements.forEach { collectNames(it) }
        is ObjectLiteral -> target.elements.forEach { collectNames(it) }
        is ObjectProperty -> collectNames(target.value)
        is SpreadObjectProperty -> collectNames(target.spreadNode)
        is Spread -> collectNames(target.expression)
        is Assignment -> collectNames(target.left)
    }
}
