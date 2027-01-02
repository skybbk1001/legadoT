package io.legado.app.help.wasm

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.help.wasm.WasmTestFixtures.bytes
import io.legado.app.help.wasm.WasmTestFixtures.writeTo
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WasmJsApiTest {
    @Test
    fun parsedModuleCacheReusesParseButKeepsInstanceMemoryIsolated() = withApi { api, _ ->
        val before = WasmNative.nativeCacheStats()
        val first = api.loadBytes(bytes("api.wasm"))
        val second = api.loadBytes(bytes("api.wasm"))
        val after = WasmNative.nativeCacheStats()
        assertTrue("Cache stats before=${before.contentToString()} after=${after.contentToString()}", after[1] > before[1]) // cache hit
        assertTrue(after[0] <= 8 && after[3] <= 16 * 1024 * 1024)
        first.writeBytes(256, byteArrayOf(0x55))
        assertEquals(0.toByte(), second.readBytes(256, 1)[0])
    }

    @Test
    fun rhinoLoadsPathBase64AndBytesAndRunsNumericAbi() = withApi { api, root ->
        writeTo(root, "api.wasm")
        assertEquals(42, api.load("api.wasm").callI32("add", 20, 22))
        assertEquals("9007199254740999", api.loadBase64(Base64.getEncoder().encodeToString(bytes("api.wasm")))
            .callI64("add64", "9007199254740997", "2"))
        assertEquals(4.0f, api.loadBytes(bytes("api.wasm")).callF32("addf32", 1.5f, 2.5f), 0.0001f)
        assertEquals(4.0, api.loadBytes(bytes("api.wasm")).callF64("addf64", 1.25, 2.75), 0.0001)
        assertEquals(Unit, api.loadBytes(bytes("api.wasm")).callVoid("noop"))
        val validation = api.loadBytes(bytes("api.wasm"))
        assertThrows(Exception::class.java) { validation.callI32("add64", 1, 2) }
        assertThrows(Exception::class.java) { validation.callI32("add", *Array<Any>(17) { 0 }) }

        val bindings = ScriptBindings().apply { put("wasm", api) }
        assertEquals(42, RhinoScriptEngine.eval("wasm.load('api.wasm').callI32('add', 20, 22)", bindings))
    }

    @Test
    fun memoryAndConvenienceByteStringJsonAbiRoundTripSafely() = withApi { api, _ ->
        val module = api.loadBytes(bytes("api.wasm"))
        assertEquals(64 * 1024, module.memorySize())
        val utf8 = "阅读WASM ✓"
        assertEquals(utf8.toByteArray(Charsets.UTF_8).size, module.writeUtf8(256, utf8))
        assertEquals(utf8, module.readUtf8(256, utf8.toByteArray(Charsets.UTF_8).size))
        assertEquals("echo_pair", module.exports().first { it == "echo_pair" })
        assertEquals(utf8, String(module.callBytes("echo_pair", utf8.toByteArray()), Charsets.UTF_8))
        assertEquals(utf8, module.callString("echo_pair", utf8))
        assertEquals(mapOf("algorithm" to "wasm", "ok" to true),
            module.callJson("echo_pair", mapOf("algorithm" to "wasm", "ok" to true)))
        assertThrows(IllegalArgumentException::class.java) {
            module.callBytes("echo_pair", ByteArray(8 * 1024 * 1024 + 1))
        }
        assertThrows(Exception::class.java) { module.readBytes(module.memorySize() - 1, 2) }
        assertThrows(Exception::class.java) { module.writeBytes(-1, byteArrayOf(1)) }
        assertThrows(Exception::class.java) { module.readUtf8(0, -1) }
    }

    @Test
    fun rejectsImportsStartInvalidSizeMemoryAndTableLimits() = withApi { api, root ->
        for (name in listOf(
            "bad.wasm", "import.wasm", "start.wasm", "large-memory.wasm", "max-memory.wasm",
            "large-table.wasm", "large-table-max.wasm"
        )) {
            writeTo(root, name)
            assertThrows(Exception::class.java) { api.load(name) }
        }
        assertThrows(Exception::class.java) { api.loadBase64("not base64!") }
        assertThrows(Exception::class.java) { api.loadBytes(ByteArray(4 * 1024 * 1024 + 1)) }
    }

    @Test
    fun limitsMemoryGrowthAndKeepsI64ExactAcrossRhinoBoundary() = withApi { api, _ ->
        val module = api.loadBytes(bytes("api.wasm"))
        assertEquals(1, module.callI32("grow_to_128"))
        assertEquals(8 * 1024 * 1024, module.memorySize())
        assertEquals(-1, module.callI32("grow_over_limit"))
        assertEquals(8 * 1024 * 1024, module.memorySize())
        val bindings = ScriptBindings().apply { put("wasm", api) }
        val other = api.loadBytes(bytes("api.wasm"))
        bindings.put("other", other)
        assertEquals("9007199254740999", RhinoScriptEngine.eval(
            "other.callI64('add64', '9007199254740997', '2')", bindings
        ))
    }

    @Test
    fun facadeIsStableQuotaIsBoundedAndCloseIsIdempotent() = withApi { api, root ->
        writeTo(root, "api.wasm")
        repeat(16) { api.load("api.wasm") }
        assertThrows(Exception::class.java) { api.load("api.wasm") }
        api.close()
        api.close()
        assertThrows(Exception::class.java) { api.load("api.wasm") }
    }

    @Test
    fun processWideInstanceQuotaIsReleasedOnClose() = withApi { _, root ->
        val owners = List(17) { WasmJsApi(root, EmptyCoroutineContext) }
        val modules = mutableListOf<WasmJsModule>()
        try {
            repeat(16) { modules += owners[it].loadBytes(bytes("api.wasm")) }
            assertThrows(Exception::class.java) { owners[16].loadBytes(bytes("api.wasm")) }
            modules.first().close()
            val replacement = owners[16].loadBytes(bytes("api.wasm"))
            modules += replacement
            assertEquals(42, replacement.callI32("add", 20, 22))
        } finally {
            owners.forEach { runCatching { it.close() } }
        }
    }

    @Test
    fun concurrentCloseAndCallsNeverCrashAndClosedModuleRejectsCalls() = withApi { _, root ->
        val owners = List(4) { WasmJsApi(root, EmptyCoroutineContext) }
        val modules = owners.map { it.loadBytes(bytes("api.wasm")) }
        val executor = Executors.newFixedThreadPool(8)
        try {
            val start = CountDownLatch(1)
            val calls = (0 until 64).map { index ->
                val module = modules[index % modules.size]
                executor.submit<Int> { start.await(); module.callI32("add", 20, 22) }
            }
            val closes = modules.map { module -> executor.submit { start.await(); module.close() } }
            start.countDown()
            calls.forEach { future ->
                val error = runCatching { future.get(10, TimeUnit.SECONDS) }.exceptionOrNull()
                if (error == null) {
                    assertEquals(42, future.get())
                } else {
                    assertTrue(error is ExecutionException)
                    assertTrue(error.cause?.message.orEmpty().contains("closed", ignoreCase = true))
                }
            }
            closes.forEach { it.get(10, TimeUnit.SECONDS) }
            modules.forEach { it.close(); assertThrows(Exception::class.java) { it.callI32("add", 20, 22) } }
        } finally {
            owners.forEach { runCatching { it.close() } }
            executor.shutdownNow()
        }
    }

    @Test
    fun instructionFuelStopsInfiniteLoopAndCloseRequestModules() {
        val root = Files.createTempDirectory("legado-wamr-fuel").toFile()
        val api = WasmJsApi(root, EmptyCoroutineContext, timeoutMs = 2_000, fuel = 10_000)
        try {
            val infinite = api.loadBytes(bytes("infinite.wasm"))
            val failure = assertThrows(Exception::class.java) { infinite.callVoid("loop") }
            assertTrue(failure.message.orEmpty().contains("instruction", ignoreCase = true))
            api.close()
            assertThrows(Exception::class.java) { infinite.callVoid("loop") }
        } finally {
            api.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun concurrentTimeoutRecoveryAndRhinoSandboxBoundary() = withApi { api, _ ->
        val executor = Executors.newFixedThreadPool(2)
        try {
            val loops = List(2) { executor.submit { api.loadBytes(bytes("infinite.wasm")).callVoid("loop") } }
            loops.forEach { assertThrows(Exception::class.java) { it.get(5, TimeUnit.SECONDS) } }
            assertEquals(42, api.loadBytes(bytes("api.wasm")).callI32("add", 20, 22))
        } finally {
            executor.shutdownNow()
        }
        val bindings = ScriptBindings().apply { put("wasm", api) }
        assertEquals(true, RhinoScriptEngine.eval(
            "try { new Packages.io.legado.app.help.wasm.WasmNative(); false } catch (e) { true }", bindings
        ))
    }

    @Test
    fun coroutineCancellationTerminatesNativeExecution() {
        runBlocking {
            val root = Files.createTempDirectory("legado-wamr-cancel").toFile()
            val moduleReady = CompletableDeferred<WasmJsModule>()
            try {
                val worker = launch(Dispatchers.Default) {
                    val api = WasmJsApi(root, currentCoroutineContext(), timeoutMs = 10_000, fuel = 500_000_000)
                    val module = api.loadBytes(bytes("infinite.wasm"))
                    moduleReady.complete(module)
                    try {
                        module.callVoid("loop")
                    } finally {
                        api.close()
                    }
                }
                val module = moduleReady.await()
                delay(100)
                worker.cancel()
                worker.join()
                assertThrows(Exception::class.java) { module.callVoid("loop") }
            } finally {
                root.deleteRecursively()
            }
        }
    }

    private fun withApi(block: (WasmJsApi, File) -> Unit) {
        val root = Files.createTempDirectory("legado-wamr").toFile()
        val api = WasmJsApi(root, EmptyCoroutineContext)
        try {
            block(api, root)
        } finally {
            api.close()
            root.deleteRecursively()
        }
    }
}
