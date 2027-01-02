package io.legado.app.help.wasm

import androidx.annotation.Keep
import com.google.gson.Gson
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

/** Script-facing capability facade: no WASI, Java objects, host imports, or native pointers. */
@Keep
class WasmJsApi internal constructor(
    private val cacheRoot: File,
    private val context: CoroutineContext = EmptyCoroutineContext,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val fuel: Int = DEFAULT_FUEL,
    private val resolveFile: ((String) -> File)? = null,
) : Closeable {
    private val modules = linkedSetOf<WasmJsModule>()
    private var closed = false

    init {
        require(timeoutMs > 0) { "WASM timeout must be positive" }
        require(fuel in 1..MAX_FUEL) { "WASM instruction budget must be in 1..$MAX_FUEL" }
    }

    /** Load a module from the application cache using a relative path. */
    @Synchronized
    fun load(path: String): WasmJsModule {
        check(!closed) { "WASM request is closed" }
        val file = (resolveFile?.invoke(path) ?: File(cacheRoot, path)).canonicalFile
        val root = cacheRoot.canonicalFile
        require(file.path.startsWith(root.path + File.separator)) {
            "WASM module must be inside the application cache directory"
        }
        require(file.isFile) { "WASM module file does not exist" }
        require(file.length() in 1..MAX_MODULE_BYTES.toLong()) {
            "WASM module must be between 1 byte and $MAX_MODULE_BYTES bytes"
        }
        return create(readBounded(file))
    }

    /** Load a base64-encoded binary. Decode is strictly bounded to 4 MiB. */
    @Synchronized
    fun loadBase64(base64: String): WasmJsModule {
        check(!closed) { "WASM request is closed" }
        require(base64.length <= MAX_BASE64_CHARS) { "WASM base64 input exceeds 4 MiB" }
        val bytes = try {
            Base64.getDecoder().decode(base64)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid WASM base64 data", e)
        }
        return create(bytes)
    }

    /** Load a caller-owned binary array; a native copy is made before this returns. */
    @Synchronized
    fun loadBytes(bytes: ByteArray): WasmJsModule {
        check(!closed) { "WASM request is closed" }
        return create(bytes.copyOf())
    }

    @Synchronized
    private fun create(bytes: ByteArray): WasmJsModule {
        check(!closed) { "WASM request is closed" }
        require(modules.size < MAX_MODULES_PER_REQUEST) {
            "A book-source request may load at most $MAX_MODULES_PER_REQUEST WASM modules"
        }
        require(bytes.isNotEmpty() && bytes.size <= MAX_MODULE_BYTES) {
            "WASM module must be between 1 byte and $MAX_MODULE_BYTES bytes"
        }
        val handle = WasmNative.nativeCreate(bytes, MessageDigest.getInstance("SHA-256").digest(bytes))
        return WasmJsModule(handle, context, timeoutMs, fuel) { module ->
            synchronized(this) { modules.remove(module) }
        }.also(modules::add)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val open = modules.toList()
        modules.clear()
        open.forEach { runCatching { it.close() } }
    }

    private fun readBounded(file: File): ByteArray {
        val output = ByteArray(file.length().toInt())
        FileInputStream(file).use { input ->
            var pos = 0
            while (pos < output.size) {
                val count = input.read(output, pos, output.size - pos)
                if (count < 0) throw IllegalArgumentException("WASM file changed while being read")
                pos += count
            }
            require(input.read() == -1) { "WASM file grew beyond its 4 MiB limit" }
        }
        return output
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 2_000L
        private const val DEFAULT_FUEL = 50_000_000
        private const val MAX_FUEL = 500_000_000
        private const val MAX_MODULE_BYTES = 4 * 1024 * 1024
        private const val MAX_BASE64_CHARS = ((MAX_MODULE_BYTES + 2) / 3) * 4
        private const val MAX_MODULES_PER_REQUEST = 16
    }
}

