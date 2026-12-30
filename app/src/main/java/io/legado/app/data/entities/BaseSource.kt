package io.legado.app.data.entities

import com.script.ScriptBindings
import com.script.buildScriptBindings
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.rhinoContextOrNull
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern.JS_PATTERN
import io.legado.app.constant.androidId
import io.legado.app.data.entities.rule.RowUi
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.CacheManager
import io.legado.app.help.JsExtensionsAndroid
import io.legado.app.help.config.AppConfig
import io.legado.app.help.crypto.SymmetricCryptoAndroid
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.TaskCookieContext
import io.legado.app.help.http.TaskCookieStore
import io.legado.app.model.SharedJsScope
import io.legado.app.model.jsSource.JsSourceEngine
import io.legado.app.model.login.LoginUiV2
import io.legado.app.utils.GSON
import io.legado.app.utils.GSONStrict
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.has
import io.legado.app.utils.printOnDebug
import org.htmlunit.corejs.javascript.Scriptable
import org.intellij.lang.annotations.Language
import kotlin.coroutines.CoroutineContext

/**
 * 可在js里调用,source.xxx()
 */
@Suppress("unused")
interface BaseSource : JsExtensionsAndroid, SourceContract {
    /**
     * 并发率
     */
    override var concurrentRate: String?

    /**
     * 登录地址
     */
    var loginUrl: String?

    /**
     * 登录UI
     */
    var loginUi: String?

    /**
     * 请求头
     */
    var header: String?

    /**
     * 启用cookieJar
     */
    override var enabledCookieJar: Boolean?

    /**
     * js库
     */
    override var jsLib: String?

    override fun getTag(): String

    override fun getKey(): String

    /**
     * 在当前请求内复用 jsLib，未传入请求上下文时每次独立执行。
     */
    override fun getShareScope(coroutineContext: CoroutineContext?): ScriptBindings? {
        return SharedJsScope.getScope(this, coroutineContext)
    }

    /** 清理公共库缓存；当前请求继续使用已初始化的作用域，下次请求重新加载。 */
    @androidx.annotation.WorkerThread
    fun refreshJSLib() {
        SharedJsScope.remove(jsLib)
    }

    override fun getSource(): BaseSource? {
        return this
    }

    private fun extractInlineJs(rule: String?): String? {
        val text = rule?.trim().orEmpty()
        if (text.isBlank()) return null
        val matcher = JS_PATTERN.matcher(text)
        if (!matcher.matches()) return null
        return (matcher.group(2) ?: matcher.group(1))?.trim()
    }

    fun loginUi(book: Book? = null, chapter: BookChapter? = null): List<RowUi>? {
        return loginUiWithJava(book, chapter, null)
    }

    /** 登录页面执行动态 loginUi 时使用的 java facade;保留 [loginUi] 旧入口。 */
    fun loginUiWithJava(
        book: Book? = null,
        chapter: BookChapter? = null,
        java: JsExtensionsAndroid? = null,
    ): List<RowUi>? {
        val rawLoginUi = loginUi?.trim().orEmpty()
        if (rawLoginUi.isBlank()) return null
        val loginUiJson = try {
            val jsRule = extractInlineJs(rawLoginUi)
            if (jsRule != null) {
                val result = evalJS(jsRule) {
                    put("book", book)
                    put("chapter", chapter)
                    java?.let { put("java", it) }
                }
                when {
                    result is String -> result
                    // NativeArray/NativeObject 等 Scriptable 内部可能嵌套 ConsString(模板字符串插值
                    // 产生的惰性拼接对象),GSON 反射会把它序列化成 {left,right,length,isFlat} 内部字段
                    // 而非字符串本身,导致按钮 action 变成乱码。改走引擎自身 JSON.stringify
                    result is Scriptable -> RhinoScriptEngine.stringifyScriptable(result) ?: GSON.toJson(result)
                    else -> GSON.toJson(result)
                }
            } else {
                rawLoginUi
            }
        } catch (e: Exception) {
            AppLog.put("解析登录UI规则出错", e)
            return null
        }
        return GSON.fromJsonArray<RowUi>(loginUiJson).onFailure {
            it.printOnDebug()
        }.getOrNull()
    }

    /** 登录UI v2:loginUi 字段为 {"version":2} 标记时启用显式状态协议 */
    fun isLoginUiV2(): Boolean {
        return LoginUiV2.isV2(loginUi)
    }

    /**
     * v2 渲染:loginUi(state) 与 search 等同居(声明式源=loginUrl JS,JS源=mainJs),
     * 状态跨边界走 JSON 字符串。返回归一化 JSON({rows:[...]})。
     */
    fun evalLoginUiV2(
        stateJson: String,
        book: Book? = null,
        chapter: BookChapter? = null,
    ): String? = evalLoginUiV2WithJava(stateJson, book, chapter, null)

