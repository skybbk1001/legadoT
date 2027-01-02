package io.legado.app.help.wasm

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.help.wasm.WasmTestFixtures.bytes
import io.legado.app.help.wasm.WasmTestFixtures.writeTo
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WasmAndroidRuntimeTest {
    @Test
    fun fastInterpreterRunsScalarStringAndMemoryAbiOnDevice() {
        val root = Files.createTempDirectory("legado-wamr-android").toFile()
        val api = WasmJsApi(root)
        try {
            writeTo(root, "api.wasm")
            val module = api.load("api.wasm")
            assertEquals(42, module.callI32("add", 20, 22))
            assertEquals("9007199254740999", module.callI64("add64", "9007199254740997", "2"))
            assertEquals("API26+ ✓", module.callString("echo_pair", "API26+ ✓"))
            assertEquals(64 * 1024, module.memorySize())
            assertEquals(1, module.callI32("grow_to_128"))
            assertEquals(8 * 1024 * 1024, module.memorySize())
            assertEquals(-1, module.callI32("grow_over_limit"))
        } finally {
            api.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun instructionLimitTerminatesInfiniteLoopAndInstanceCanBeClosed() {
        val api = WasmJsApi(Files.createTempDirectory("legado-wamr-timeout").toFile(), timeoutMs = 2_000, fuel = 50_000_000)
        try {
            val module = api.loadBytes(bytes("infinite.wasm"))
            assertThrows(Exception::class.java) { module.callVoid("loop") }
            api.close()
            assertThrows(Exception::class.java) { module.callVoid("loop") }
        } finally {
            api.close()
        }
    }
}