/** Mutable state, linear memory and exports are private to this module handle. */
@Keep
class WasmJsModule internal constructor(
    private var handle: Long,
    private val context: CoroutineContext,
    private val timeoutMs: Long,
    private val fuel: Int,
    private val onClose: (WasmJsModule) -> Unit = {},
) : Closeable {
    private var closed = false
    private var interrupted = false

    fun callI32(exportName: String, vararg args: Any): Int =
        call(exportName, I32, args.map(::coerceI32).toTypedArray()).toInt()

    /** I64 results are decimal strings to avoid JavaScript's 53-bit number precision loss. */
    fun callI64(exportName: String, vararg args: Any): String =
        call(exportName, I64, args.map(::coerceI64).toTypedArray()).toString()

    fun callF32(exportName: String, vararg args: Any): Float =
        Float.fromBits(call(exportName, F32, args.map(::coerceF32).toTypedArray()).toInt())

    fun callF64(exportName: String, vararg args: Any): Double =
        Double.fromBits(call(exportName, F64, args.map(::coerceF64).toTypedArray()))

    fun callVoid(exportName: String, vararg args: Any) {
        call(exportName, VOID, args.map(::coerceVoidArg).toTypedArray())
    }

    @Synchronized
    fun exports(): Array<String> {
        checkUsable()
        return WasmNative.nativeExports(handle).copyOf()
    }

    @Synchronized
    fun memorySize(): Int {
        checkUsable()
        return WasmNative.nativeMemorySize(handle)
    }

    @Synchronized
    fun readBytes(offset: Int, length: Int): ByteArray {
        checkUsable()
        require(offset >= 0 && length >= 0) { "WASM memory range cannot be negative" }
        return WasmNative.nativeReadBytes(handle, offset, length)
    }

    @Synchronized
    fun writeBytes(offset: Int, bytes: ByteArray): Int {
        checkUsable()
        require(offset >= 0) { "WASM memory offset cannot be negative" }
        return WasmNative.nativeWriteBytes(handle, offset, bytes.copyOf())
    }

    fun readUtf8(offset: Int, length: Int): String = decodeUtf8(readBytes(offset, length))

    fun writeUtf8(offset: Int, text: String): Int =
        writeBytes(offset, text.toByteArray(StandardCharsets.UTF_8))

    /**
     * Calls an ABI export `(inputPtr, inputLen) -> i64`, where the result packs
     * `(outputPtr << 32) | outputLen`; the module must export `alloc(i32)->i32`
     * and `dealloc(i32)->void`. Input and distinct output allocations are released;
     * the native side only sees linear-memory bytes.
     */
    @Synchronized
    fun callBytes(exportName: String, input: ByteArray): ByteArray = withInputMemory(input) { ptr, size ->
        var outputPtr: Long? = null
        try {
            val packed = call(exportName, I64, arrayOf(ptr, size))
            val actualOutputPtr = packed ushr 32
            outputPtr = actualOutputPtr
            val outputSize = packed and 0xffff_ffffL
            require(actualOutputPtr <= Int.MAX_VALUE && outputSize <= MAX_MEMORY_BYTES) {
                "WASM byte result is outside supported memory bounds"
            }
            readBytes(actualOutputPtr.toInt(), outputSize.toInt())
        } finally {
            outputPtr?.takeIf { it != ptr.toLong() }?.let { runCatching { callVoid("dealloc", it.toInt()) } }
        }
    }

    fun callString(exportName: String, input: String): String =
        decodeUtf8(callBytes(exportName, input.toByteArray(StandardCharsets.UTF_8)))

    fun callJson(exportName: String, input: Any?): Any? {
        val gson = Gson()
        val encodedJson = gson.toJson(input)
        return gson.fromJson(callString(exportName, encodedJson), Any::class.java)
    }

    @Synchronized
    private fun withInputMemory(input: ByteArray, block: (Int, Int) -> ByteArray): ByteArray {
        checkUsable()
        require(input.size <= MAX_MEMORY_BYTES) {
            "WASM ABI input exceeds the configured ${MAX_MEMORY_BYTES}-byte memory limit"
        }
        val ptr = callI32("alloc", input.size)
        require(ptr >= 0 && (input.isEmpty() || ptr != 0)) { "WASM alloc returned an invalid pointer" }
        try {
            writeBytes(ptr, input)
            return block(ptr, input.size)
        } finally {
            runCatching { callVoid("dealloc", ptr) }
        }
    }

    @Synchronized
    private fun call(exportName: String, resultKind: Int, args: Array<out Any>): Long {
        checkUsable()
        require(exportName.isNotBlank()) { "WASM export name is empty" }
        require(args.size <= MAX_ARGUMENTS) { "WASM call accepts at most $MAX_ARGUMENTS arguments" }
        val argKinds = IntArray(args.size)
        val packedArgs = LongArray(args.size)
        for (index in args.indices) {
            val encoded = encodeArgument(args[index])
            argKinds[index] = encoded.first
            packedArgs[index] = encoded.second
        }
        val currentHandle = handle
        val startedAt = System.nanoTime()
        val future = try {
            executor.submit<LongArray> {
                WasmNative.nativeCall(currentHandle, exportName, fuel, resultKind, argKinds, packedArgs)
            }
        } catch (e: RejectedExecutionException) {
            throw IllegalStateException("WASM executor is busy", e)
        }
        val job = context[Job]
        val cancellationRegistration = job?.invokeOnCompletion { cause ->
            if (cause is CancellationException) runCatching { WasmNative.nativeTerminate(currentHandle) }
        }
        try {
            while (true) {
                job?.ensureActive()
                val remaining = timeoutMs * 1_000_000L - (System.nanoTime() - startedAt)
                if (remaining <= 0) {
                    interrupted = true
                    terminateAndJoin(currentHandle, future, "timeout")
                    throw IllegalStateException("WASM call timed out: $exportName")
                }
                try {
                    val result = future.get(minOf(POLL_INTERVAL_MS * 1_000_000L, remaining), TimeUnit.NANOSECONDS)
                    return result.firstOrNull() ?: 0L
                } catch (_: TimeoutException) {
                    // Poll the request Job so cancellation can terminate native execution promptly.
                }
            }
        } catch (e: CancellationException) {
            interrupted = true
            terminateAndJoin(currentHandle, future, "cancellation")
            throw e
        } catch (e: InterruptedException) {
            interrupted = true
            terminateAndJoin(currentHandle, future, "interruption")
            Thread.currentThread().interrupt()
            throw IllegalStateException("WASM call interrupted: $exportName", e)
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            throw IllegalStateException("WASM call failed: $exportName: ${cause.message}", cause)
        } finally {
            cancellationRegistration?.dispose()
        }
    }

    private fun terminateAndJoin(currentHandle: Long, future: Future<LongArray>, reason: String) {
        runCatching { WasmNative.nativeTerminate(currentHandle) }
        try {
            future.get(5, TimeUnit.SECONDS)
        } catch (_: ExecutionException) {
            // Expected WAMR trap after instruction limit or asynchronous termination.
        } catch (_: TimeoutException) {
            val old = detachHandle()
            if (old != 0L) cleanupExecutor.execute {
                runCatching { future.get() }
                runCatching { WasmNative.nativeClose(old) }
                onClose(this)
            }
            throw IllegalStateException("WASM native call did not stop after $reason; instance detached safely")
        }
    }

    @Synchronized
    private fun detachHandle(): Long {
        val old = handle
        handle = 0
        closed = true
        return old
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val old = handle
        handle = 0
        if (old != 0L) WasmNative.nativeClose(old)
        onClose(this)
    }

    @Synchronized
    private fun checkUsable() {
        check(!closed && handle != 0L) { "WASM module is closed" }
        check(!interrupted) { "WASM module is unavailable after timeout or cancellation" }
        context[Job]?.ensureActive()
    }

    private fun encodeArgument(value: Any): Pair<Int, Long> = when (value) {
        is Byte, is Short, is Int -> I32 to (value as Number).toInt().toLong()
        is Long -> I64 to value
        is Float -> F32 to value.toRawBits().toLong()
        is Double -> {
            val integer = value.toLong()
            if (value.isFinite() && value == integer.toDouble() &&
                integer >= Int.MIN_VALUE && integer <= Int.MAX_VALUE) {
                I32 to integer
            } else {
                F64 to value.toRawBits()
            }
        }
        is String -> I64 to (value.toLongOrNull()
            ?: throw IllegalArgumentException("WASM i64 values must be decimal integers"))
        else -> throw IllegalArgumentException("WASM arguments must be numeric scalars or i64 decimal strings")
    }

    private fun coerceI32(value: Any): Int = when (value) {
        is Number -> {
            val d = value.toDouble()
            require(d.isFinite() && d % 1.0 == 0.0 && d >= Int.MIN_VALUE && d <= Int.MAX_VALUE) {
                "WASM i32 argument is outside its exact range"
            }
            d.toInt()
        }
        else -> throw IllegalArgumentException("WASM i32 arguments must be integers")
    }

    private fun coerceI64(value: Any): Long = when (value) {
        is String -> value.toLongOrNull() ?: throw IllegalArgumentException("Invalid decimal i64 argument")
        is Long -> value
        is Number -> {
            val d = value.toDouble()
            require(d.isFinite() && d % 1.0 == 0.0 && kotlin.math.abs(d) <= MAX_SAFE_JS_INTEGER) {
                "WASM i64 JS-number argument must be a safe integer; use a decimal string otherwise"
            }
            d.toLong()
        }
        else -> throw IllegalArgumentException("WASM i64 arguments must be decimal strings or exact integers")
    }

    private fun coerceF32(value: Any): Float =
        (value as? Number)?.toFloat() ?: throw IllegalArgumentException("WASM f32 arguments must be numbers")

    private fun coerceF64(value: Any): Double =
        (value as? Number)?.toDouble() ?: throw IllegalArgumentException("WASM f64 arguments must be numbers")

    private fun coerceVoidArg(value: Any): Any = when (value) {
        is Double -> if (value.isFinite() && value % 1.0 == 0.0 && value >= Int.MIN_VALUE && value <= Int.MAX_VALUE) value.toInt() else value
        else -> value
    }

    private fun decodeUtf8(bytes: ByteArray): String =
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    companion object {
        private const val I32 = 0
        private const val I64 = 1
        private const val F32 = 2
        private const val F64 = 3
        private const val VOID = -1
        private const val MAX_ARGUMENTS = 16
        private const val MAX_MEMORY_BYTES = 8 * 1024 * 1024L
        private const val MAX_SAFE_JS_INTEGER = 9_007_199_254_740_991.0
        private const val DEFAULT_TIMEOUT_MS = 2_000L
        private const val POLL_INTERVAL_MS = 25L

        private val threadIds = AtomicInteger()
        private val executor = ThreadPoolExecutor(
            2,
            4,
            30L,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(32),
            ThreadFactory { runnable ->
                Thread(runnable, "book-source-wasm-${threadIds.incrementAndGet()}").apply { isDaemon = true }
            },
            ThreadPoolExecutor.AbortPolicy(),
        )
        private val cleanupExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(
            ThreadFactory { runnable -> Thread(runnable, "book-source-wasm-cleanup").apply { isDaemon = true } },
        )

    }
}