    /** 页面专用入口，不改变旧 evalLoginUiV2 的 JVM 参数列表。 */
    fun evalLoginUiV2WithJava(
        stateJson: String,
        book: Book? = null,
        chapter: BookChapter? = null,
        java: JsExtensionsAndroid? = null,
    ): String? {
        val loginJs = getLoginJs()
            ?: throw NoStackTraceException("登录UI v2 需要 loginUrl JS 承载 loginUi/loginAction 函数")
        val js = "$loginJs\nloginUi(JSON.parse(String(__loginState)))"
        val result = evalJS(js) {
            put("__loginState", stateJson)
            put("book", book)
            put("chapter", chapter)
            java?.let { put("java", it) }
        }
        return JsSourceEngine.normalizeJsResult(result)
    }

    /** v2 动作派发:返回归一化命令 JSON */
    fun evalLoginActionV2(
        action: String,
        stateJson: String,
        formJson: String,
        book: Book? = null,
        chapter: BookChapter? = null,
    ): String? = evalLoginActionV2WithJava(action, stateJson, formJson, book, chapter, null)

    /** 页面专用入口，不改变旧 evalLoginActionV2 的 JVM 参数列表。 */
    fun evalLoginActionV2WithJava(
        action: String,
        stateJson: String,
        formJson: String,
        book: Book? = null,
        chapter: BookChapter? = null,
        java: JsExtensionsAndroid? = null,
    ): String? {
        val loginJs = getLoginJs()
            ?: throw NoStackTraceException("登录UI v2 需要 loginUrl JS 承载 loginUi/loginAction 函数")
        val js = "$loginJs\n" +
            "loginAction(String(__loginAction), JSON.parse(String(__loginState)), JSON.parse(String(__loginForm)))"
        val result = evalJS(js) {
            put("__loginAction", action)
            put("__loginState", stateJson)
            put("__loginForm", formJson)
            put("book", book)
            put("chapter", chapter)
            java?.let { put("java", it) }
        }
        return JsSourceEngine.normalizeJsResult(result)
    }

    fun getLoginJs(): String? {
        val loginJs = loginUrl?.trim()
        if (loginJs.isNullOrBlank()) return null
        return extractInlineJs(loginJs) ?: loginJs
    }

    /** 无参入口必须真实存在于 JVM，Kotlin 默认参数不能供 Rhino 调用。 */
    fun login() {
        login(null, null)
    }

    /** 调用 login 函数；保留原有两参数 JVM 入口。 */
    fun login(book: Book? = null, chapter: BookChapter? = null) {
        loginWithJava(book, chapter, null)
    }

    /** 登录函数执行入口，可选注入页面 facade。 */
    fun loginWithJava(
        book: Book? = null,
        chapter: BookChapter? = null,
        java: JsExtensionsAndroid? = null,
    ) {
        val loginJs = getLoginJs()
        if (!loginJs.isNullOrBlank()) {
            @Language("js")
            val js = """$loginJs
                if(typeof login=='function'){
                    login.apply(this);
                } else {
                    throw('Function login not implements!!!')
                }
            """.trimIndent()
            evalJS(js) {
                put("book", book)
                put("chapter", chapter)
                java?.let { put("java", it) }
            }
        }
    }

    /**
     * 解析header规则
     */
    override fun getHeaderMap(hasLoginHeader: Boolean) = HashMap<String, String>().apply {
        header?.let {
            try {
                val json = extractInlineJs(it)?.let { js ->
                    val result = evalJS(js)
                    // 规则直接 return 对象字面量而非 JSON.stringify(obj) 时,result 是
                    // NativeObject,.toString() 只会得到 "[object Object]" 导致解析静默失败
                    if (result is Scriptable) {
                        RhinoScriptEngine.stringifyScriptable(result) ?: result.toString()
                    } else {
                        result.toString()
                    }
                } ?: it
                GSONStrict.fromJsonObject<Map<String, String>>(json).getOrNull()?.let { map ->
                    putAll(map)
                } ?: GSON.fromJsonObject<Map<String, String>>(json).getOrNull()?.let { map ->
                    log("请求头规则 JSON 格式不规范，请改为规范格式")
                    putAll(map)
                }
            } catch (e: Exception) {
                AppLog.put("执行请求头规则出错\n$e", e)
            }
        }
        if (!has(AppConst.UA_NAME, true)) {
            put(AppConst.UA_NAME, AppConfig.userAgent)
        }
        if (hasLoginHeader) {
            getLoginHeaderMap()?.let {
                putAll(it)
            }
        }
    }

    /**
     * 获取用于登录的头部信息
     */
    fun getLoginHeader(): String? {
        return CacheManager.get("loginHeader_${getKey()}")
    }

    fun getLoginHeaderMap(): Map<String, String>? {
        val cache = getLoginHeader() ?: return null
        return GSON.fromJsonObject<Map<String, String>>(cache).getOrNull()
    }

