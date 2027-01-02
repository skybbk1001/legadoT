package io.legado.app

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Build
import android.webkit.WebView
import com.github.liuyueyi.quick.transfer.constants.TransType
import com.jeremyliao.liveeventbus.LiveEventBus
import com.jeremyliao.liveeventbus.logger.DefaultLogger
import com.script.rhino.ReadOnlyJavaObject
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.RhinoWrapFactory
import io.legado.app.base.AppContextWrapper
import io.legado.app.help.nostr.NostrProfileStore
import io.legado.app.help.nostr.NostrSigners
import io.legado.app.constant.AppConst.channelIdDownload
import io.legado.app.constant.AppConst.channelIdReadAloud
import io.legado.app.constant.AppConst.channelIdWeb
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.constant.SharedLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.BigVariableStore
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.ExploreRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.help.AppFreezeMonitor
import io.legado.app.help.AppWebDav
import io.legado.app.help.CacheBridge
import io.legado.app.help.CrashHandler
import io.legado.app.help.DefaultData
import io.legado.app.help.DispatchersMonitor
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.RuleBigDataHelp
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.config.ThemeConfig.applyDayNight
import io.legado.app.help.config.ThemeConfig.applyDayNightInit
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.CookieBridge
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.TaskCookieContext
import io.legado.app.help.http.TaskCookieStore
import io.legado.app.help.http.Cronet
import io.legado.app.help.http.HttpBridge
import io.legado.app.help.http.ObsoleteUrlFactory
import io.legado.app.help.http.getProxyClient
import io.legado.app.help.http.newCallStrResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.rhino.NativeBaseSource
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.storage.Backup
import io.legado.app.lib.theme.WallpaperSeed
import io.legado.app.model.BookCover
import io.legado.app.model.Debug
import io.legado.app.model.DebugBridge
import io.legado.app.model.JsScopeBridge
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRuleAndroidDelegate
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.AnalyzeUrlAndroidDelegate
import io.legado.app.model.analyzeRule.BackstageWebViewFetcher
import io.legado.app.model.analyzeRule.WebBookPreUpdateHook
import io.legado.app.model.localBook.LocalBookAndroidDelegate
import io.legado.app.model.webBook.WebBookAndroidDelegate
import io.legado.app.service.AutoTaskProcessDiagnostics
import io.legado.app.service.AutoTaskScheduler
import io.legado.app.service.AutoTaskService
import io.legado.app.service.ServiceFloatingCapsuleManager
import io.legado.app.ui.widget.dialog.CodeEditorWebViewPool
import io.legado.app.utils.ACache
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.LogUtils
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.isDebuggable
import io.legado.app.utils.isWebLoginProcess
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.chromium.base.ThreadUtils
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.logging.Level

class App : Application() {

    private lateinit var oldConfig: Configuration

    /** SharedJsScope 的 jsLib 文件缓存(cacheDir/shareJs), 与迁移前 SharedJsScope 内部实现一致 */
    private val jsScopeACache by lazy { ACache.get(java.io.File(appCtx.cacheDir, "shareJs")) }

