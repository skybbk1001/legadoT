package io.legado.app.model

import androidx.collection.LruCache
import com.google.gson.reflect.TypeToken
import com.script.ScriptBindings
import com.script.rhino.CompiledLibrary
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.RhinoRequestResourceOwner
import com.script.rhino.rhinoContextOrNull
import io.legado.app.data.entities.SourceContract
import io.legado.app.exception.NoStackTraceException
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isJsonObject
import java.io.Closeable
import java.io.FileNotFoundException
import java.lang.ref.WeakReference
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** 一次请求的串行规则共用库状态。并行分页等独立分支必须各自创建新请求。 */
internal class JsLibraryRequest(private val source: SourceContract) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<JsLibraryRequest>

    private var scope: ScriptBindings? = null

    internal fun matches(other: SourceContract) = source === other

    internal fun getOrCreate(jsLib: String, context: CoroutineContext): ScriptBindings {
        return scope ?: SharedJsScope.createIsolatedScope(jsLib, context).also { scope = it }
    }
}

/** Native handles are owned by one business request or by the outermost standalone Rhino eval. */
private class JsRequestResourceContext :
    AbstractCoroutineContextElement(Key), RhinoRequestResourceOwner, Closeable {
    companion object Key : CoroutineContext.Key<JsRequestResourceContext>

    private val resources = LinkedHashMap<Any, Closeable>()
    private var closed = false
    @Volatile
    var closeAtRhinoEvalExit = false

    @Synchronized
    fun <T : Closeable> getOrCreate(key: Any, factory: () -> T): T {
        check(!closed) { "JavaScript request resources are already closed" }
        @Suppress("UNCHECKED_CAST")
        return (resources[key] as? T) ?: factory().also { resources[key] = it }
    }

    override fun closeRhinoRequestResources() {
        if (closeAtRhinoEvalExit) close()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val toClose = resources.values.toList().asReversed()
        resources.clear()
        var failure: Exception? = null
        for (resource in toClose) {
            try {
                resource.close()
            } catch (e: Exception) {
                if (failure == null) failure = e else failure.addSuppressed(e)
            }
        }
        failure?.let { throw it }
    }
}

/** Return a handle that is deterministically closed at the current script/request boundary. */
fun <T : Closeable> CoroutineContext.jsRequestResource(key: Any, factory: () -> T): T {
    val fromContext = this[JsRequestResourceContext]
        ?: rhinoContextOrNull?.coroutineContext?.get(JsRequestResourceContext)
    if (fromContext != null) return fromContext.getOrCreate(key, factory)

    val cx = rhinoContextOrNull
        ?: error("Request-scoped resources require an active Rhino evaluation")
    val resources = synchronized(cx) {
        cx.coroutineContext?.get(JsRequestResourceContext) ?: JsRequestResourceContext().also {
            it.closeAtRhinoEvalExit = true
            cx.coroutineContext = (cx.coroutineContext ?: this) + it
        }
    }
    return resources.getOrCreate(key, factory)
}

/** 每个业务入口都覆盖父请求，包括同一书源的嵌套请求。 */
suspend fun <T> withJsLibraryRequest(source: SourceContract?, block: suspend () -> T): T {
    if (source == null) return block()
    val resources = JsRequestResourceContext()
    return try {
        val requestContext: CoroutineContext = if (source.jsLib.isNullOrBlank()) {
            resources
        } else {
            JsLibraryRequest(source) + resources
        }
        withContext(requestContext) { block() }
    } finally {
        resources.close()
    }
}

/** 独立使用的解析器也有自己的生命周期，不把状态挂在书源或线程上。 */
internal fun CoroutineContext.withLibraryRequest(source: SourceContract?): CoroutineContext {
    if (source == null || source.jsLib.isNullOrBlank() || this[JsLibraryRequest]?.matches(source) == true) {
        return this
    }
    return this + JsLibraryRequest(source)
}

object SharedJsScope {

    // 下载、编译和运行均不占用缓存锁，刷新也不等待正在下载的旧条目。
    private val libraries = LruCache<String, LibraryEntry>(16)

    private class LibraryEntry(val jsLib: String) {
        val urls = remoteUrls(jsLib)
        val compiled by lazy {
            urls?.map { CompiledLibrary(loadRemote(it, this)) } ?: listOf(CompiledLibrary(jsLib))
        }
    }

    private const val CRYPTO_JS_ASSET = "scripts/cryptojs.min.js"
    @Volatile
    private var cryptoLibrary: CompiledLibrary? = null
    @Volatile
    private var cryptoScope: WeakReference<ScriptBindings>? = null
    private val cryptoLock = Any()
    private const val CRYPTO_JS_ERROR_KEY = "cryptojs_load_error"