    /**
     * 保存登录头部信息,map格式,访问时自动添加
     */
    fun putLoginHeader(header: String) {
        val headerMap = GSON.fromJsonObject<Map<String, String>>(header).getOrNull()
        val cookie = headerMap?.get("Cookie") ?: headerMap?.get("cookie")
        cookie?.let {
            CookieStore.replaceCookie(getKey(), it)
        }
        CacheManager.put("loginHeader_${getKey()}", header)
    }

    fun removeLoginHeader() {
        CacheManager.delete("loginHeader_${getKey()}")
        CookieStore.removeCookie(getKey())
    }

    /**
     * 获取用户信息,可以用来登录
     * 用户信息采用aes加密存储
     */
    fun getLoginInfo(): String? {
        try {
            val key = AppConst.androidId.encodeToByteArray(0, 16)
            val cache = CacheManager.get("userInfo_${getKey()}") ?: return null
            return SymmetricCryptoAndroid("AES", key).decryptStr(cache)
        } catch (e: Exception) {
            AppLog.put("获取登陆信息出错", e)
            return null
        }
    }

    fun getLoginInfoMap(): Map<String, String>? {
        return GSON.fromJsonObject<Map<String, String>>(getLoginInfo()).getOrNull()
    }

    /**
     * 保存用户信息,aes加密
     */
    fun putLoginInfo(info: String): Boolean {
        return try {
            val key = (AppConst.androidId).encodeToByteArray(0, 16)
            val encodeStr = SymmetricCryptoAndroid("AES", key).encryptBase64(info)
            CacheManager.put("userInfo_${getKey()}", encodeStr)
            true
        } catch (e: Exception) {
            AppLog.put("保存登陆信息出错", e)
            false
        }
    }

    fun removeLoginInfo() {
        CacheManager.delete("userInfo_${getKey()}")
    }

    /**
     * 设置自定义变量
     * @param variable 变量内容
     */
    fun setVariable(variable: String?) {
        if (variable != null) {
            CacheManager.put("sourceVariable_${getKey()}", variable)
        } else {
            CacheManager.delete("sourceVariable_${getKey()}")
        }
    }

    /**
     * 获取自定义变量
     */
    fun getVariable(): String {
        return CacheManager.get("sourceVariable_${getKey()}") ?: ""
    }

    /**
     * 保存数据
     */
    override fun put(key: String, value: String): String {
        CacheManager.put("v_${getKey()}_${key}", value)
        return value
    }

    /**
     * 获取保存的数据
     */
    override fun get(key: String): String {
        return CacheManager.get("v_${getKey()}_${key}") ?: ""
    }

    /**
     * 执行JS
     */
    @Throws(Exception::class)
    fun evalJS(
        jsStr: String,
        coroutineContext: CoroutineContext? = null,
        bindingsConfig: ScriptBindings.() -> Unit = {},
    ): Any? {
        return evalJSInternal(jsStr, coroutineContext, bindingsConfig, isolateSharedScope = false)
    }

    /**
     * 定时任务强制使用新作用域，即使调用方传入了已有请求的上下文。
     */
    fun evalJSInIsolatedScope(
        jsStr: String,
        coroutineContext: CoroutineContext? = null,
        bindingsConfig: ScriptBindings.() -> Unit = {},
    ): Any? {
        return evalJSInternal(jsStr, coroutineContext, bindingsConfig, isolateSharedScope = true)
    }

    private fun evalJSInternal(
        jsStr: String,
        coroutineContext: CoroutineContext?,
        bindingsConfig: ScriptBindings.() -> Unit,
        isolateSharedScope: Boolean,
    ): Any? {
        val bindings = buildScriptBindings { bindings ->
            bindings["java"] = this
            bindings["source"] = this
            bindings["baseUrl"] = getKey()
            val taskScope = cookieScopeKey
                ?.takeIf { enabledCookieJar == true }
                ?.let(io.legado.app.help.http.CookieBridge::taskCookieScopeValue)
            bindings["cookie"] = taskScope?.let {
                TaskCookieStore(it, getKey())
            } ?: CookieStore
            bindings["cache"] = CacheManager
            taskScope?.let {
                bindings["taskCookieScope"] = it
            }
            bindings.apply(bindingsConfig)
        }
        val sharedScope = if (isolateSharedScope) {
            SharedJsScope.createIsolatedScope(jsLib, coroutineContext)
        } else {
            // 请求头等同步回调通过 runScriptWithContext 传递当前请求。
            val context = coroutineContext ?: rhinoContextOrNull?.coroutineContext
            getShareScope(context) ?: SharedJsScope.getCryptoScope(context)
        }
        val scope = if (sharedScope == null) {
            RhinoScriptEngine.getRuntimeScope(bindings)
        } else {
            bindings.apply {
                chainTo(sharedScope)
            }
        }
        return RhinoScriptEngine.eval(jsStr, scope, coroutineContext)
    }
}
