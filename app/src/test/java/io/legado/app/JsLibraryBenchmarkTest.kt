package io.legado.app

import com.script.ScriptBindings
import com.script.rhino.CompiledLibrary
import com.script.rhino.RhinoScriptEngine
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.model.JsScopeBridge
import io.legado.app.model.SharedJsScope
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.Locale
import kotlin.system.measureNanoTime

/**
 * JS_LIB_BENCH=1 ./gradlew :app:testAppDebugUnitTest --tests '*JsLibraryBenchmarkTest' --rerun --info
 * 只比较同一环境的热缓存结果，不以时间作为 CI 断言。每轮报告整批耗时。
 */
class JsLibraryBenchmarkTest {
    @Test
    fun requestCosts() = runBlocking {
        assumeTrue(System.getenv("JS_LIB_BENCH") == "1")
        val small = "let n = 0; function render(body) { return ++n + ':' + body; }"
        val large = buildString {
            appendLine(small)
            repeat(4096) { appendLine("function helper$it(value) { return value + $it; }") }
        }
        val crypto = ProjectSources.app("src/main/assets/scripts/cryptojs.min.js")
        val old = JsScopeBridge.loadAsset
        JsScopeBridge.loadAsset = { crypto }
        try {
            val builtin = CompiledLibrary(crypto)
            val smallSource = source(small)
            val largeSource = source(large)
            // 同一 JVM 内以主动读取强制初始化作对照，不依赖不同进程的 JIT 状态。
            val useCrypto = "\nvar encoding = CryptoJS.enc.Hex;"
            val cryptoSource = source(small + useCrypto)
            val largeCryptoSource = source(large + useCrypto)
            println("JSBENCH bytes: small=${small.length}, large=${large.length}, crypto=${crypto.toByteArray().size}")
            val cases = linkedMapOf<String, suspend () -> Unit>(
                "standard" to { RhinoScriptEngine.getRuntimeScope(ScriptBindings()) },
                "standard+crypto" to { builtin.eval(RhinoScriptEngine.getRuntimeScope(ScriptBindings()), null) },
                "scope-small" to { SharedJsScope.createIsolatedScope(small, null) },
                "scope-large" to { SharedJsScope.createIsolatedScope(large, null) },
                "chapters-small" to { chapters(smallSource) },
                "chapters-large" to { chapters(largeSource) },
                "chapters-crypto" to { chapters(cryptoSource) },
                "chapters-large-crypto" to { chapters(largeCryptoSource) }
            )
            // 交替测量，避免只给最后一组充分预热。库的首次编译不计入样本。
            val samples = cases.mapValues { mutableListOf<Long>() }
            repeat(16) { round ->
                for ((name, action) in cases) {
                    val elapsed = measureNanoTime { repeat(8) { action() } }
                    if (round >= 5) samples.getValue(name).add(elapsed)
                }
            }
            for ((name, times) in samples) {
                val count = if (name.startsWith("chapters")) 32 else 8
                val ms = times.sorted().map { it / 1e6 }
                println(String.format(Locale.ROOT,
                    "JSBENCH %s n=%d median=%.3f ms p90=%.3f ms rate=%.0f/s",
                    name, count, ms[5], ms[9], count * 1000 / ms[5]))
            }
        } finally {
            JsScopeBridge.loadAsset = old
        }
    }

    private fun source(js: String) = BookSource(
        bookSourceName = "bench", bookSourceUrl = "https://bench.test", jsLib = js,
        ruleContent = ContentRule(content = "@js:render(result)")
    )

    // 走真实正文入口的内联正文分支，不计入外部网络、数据库和文件写入。
    private suspend fun chapters(source: BookSource) = coroutineScope {
        (1..4).map { i ->
            async(Dispatchers.Default) {
                val url = "https://bench.test/$i"
                val book = Book(bookUrl = url).apply { tocHtml = "chapter-$i" }
                val chapter = BookChapter(url = url, bookUrl = url, index = i)
                val result = WebBook.getContentAwait(source, book, chapter, "$url/next", needSave = false)
                assertEquals("1:chapter-$i", result.trim())
            }
        }.awaitAll()
    }
}
