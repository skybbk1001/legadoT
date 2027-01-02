package io.legado.app.help.wasm

import java.io.File

/** Shared fixture helpers; identical source is added to androidTest for device runs. */
object WasmTestFixtures {
    private const val RESOURCE_ROOT = "/wasm/"

    fun bytes(name: String): ByteArray = open(name).use { it.readBytes() }

    fun wat(name: String): String = String(bytes(name), Charsets.UTF_8)

    fun writeTo(cacheRoot: File, name: String, targetName: String = name): File =
        File(cacheRoot, targetName).apply {
            parentFile?.mkdirs()
            writeBytes(bytes(name))
        }

    private fun open(name: String) =
        WasmTestFixtures::class.java.getResourceAsStream(RESOURCE_ROOT + name)
            ?: error("Missing WASM fixture $RESOURCE_ROOT$name")
}