    override fun onCreate() {
        super.onCreate()
        oldConfig = Configuration(resources.configuration)
        // 登录子进程只运行浏览器；书源脚本、数据库、缓存、调度和服务都留在主进程。
        if (isWebLoginProcess()) return
        AutoTaskProcessDiagnostics.recordOnProcessStart(this)
        SharedLog.isDebug = BuildConfig.DEBUG
        SharedLog.put = { message, throwable -> AppLog.put(message, throwable) }
        BigVariableStore.putBookVariable = RuleBigDataHelp::putBookVariable
        BigVariableStore.getBookVariable = RuleBigDataHelp::getBookVariable
        BigVariableStore.putChapterVariable = RuleBigDataHelp::putChapterVariable
        BigVariableStore.getChapterVariable = RuleBigDataHelp::getChapterVariable
        BigVariableStore.putRssVariable = RuleBigDataHelp::putRssVariable
        BigVariableStore.getRssVariable = RuleBigDataHelp::getRssVariable
        CacheBridge.dbGet = { key -> appDb.cacheDao.get(key) }
        CacheBridge.dbPut = { cache -> appDb.cacheDao.insert(cache) }
        CacheBridge.dbDelete = { key -> appDb.cacheDao.delete(key) }
        CacheBridge.filePutBinary = { key, value, saveTime -> ACache.get().put(key, value, saveTime) }
        CacheBridge.fileGetBinary = { key -> ACache.get().getAsBinary(key) }
        CacheBridge.filePutString = { key, value, saveTime -> ACache.get().put(key, value, saveTime) }
        CacheBridge.fileGetString = { key -> ACache.get().getAsString(key) }
        CacheBridge.fileRemove = { key -> ACache.get().remove(key) }
        //规则编排器(AnalyzeRule/AnalyzeUrl/SharedJsScope 已迁入 shared)平台桥接
        DebugBridge.log = { sourceUrl, msg ->
            if (sourceUrl == null) Debug.log(msg) else Debug.log(sourceUrl, msg)
        }
        DebugBridge.putDebug = { tag, msg ->
            AppLog.putDebug(msg, tag = tag ?: "源")
        }
        CookieBridge.store = CookieStore
        CookieBridge.taskScopeProvider = TaskCookieContext::currentHeaderValue
        CookieBridge.taskSourceKeyProvider = {
            TaskCookieContext.currentTaskKey()?.let { "auto_task:$it" }
        }
        CookieBridge.taskCookieStoreProvider = { scope, sourceKey ->
            TaskCookieStore(scope, sourceKey)
        }
        HttpBridge.proxyClient = { proxy -> getProxyClient(proxy) }
        JsScopeBridge.loadAsset = { path ->
            runCatching {
                appCtx.assets.open(path).bufferedReader().use { it.readText() }
            }.getOrNull()
        }
        JsScopeBridge.cacheGet = { key -> jsScopeACache.getAsString(key) }
        JsScopeBridge.cachePut = { key, value -> jsScopeACache.put(key, value) }
        JsScopeBridge.cacheRemove = { key -> jsScopeACache.remove(key) }
        JsScopeBridge.download = { url ->
            runBlocking { okHttpClient.newCallStrResponse { url(url) }.body }
        }
        JsScopeBridge.logDebug = { msg -> Debug.log(msg) }
        JsScopeBridge.putAppDebug = { msg -> AppLog.putDebug(msg) }
        AnalyzeRule.javaDelegateFactory = { AnalyzeRuleAndroidDelegate(it) }
        AnalyzeRule.preUpdateHook = WebBookPreUpdateHook
        AnalyzeUrl.javaDelegateFactory = { AnalyzeUrlAndroidDelegate(it) }
        AnalyzeUrl.webViewFetcher = BackstageWebViewFetcher
        //webBook 在线书籍模型(已迁入 shared)平台桥接
        WebBookAndroidDelegate.install()
        //localBook 本地书解析器(已迁入 shared)平台桥接
        LocalBookAndroidDelegate.install()
        CrashHandler(this)
        if (isDebuggable) {
            ThreadUtils.setThreadAssertsDisabledForTesting(true)
        }
        oldConfig = Configuration(resources.configuration)
        applyDayNightInit(this)
        // N4 壁纸动态色:上次开启了跟随+自动更新则补挂壁纸颜色变化监听(App 级单例,主线程)
        WallpaperSeed.restoreListenerIfNeeded(this)
        registerActivityLifecycleCallbacks(LifecycleHelp)
        ServiceFloatingCapsuleManager.sync(this)
        defaultSharedPreferences.registerOnSharedPreferenceChangeListener(AppConfig)
        initRhino()
        //已登录 Nostr：启动后独立协程同步本账号资料（头像/昵称），不受下面启动流程是否出错影响
        Coroutine.async {
            NostrSigners.currentPubkey()?.let { pubkey ->
                NostrProfileStore.sync(listOf(pubkey))
            }
        }.onError {
            AppLog.put("同步 Nostr 账号资料失败\n${it.localizedMessage}", it)
        }
        Coroutine.async {
            LogUtils.init(this@App)
            LogUtils.d("App", "onCreate")
            LogUtils.logDeviceInfo()
            //预热代码编辑器 WebView，减少首次打开等待
            launch(kotlinx.coroutines.Dispatchers.Main) {
                try {
                    CodeEditorWebViewPool.prewarm(this@App)
                } catch (_: Exception) {
                }
            }
            //预下载Cronet so
            Cronet.preDownload()
            createNotificationChannels()
            LiveEventBus.config()
                .lifecycleObserverAlwaysActive(true)
                .autoClear(false)
                .enableLogger(BuildConfig.DEBUG || AppConfig.recordLog)
                .setLogger(EventLogger())
            DefaultData.upVersion()
            URL.setURLStreamHandlerFactory(ObsoleteUrlFactory(okHttpClient))
            AppFreezeMonitor.init(this@App)
            DispatchersMonitor.init()
            launch { installGmsTlsProvider(appCtx) }
            //初始化封面
            BookCover.toString()
            //清除过期数据
            appDb.cacheDao.clearDeadline(System.currentTimeMillis())
            if (getPrefBoolean(PreferKey.autoClearExpired, true)) {
                val clearTime = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
                appDb.searchBookDao.clearExpired(clearTime)
            }
            RuleBigDataHelp.clearInvalid()
            BookHelp.clearInvalidCache()
            Backup.clearCache()
            ReadBookConfig.clearBgAndCache()
            ThemeConfig.clearBg()
            //初始化简繁转换引擎
            when (AppConfig.chineseConverterType) {
                1 -> {
                    ChineseUtils.fixT2sDict()
                    ChineseUtils.preLoad(true, TransType.TRADITIONAL_TO_SIMPLE)
                }

                2 -> ChineseUtils.preLoad(true, TransType.SIMPLE_TO_TRADITIONAL)
            }
            //调整排序序号
            SourceHelp.adjustSortNumber()
            AutoTaskScheduler.onAppReady(this@App)
            //同步阅读记录
            if (AppConfig.syncBookProgress) {
                AppWebDav.downloadAllBookProgress()
            }
            if (!AutoTaskScheduler.usesAlarms() && getPrefBoolean(PreferKey.autoTaskService)) {
                AutoTaskService.start(appCtx)
            }
        }
    }