    private fun loadCryptoJs(): CompiledLibrary? = synchronized(cryptoLock) {
        cryptoLibrary?.let { return it }
        val text = try {
            JsScopeBridge.loadAsset(CRYPTO_JS_ASSET) ?: throw FileNotFoundException(CRYPTO_JS_ASSET)
        } catch (e: Throwable) {
            val msg = "加载CryptoJS失败: ${e.message}"
            runCatching {
                JsScopeBridge.cachePut(CRYPTO_JS_ERROR_KEY, msg)
                JsScopeBridge.logDebug(msg)
                JsScopeBridge.putAppDebug(msg)
            }
            return null
        }
        CompiledLibrary(text).also { cryptoLibrary = it }
    }

    /** 未配置 jsLib 时仍复用原有的密封 CryptoJS 层。 */
    fun getCryptoScope(coroutineContext: CoroutineContext?): ScriptBindings? {
        cryptoScope?.get()?.let { return it }
        synchronized(cryptoLock) {
            cryptoScope?.get()?.let { return it }
            val library = loadCryptoJs() ?: return null
            val scope = RhinoScriptEngine.getRuntimeScope(ScriptBindings())
            library.eval(scope, coroutineContext)
            scope.sealObject()
            cryptoScope = WeakReference(scope)
            return scope
        }
    }

    fun getScope(source: SourceContract, coroutineContext: CoroutineContext?): ScriptBindings? {
        val jsLib = source.jsLib?.takeUnless { it.isBlank() } ?: return null
        val request = coroutineContext?.get(JsLibraryRequest)
        return if (request != null && request.matches(source)) {
            request.getOrCreate(jsLib, coroutineContext)
        } else {
            createIsolatedScope(jsLib, coroutineContext)
        }
    }

    fun createIsolatedScope(jsLib: String?, coroutineContext: CoroutineContext?): ScriptBindings {
        val scope = RhinoScriptEngine.getRuntimeScope(ScriptBindings())
        if (jsLib.isNullOrBlank()) {
            loadCryptoJs()?.eval(scope, coroutineContext)
            scope.sealObject()
        } else {
            // 库或规则首次访问（含动态属性名）才初始化，不能按源代码字符串猜测是否使用。
            loadCryptoJs()?.installLazyExport(scope, "CryptoJS")
            val entry = synchronized(libraries) {
                libraries[jsLib] ?: LibraryEntry(jsLib).also { libraries.put(jsLib, it) }
            }
            entry.compiled.forEach { it.eval(scope, coroutineContext) }
            // sealObject 连已有的 let/var 也禁止赋值；请求私有库只需禁止新增全局属性。
            scope.globalThis.preventExtensions()
        }
        return scope
    }

    private fun remoteUrls(jsLib: String): List<String>? {
        if (!jsLib.isJsonObject()) return null
        val jsMap: Map<String, String> = GSON.fromJson(
            jsLib, TypeToken.getParameterized(Map::class.java, String::class.java, String::class.java).type
        )
        return jsMap.values.filter { it.isAbsUrl() }
    }

    private fun loadRemote(url: String, entry: LibraryEntry): String {
        val key = MD5Utils.md5Encode(url)
        synchronized(libraries) { JsScopeBridge.cacheGet(key) }?.let { return it }
        val js = JsScopeBridge.download(url) ?: throw NoStackTraceException("下载jsLib-${url}失败")
        synchronized(libraries) {
            // 刷新前启动的下载只能服务原请求，不能再把旧脚本写回磁盘。
            if (libraries[entry.jsLib] === entry && JsScopeBridge.cacheGet(key) == null) {
                JsScopeBridge.cachePut(key, js)
            }
        }
        return js
    }

    fun remove(jsLib: String?) {
        if (jsLib.isNullOrBlank()) return
        synchronized(libraries) {
            val entry = libraries.remove(jsLib)
            // 内存条目可能已被淘汰；损坏的旧配置也不能阻止用户保存新书源。
            val urls = (entry?.urls ?: runCatching { remoteUrls(jsLib) }.getOrNull()).orEmpty().toSet()
            if (urls.isEmpty()) return
            // 不同名称或组合可能引用同一 URL，共享磁盘文件的编译结果也要失效。
            for ((key, other) in libraries.snapshot()) {
                if (other.urls?.any { it in urls } == true) libraries.remove(key)
            }
            urls.forEach { JsScopeBridge.cacheRemove(MD5Utils.md5Encode(it)) }
        }
    }
}
