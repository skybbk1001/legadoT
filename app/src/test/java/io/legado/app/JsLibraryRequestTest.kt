package io.legado.app

import com.script.ScriptBindings
import com.script.rhino.CompiledLibrary
import com.script.rhino.RhinoScriptEngine
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.help.http.HttpBridge
import io.legado.app.model.JsScopeBridge
import io.legado.app.model.SharedJsScope
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.webBook.WebBook
import io.legado.app.model.webBook.WebBookBridge
import io.legado.app.model.withJsLibraryRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit

class JsLibraryRequestTest {
    @Test
    fun overlappingSearchesKeepHeaderUrlLoginAndResultStatePrivate() = runBlocking {
        val previousClient = HttpBridge.proxyClient
        val previousFactory = WebBookBridge.newSearchBook
        // 两次 URL 规则都已写完才放行响应，避免靠线程调度碰运气。
        val barrier = CyclicBarrier(2)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            barrier.await(10, TimeUnit.SECONDS)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("<div>book</div>".toResponseBody()).build()
        }.build()
        val source = BookSource(
            bookSourceName = "并发搜索", bookSourceUrl = "https://search.test",
            jsLib = """
                let keyword = '';
                var state = { n: 0 };
                function step() { return ++state.n; }
                function start(k) { keyword = k; step(); }
                function read() { return keyword + step(); }
            """.trimIndent(),
            header = """<js>step(); '{"User-Agent":"fixture"}'</js>""",
            searchUrl = """<js>start(key); 'https://search.test/?q=' + key</js>""",
            loginCheckJs = "step(); result",
            ruleSearch = SearchRule(bookList = "div", name = "@js:read()", author = "@js:read()")
        )
        try {
            HttpBridge.proxyClient = { client }
            WebBookBridge.newSearchBook = { SearchBook(variable = it) }
            repeat(2) {
                val results = listOf("alpha", "beta").map { key ->
                    async(Dispatchers.IO) {
                        val book = WebBook.searchBookAwait(source, key).single()
                        book.name to book.author
                    }
                }.awaitAll()
                assertEquals(listOf("alpha4" to "alpha5", "beta4" to "beta5"), results)
            }
        } finally {
            HttpBridge.proxyClient = previousClient
            WebBookBridge.newSearchBook = previousFactory
        }
    }

    @Test
    fun standaloneParsersAndNestedRequestsHaveIndependentClosures() = runBlocking {
        val source = BookSource(
            bookSourceName = "隔离", bookSourceUrl = "https://first.test",
            jsLib = "this.next = (function(){ let n = 0; return function(){ return '' + ++n; }; })();"
        )
        val other = source.copy(bookSourceUrl = "https://second.test")
        val rule = AnalyzeRule(source = source)
        val url = AnalyzeUrl("https://first.test", source = source, headerMapF = emptyMap())
        assertEquals("1", rule.evalJS("next()"))
        assertEquals("1", url.evalJS("next()"))
        assertEquals("2", rule.evalJS("next()"))
        assertEquals("2", url.evalJS("next()"))
        withJsLibraryRequest(source) {
            assertEquals("1", source.evalJS("next()", currentCoroutineContext()))
            withContext(Dispatchers.IO) { assertEquals("2", source.evalJS("next()", coroutineContext)) }
            assertEquals("1", other.evalJS("next()", currentCoroutineContext()))
            withJsLibraryRequest(source) {
                assertEquals("1", source.evalJS("next()", currentCoroutineContext()))
            }
            assertEquals("3", source.evalJS("next()", currentCoroutineContext()))
        }
    }

    @Test
    fun lazyBuiltinInitializesOnceOnDemandAndRespectsOverrides() {
        val builtin = CompiledLibrary("var CryptoJS = { version: ++loads };")
        val scope = RhinoScriptEngine.getRuntimeScope(ScriptBindings())
        RhinoScriptEngine.eval("var loads = 0; function getLib() { return CryptoJS; }", scope)
        builtin.installLazyExport(scope, "CryptoJS")
        scope.globalThis.preventExtensions()
        val rule = ScriptBindings().apply { chainTo(scope) }
        assertEquals(true, RhinoScriptEngine.eval("'CryptoJS' in this && loads === 0", rule))
        assertEquals(true, RhinoScriptEngine.eval("this['Crypto' + 'JS'].version === 1 && getLib() === CryptoJS", rule))
        assertEquals(true, RhinoScriptEngine.eval("CryptoJS = null; CryptoJS === null && getLib().version === 1", rule))
        assertEquals(true, RhinoScriptEngine.eval("loads === 1", scope))

        val custom = RhinoScriptEngine.getRuntimeScope(ScriptBindings())
        builtin.installLazyExport(custom, "CryptoJS")
        assertEquals(true, RhinoScriptEngine.eval("var CryptoJS = null; CryptoJS === null", custom))
    }

    @Test
    fun lazyCryptoIsAvailableInLibraryAndRuleAndPrivateToRequest() {
        val previous = JsScopeBridge.loadAsset
        try {
            JsScopeBridge.loadAsset = { ProjectSources.app("src/main/assets/$it") }
            for (init in listOf("", "var encoding = CryptoJS.enc.Hex;")) {
                val source = BookSource(
                    bookSourceName = "CryptoJS", bookSourceUrl = "https://crypto.test",
                    jsLib = "$init function getLib() { return CryptoJS; }"
                )
                repeat(2) {
                    val rule = AnalyzeRule(source = source)
                    assertEquals(true, rule.evalJS("getLib() === CryptoJS && !CryptoJS.lib.seen"))
                    rule.evalJS("CryptoJS.lib.seen = true")
                    assertEquals("616263", rule.evalJS(
                        "getLib().lib.seen && CryptoJS.enc.Hex.stringify(CryptoJS.enc.Utf8.parse('abc'))"
                    ))
                }
            }
        } finally {
            JsScopeBridge.loadAsset = previous
        }
    }

    @Test
    fun compiledBuiltinLibraryDoesNotReuseRuntimeObjects() {
        val library = CompiledLibrary(ProjectSources.app("src/main/assets/scripts/cryptojs.min.js"))
        repeat(2) {
            val scope = RhinoScriptEngine.getRuntimeScope(ScriptBindings())
            library.eval(scope, null)
            assertEquals(true, RhinoScriptEngine.eval("CryptoJS.lib.testFlag === undefined", scope))
            RhinoScriptEngine.eval("CryptoJS.lib.testFlag = true", scope)
        }
    }

    @Test
    fun remoteLibrariesReuseCompilationButRunInOrderForEachRequest() {
        val source = BookSource(
            bookSourceName = "远程库", bookSourceUrl = "https://remote.test",
            jsLib = """{"a":"https://remote.test/a.js","b":"https://remote.test/b.js"}"""
        )
        val previous = JsScopeBridge.download
        var downloads = 0
        try {
            JsScopeBridge.download = {
                downloads++
                if (it.endsWith("a.js")) "var n = 0;" else "n++; function next() { return '' + ++n; }"
            }
            repeat(2) { assertEquals("2", source.evalJS("next()")) }
            assertEquals(2, downloads)
            SharedJsScope.remove(source.jsLib)
            assertEquals("2", source.evalJS("next()"))
            assertEquals(4, downloads)
        } finally {
            SharedJsScope.remove(source.jsLib)
            JsScopeBridge.download = previous
        }
    }
}
