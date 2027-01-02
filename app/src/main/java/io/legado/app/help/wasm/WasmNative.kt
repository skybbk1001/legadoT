package io.legado.app.help.wasm

import androidx.annotation.Keep
import java.io.File

/** Private JNI boundary; the Rhino class shutter intentionally hides this class. */
@Keep
object WasmNative {
    init {
        val hostLibrary = System.getProperty("legado.wasm.native.library")
        if (!hostLibrary.isNullOrBlank()) {
            System.load(File(hostLibrary).absolutePath)
        } else {
            System.loadLibrary("legado_wasm")
        }
    }

    @JvmStatic external fun nativeCreate(bytes: ByteArray, sha256: ByteArray): Long
    @JvmStatic external fun nativeClose(handle: Long)
    @JvmStatic external fun nativeTerminate(handle: Long)
    @JvmStatic external fun nativeCall(
        handle: Long,
        exportName: String,
        fuel: Int,
        resultKind: Int,
        argumentKinds: IntArray,
        arguments: LongArray,
    ): LongArray
    @JvmStatic external fun nativeExports(handle: Long): Array<String>
    @JvmStatic external fun nativeMemorySize(handle: Long): Int
    @JvmStatic external fun nativeCacheStats(): LongArray
    @JvmStatic external fun nativeReadBytes(handle: Long, offset: Int, length: Int): ByteArray
    @JvmStatic external fun nativeWriteBytes(handle: Long, offset: Int, bytes: ByteArray): Int
}