    override fun attachBaseContext(base: Context) {
        // 早于 ContentProvider/Application 初始化，不能等到 Activity 创建后再设目录。
        if (base.isWebLoginProcess() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WebView.setDataDirectorySuffix("web_login")
        }
        super.attachBaseContext(AppContextWrapper.wrap(base))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val diff = newConfig.diff(oldConfig)
        if (!isWebLoginProcess() && (diff and ActivityInfo.CONFIG_UI_MODE) != 0) {
            applyDayNight(this)
        }
        if (!isWebLoginProcess()) {
            ServiceFloatingCapsuleManager.onConfigurationChanged(this)
        }
        oldConfig = Configuration(newConfig)
    }

    /**
     * 尝试在安装了GMS的设备上(GMS或者MicroG)使用GMS内置的Conscrypt
     * 作为首选JCE提供程序，而使Okhttp在低版本Android上
     * 能够启用TLSv1.3
     * https://f-droid.org/zh_Hans/2020/05/29/android-updates-and-tls-connections.html
     * https://developer.android.google.cn/reference/javax/net/ssl/SSLSocket
     *
     * @param context
     * @return
     */
    private fun installGmsTlsProvider(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return
        }
        try {
            val gmsPackageName = "com.google.android.gms"
            val appInfo = packageManager.getApplicationInfo(gmsPackageName, 0)
            if ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0) {
                return
            }
            val gms = context.createPackageContext(
                gmsPackageName,
                CONTEXT_INCLUDE_CODE or CONTEXT_IGNORE_SECURITY
            )
            gms.classLoader
                .loadClass("com.google.android.gms.common.security.ProviderInstallerImpl")
                .getMethod("insertProvider", Context::class.java)
                .invoke(null, gms)
        } catch (e: java.lang.Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 创建通知ID
     */
    private fun createNotificationChannels() {
        val downloadChannel = NotificationChannel(
            channelIdDownload,
            getString(R.string.action_download),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val readAloudChannel = NotificationChannel(
            channelIdReadAloud,
            getString(R.string.read_aloud),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val webChannel = NotificationChannel(
            channelIdWeb,
            getString(R.string.web_service),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        //向notification manager 提交channel
        notificationManager.createNotificationChannels(
            listOf(
                downloadChannel,
                readAloudChannel,
                webChannel
            )
        )
    }

    private fun initRhino() {
        // 关键脚本运行基础设施需在冷启动早期完成，避免异步初始化时序导致 Context 类型不一致
        RhinoScriptEngine
        RhinoWrapFactory.register(BookSource::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(RssSource::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(HttpTTS::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(ExploreRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(SearchRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(BookInfoRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(ContentRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(BookChapter::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(Book.ReadConfig::class.java, ReadOnlyJavaObject.factory)
    }

    class EventLogger : DefaultLogger() {

        override fun log(level: Level, msg: String) {
            super.log(level, msg)
            LogUtils.d(TAG, msg)
        }

        override fun log(level: Level, msg: String, th: Throwable?) {
            super.log(level, msg, th)
            LogUtils.d(TAG, "$msg\n${th?.stackTraceToString()}")
        }

        companion object {
            private const val TAG = "[LiveEventBus]"
        }
    }

    companion object {
        init {
            if (BuildConfig.DEBUG) {
                System.setProperty("kotlinx.coroutines.debug", "on")
            }
        }
    }

}
