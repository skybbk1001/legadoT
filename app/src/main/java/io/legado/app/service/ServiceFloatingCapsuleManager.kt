package io.legado.app.service

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.ThemeConfig
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.model.AudioPlay
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.ui.autoTask.AutoTaskActivity
import io.legado.app.ui.book.audio.AudioPlayActivity
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.isWebLoginProcess
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.sendToClip
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.navigationBarHeight
import io.legado.app.utils.statusBarHeight
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 可见服务悬浮胶囊。
 *
 * WindowManager 的 add/update/remove 一律经主线程 Handler 调用；本类只保有一份挂载状态，
 * 重复 sync/show/remove 均幂等。Token 仅在用户点击“复制 Token”时读取并写入剪贴板，
 * 不进入 View 文案、成员字段或日志。
 */
internal object ServiceFloatingCapsuleManager {

    private const val PREF_EDGE = "serviceFloatingCapsuleEdge"
    private const val PREF_Y_RATIO = "serviceFloatingCapsuleYRatio"
    private const val EDGE_LEFT = "left"
    private const val EDGE_RIGHT = "right"
    private const val STATUS_REFRESH_EXPANDED_MS = 5_000L
    private const val STATUS_REFRESH_COLLAPSED_MS = 30_000L
    private const val LOG_TAG = "FloatingCapsule"

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var mounted = false

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null
    private var rootView: LinearLayout? = null
    private var capsuleRow: LinearLayout? = null
    private var statusDot: TextView? = null
    private var summaryText: TextView? = null
    private var panelView: LinearLayout? = null
    private var panelScrollView: MaxHeightScrollView? = null
    private var readAloudSection: LinearLayout? = null
    private var readAloudStatusText: TextView? = null
    private var readAloudPauseButton: Button? = null
    private var audioPlaySection: LinearLayout? = null
    private var audioPlayStatusText: TextView? = null
    private var audioPlayPauseButton: Button? = null
    private var mcpSection: LinearLayout? = null
    private var mcpStatusText: TextView? = null
    private var copyMcpAddressButton: Button? = null
    private var startMcpButton: Button? = null
    private var stopMcpButton: Button? = null
    private var autoTaskSection: LinearLayout? = null
    private var autoTaskStatusText: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var expanded = false
    private var mountedDarkTheme: Boolean? = null

    private val statusRefresh = object : Runnable {
        override fun run() {
            val context = appContext ?: return
            if (!mounted) return
            if (!Settings.canDrawOverlays(context)) {
                removeOnMain("overlay_permission_revoked")
                return
            }
            refreshUi(context)
            mainHandler.postDelayed(this, periodicRefreshDelay())
        }
    }

    /**
     * 根据设置、权限和服务状态同步悬浮胶囊。可从任意线程调用。
     */
    fun sync(context: Context) {
        val app = context.applicationContext
        if (app.isWebLoginProcess()) return
        mainHandler.post {
            syncOnMain(app)
        }
    }

    /**
     * 处理旋转/尺寸变化与深浅色切换。可从任意线程调用。
     */
    fun onConfigurationChanged(context: Context) {
        val app = context.applicationContext
        if (app.isWebLoginProcess()) return
        mainHandler.post {
            appContext = app
            if (!mounted) {
                syncOnMain(app)
                return@post
            }

            val darkTheme = ThemeConfig.isDarkTheme()
            if (mountedDarkTheme != darkTheme) {
                val wasExpanded = expanded
                removeOnMain("theme_changed")
                syncOnMain(app)
                if (wasExpanded && mounted) setExpanded(true)
                return@post
            }

            if (expanded) {
                clampCurrentPosition(app)
            } else {
                restoreDockedPosition(app)
            }
            refreshUi(app)
        }
    }

    /** 显式请求显示；最终仍由 Policy 决定当前是否应展示。 */
    fun show(context: Context) = sync(context)

    /** 幂等移除。可从任意线程调用。 */
    fun remove() {
        mainHandler.post { removeOnMain("requested") }
    }

    fun isShowing(): Boolean = mounted

    fun isShowing(context: Context): Boolean {
        if (context.applicationContext.isWebLoginProcess()) return false
        return mounted
    }

    private fun syncOnMain(context: Context) {
        check(Looper.myLooper() == Looper.getMainLooper())
        appContext = context

        val permission = Settings.canDrawOverlays(context)
        val shouldShow = ServiceFloatingCapsulePolicy.shouldShow(
            featureEnabled = context.getPrefBoolean(PreferKey.serviceFloatingCapsule),
            hasOverlayPermission = permission,
            mcpRunning = McpService.isRun,
            autoTaskEnabled = context.getPrefBoolean(PreferKey.autoTaskService),
            readAloudRunning = BaseReadAloudService.isRun,
            audioPlayRunning = AudioPlayService.isRun,
        )

        if (!permission) {
            removeOnMain("overlay_permission_missing")
            return
        }
        if (!shouldShow) {
            removeOnMain("policy_hidden")
            return
        }
        if (mounted) {
            clampCurrentPosition(context)
            refreshUi(context)
            return
        }
        mountOnMain(context)
    }

    private fun mountOnMain(context: Context) {
        if (mounted) return
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val root = buildRoot(context)
        val params = createLayoutParams(context)

        windowManager = manager
        rootView = root
        layoutParams = params

        safeWindowOperation("add") {
            manager.addView(root, params)
            mounted = true
            mountedDarkTheme = ThemeConfig.isDarkTheme()
            postEvent(EventBus.SERVICE_FLOATING_CAPSULE, true)
        }
        if (!mounted) {
            clearReferences()
            return
        }

        root.post {
            if (!mounted) return@post
            restoreDockedPosition(context)
            refreshUi(context)
        }
        mainHandler.removeCallbacks(statusRefresh)
        mainHandler.post(statusRefresh)
    }

    private fun removeOnMain(reason: String) {
        check(Looper.myLooper() == Looper.getMainLooper())
        mainHandler.removeCallbacks(statusRefresh)
        if (!mounted) {
            clearReferences()
            return
        }
        val manager = windowManager
        val root = rootView
        // 先翻转状态，确保异常或重入也不会留下“逻辑上仍挂载”的重复状态。
        mounted = false
        mountedDarkTheme = null
        postEvent(EventBus.SERVICE_FLOATING_CAPSULE, false)
        if (manager != null && root != null) {
            safeWindowOperation("remove:$reason") {
                manager.removeView(root)
            }
        }
        clearReferences()
    }

    private fun clearReferences() {
        windowManager = null
        rootView = null
        capsuleRow = null
        statusDot = null
        summaryText = null
        panelView = null
        panelScrollView = null
        readAloudSection = null
        readAloudStatusText = null
        readAloudPauseButton = null
        audioPlaySection = null
        audioPlayStatusText = null
        audioPlayPauseButton = null
        mcpSection = null
        mcpStatusText = null
        copyMcpAddressButton = null
        startMcpButton = null
        stopMcpButton = null
        autoTaskSection = null
        autoTaskStatusText = null
        layoutParams = null
        expanded = false
    }

    private fun buildRoot(context: Context): LinearLayout {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).roundToInt()
        val surfaceColor = ThemeStore.backgroundColor(context)
        val onSurfaceColor = readableForeground(surfaceColor)

        val background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(surfaceColor)
            setStroke(
                dp(1),
                Color.argb(
                    90,
                    Color.red(onSurfaceColor),
                    Color.green(onSurfaceColor),
                    Color.blue(onSurfaceColor),
                ),
            )
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0.94f
            this.background = background
            elevation = dp(8).toFloat()
            minimumHeight = dp(44)
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && expanded) {
                    setExpanded(false)
                    true
                } else {
                    false
                }
            }
        }

        val dot = TextView(context).apply {
            text = "●"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(76, 217, 100))
            minWidth = dp(36)
            minHeight = dp(44)
        }
        statusDot = dot

        val label = TextView(context).apply {
            textSize = 14f
            setTextColor(onSurfaceColor)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            setPadding(dp(2), 0, dp(14), 0)
            minHeight = dp(44)
        }
        summaryText = label

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            addView(dot, LinearLayout.LayoutParams(dp(36), dp(44)))
            addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        }
        capsuleRow = row
        root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))

        val panel = buildExpandedPanel(context)
        panel.visibility = View.GONE
        panelView = panel
        root.addView(panel, LinearLayout.LayoutParams(dp(244), ViewGroup.LayoutParams.WRAP_CONTENT))

        installTouchHandler(context, row)
        return root
    }

    private fun buildExpandedPanel(context: Context): LinearLayout {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).roundToInt()
        val surfaceColor = ThemeStore.backgroundColor(context)
        val onSurfaceColor = readableForeground(surfaceColor)
        val buttonColor = ThemeStore.primaryColor(context)
        val buttonTextColor = readableForeground(buttonColor)

        fun statusText(): TextView = TextView(context).apply {
            textSize = 13f
            setTextColor(onSurfaceColor)
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }

        fun action(text: String, onClick: () -> Unit): Button = Button(context).apply {
            this.text = text
            textSize = 12f
            isAllCaps = false
            minHeight = dp(40)
            backgroundTintList = ColorStateList.valueOf(buttonColor)
            setTextColor(buttonTextColor)
            setOnClickListener { onClick() }
        }

        fun actionRow(vararg buttons: Button) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), 0, dp(8), dp(6))
            buttons.forEach { button ->
                addView(button, LinearLayout.LayoutParams(0, dp(40), 1f))
            }
        }

        fun section(vararg children: View) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            children.forEach { addView(it) }
        }

        val readStatus = statusText()
        readAloudStatusText = readStatus
        val readPause = action(context.getString(R.string.service_floating_capsule_pause)) {
            if (BaseReadAloudService.pause) ReadAloud.resume(context) else ReadAloud.pause(context)
            scheduleRefresh()
        }
        readAloudPauseButton = readPause
        val readSection = section(
            readStatus,
            actionRow(
                readPause,
                action(context.getString(R.string.service_floating_capsule_previous_paragraph)) {
                    ReadAloud.prevParagraph(context)
                },
                action(context.getString(R.string.service_floating_capsule_next_paragraph)) {
                    ReadAloud.nextParagraph(context)
                },
            ),
            actionRow(
                action(context.getString(R.string.service_floating_capsule_back_to_reader)) {
                    runCatching {
                        context.startActivity(
                            Intent(context, ReadBookActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .putExtra("bookUrl", ReadBook.book?.bookUrl)
                        )
                    }
                },
                action(context.getString(R.string.service_floating_capsule_stop_read_aloud)) {
                    ReadAloud.stop(context)
                    scheduleRefresh()
                },
            ),
        )
        readAloudSection = readSection

        val audioStatus = statusText()
        audioPlayStatusText = audioStatus
        val audioPause = action(context.getString(R.string.service_floating_capsule_pause)) {
            if (AudioPlayService.pause) AudioPlay.resume(context) else AudioPlay.pause(context)
            scheduleRefresh()
        }
        audioPlayPauseButton = audioPause
        val audioSection = section(
            audioStatus,
            actionRow(
                audioPause,
                action(context.getString(R.string.service_floating_capsule_previous_chapter)) {
                    AudioPlay.prev()
                },
                action(context.getString(R.string.service_floating_capsule_next_chapter)) {
                    AudioPlay.next()
                },
            ),
            actionRow(
                action(context.getString(R.string.service_floating_capsule_back_to_audio)) {
                    runCatching {
                        context.startActivity(
                            Intent(context, AudioPlayActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .putExtra("bookUrl", AudioPlay.book?.bookUrl)
                        )
                    }
                },
                action(context.getString(R.string.service_floating_capsule_stop_audio)) {
                    AudioPlay.stop()
                    scheduleRefresh()
                },
            ),
        )
        audioPlaySection = audioSection

        val mcpStatus = statusText()
        mcpStatusText = mcpStatus
        val copyAddress = action(context.getString(R.string.service_floating_capsule_copy_address)) {
            copyMcpAddress(context)
        }
        copyMcpAddressButton = copyAddress
        val startMcp = action(context.getString(R.string.service_floating_capsule_start_mcp)) {
            context.putPrefBoolean(PreferKey.mcpService, true)
            McpService.start(context)
            scheduleRefresh()
        }
        startMcpButton = startMcp
        val stopMcp = action(context.getString(R.string.service_floating_capsule_stop_mcp)) {
            context.putPrefBoolean(PreferKey.mcpService, false)
            McpService.stop(context)
            scheduleRefresh()
        }
        stopMcpButton = stopMcp
        val mcp = section(
            mcpStatus,
            actionRow(
                copyAddress,
                action(context.getString(R.string.service_floating_capsule_copy_token)) {
                    // Token 只存在于这个同步调用的临时表达式中，不存成员、不显示、不日志。
                    context.sendToClip(McpService.ensureToken())
                },
            ),
            actionRow(startMcp, stopMcp),
        )
        mcpSection = mcp

        val autoStatus = statusText()
        autoTaskStatusText = autoStatus
        val auto = section(
            autoStatus,
            actionRow(
                action(context.getString(R.string.service_floating_capsule_task_manager)) {
                    context.startActivity(Intent(context, AutoTaskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                action(context.getString(R.string.service_floating_capsule_refresh)) {
                    if (context.getPrefBoolean(PreferKey.autoTaskService)) {
                        AutoTaskService.refresh(context)
                    } else {
                        context.toastOnUi(R.string.service_floating_capsule_task_off)
                    }
                    scheduleRefresh()
                },
            ),
        )
        autoTaskSection = auto

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val body = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(readSection)
                addView(audioSection)
                addView(mcp)
                addView(auto)
            }
            val scroll = MaxHeightScrollView(context).apply {
                isFillViewport = false
                addView(body, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ))
            }
            panelScrollView = scroll
            addView(scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            addView(actionRow(
                action(context.getString(R.string.service_floating_capsule_collapse)) { setExpanded(false) },
                action(context.getString(R.string.service_floating_capsule_close)) { closeByUser(context) },
            ))
        }
    }

    private fun installTouchHandler(context: Context, target: View) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0

        target.setOnTouchListener { _, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val root = rootView ?: return@setOnTouchListener true
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    val bounds = safeBounds(context)
                    val position = ServiceFloatingCapsulePolicy.clampPosition(
                        startX + dx,
                        startY + dy,
                        root.width.toFloat().coerceAtLeast(dp(context, 36).toFloat()),
                        root.height.toFloat().coerceAtLeast(dp(context, 36).toFloat()),
                        bounds.left,
                        bounds.top,
                        bounds.right,
                        bounds.bottom,
                    )
                    params.x = position.x.roundToInt()
                    params.y = position.y.roundToInt()
                    updateLayoutOnMain()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (event.actionMasked == MotionEvent.ACTION_UP && ServiceFloatingCapsulePolicy.isClick(dx, dy, slop)) {
                        setExpanded(!expanded)
                    } else {
                        dockAndPersist(context)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun setExpanded(value: Boolean) {
        if (!mounted || expanded == value) return
        expanded = value
        panelView?.visibility = if (value) View.VISIBLE else View.GONE
        layoutParams?.let { params ->
            params.flags = if (value) {
                params.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            } else {
                params.flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
            }
            updateLayoutOnMain()
        }
        mainHandler.removeCallbacks(statusRefresh)
        mainHandler.postDelayed(statusRefresh, periodicRefreshDelay())
        rootView?.post {
            val context = appContext ?: return@post
            clampCurrentPosition(context)
            refreshUi(context)
        }
    }

    private fun restoreDockedPosition(context: Context) {
        val root = rootView ?: return
        val params = layoutParams ?: return
        val bounds = safeBounds(context)
        val prefs = context.defaultSharedPreferences
        val edge = prefs.getString(PREF_EDGE, EDGE_RIGHT) ?: EDGE_RIGHT
        val yRatio = prefs.getFloat(PREF_Y_RATIO, 0.28f).coerceIn(0f, 1f)
        val position = ServiceFloatingCapsulePolicy.positionFromRatio(
            if (edge == EDGE_LEFT) 0f else 1f,
            yRatio,
            root.width.toFloat().coerceAtLeast(dp(context, 36).toFloat()),
            root.height.toFloat().coerceAtLeast(dp(context, 36).toFloat()),
            bounds.left,
            bounds.top,
            bounds.right,
            bounds.bottom,
        )
        params.x = position.x.roundToInt()
        params.y = position.y.roundToInt()
        updateLayoutOnMain()
    }

    private fun clampCurrentPosition(context: Context) {
        val root = rootView ?: return
        val params = layoutParams ?: return
        val bounds = safeBounds(context)
        val position = ServiceFloatingCapsulePolicy.clampPosition(
            params.x.toFloat(),
            params.y.toFloat(),
            root.width.toFloat().coerceAtLeast(dp(context, 36).toFloat()),
            root.height.toFloat().coerceAtLeast(dp(context, 36).toFloat()),
            bounds.left,
            bounds.top,
            bounds.right,
            bounds.bottom,
        )
        params.x = position.x.roundToInt()
        params.y = position.y.roundToInt()
        updateLayoutOnMain()
    }

    private fun dockAndPersist(context: Context) {
        val root = rootView ?: return
        val params = layoutParams ?: return
        val bounds = safeBounds(context)
        val width = root.width.toFloat().coerceAtLeast(dp(context, 36).toFloat())
        val height = root.height.toFloat().coerceAtLeast(dp(context, 36).toFloat())
        val docked = ServiceFloatingCapsulePolicy.dockToEdge(
            params.x.toFloat(), params.y.toFloat(), width, height,
            bounds.left, bounds.top, bounds.right, bounds.bottom,
        )
        params.x = docked.x.roundToInt()
        params.y = docked.y.roundToInt()
        updateLayoutOnMain()

        val ratio = ServiceFloatingCapsulePolicy.ratioFromPosition(
            docked.x, docked.y, width, height,
            bounds.left, bounds.top, bounds.right, bounds.bottom,
        )
        context.defaultSharedPreferences.edit()
            .putString(PREF_EDGE, if (ratio.xRatio <= 0.5f) EDGE_LEFT else EDGE_RIGHT)
            .putFloat(PREF_Y_RATIO, ratio.yRatio)
            .apply()
    }

    private fun refreshUi(context: Context) {
        if (!mounted) return
        if (!Settings.canDrawOverlays(context)) {
            removeOnMain("overlay_permission_revoked")
            return
        }

        val mcpRunning = McpService.isRun
        val autoEnabled = context.getPrefBoolean(PreferKey.autoTaskService)
        val autoRunning = AutoTaskService.isRun
        val readAloudRunning = BaseReadAloudService.isRun
        val readAloudPlaying = readAloudRunning && !BaseReadAloudService.pause
        val audioPlayRunning = AudioPlayService.isRun
        val audioPlayPlaying = audioPlayRunning && !AudioPlayService.pause
        val mediaActive = readAloudRunning || audioPlayRunning
        val nextWake = AutoTaskScheduler.nextPlannedWakeAt(context)
        val nextWakeText = nextWake?.let {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))
        }
        val port = if (mcpRunning) context.getPrefInt(PreferKey.mcpPort, 1236) else null
        val label = ServiceFloatingCapsulePolicy.formatCapsuleLabel(
            mcpRunning = mcpRunning,
            mcpPort = port,
            autoTaskEnabled = autoEnabled,
            autoTaskRunning = autoRunning,
            nextWakeTimeText = nextWakeText,
            readAloudRunning = readAloudRunning,
            readAloudPlaying = readAloudPlaying,
            audioPlayRunning = audioPlayRunning,
            audioPlayPlaying = audioPlayPlaying,
        ).ifBlank { "服务" }

        summaryText?.text = if (expanded) context.getString(R.string.service_floating_capsule_status) else label
        statusDot?.setTextColor(
            when {
                mcpRunning || autoRunning || readAloudPlaying || audioPlayPlaying -> Color.rgb(76, 217, 100)
                autoEnabled || readAloudRunning || audioPlayRunning -> Color.rgb(255, 184, 0)
                else -> Color.LTGRAY
            }
        )
        readAloudSection?.visibility = if (readAloudRunning) View.VISIBLE else View.GONE
        audioPlaySection?.visibility = if (audioPlayRunning) View.VISIBLE else View.GONE
        mcpSection?.visibility = if (mcpRunning || !mediaActive) View.VISIBLE else View.GONE
        autoTaskSection?.visibility = if (autoEnabled || !mediaActive) View.VISIBLE else View.GONE

        readAloudPauseButton?.text = context.getString(
            if (BaseReadAloudService.pause) R.string.service_floating_capsule_resume
            else R.string.service_floating_capsule_pause
        )
        readAloudStatusText?.text = mediaStatusText(
            context = context,
            statusRes = if (BaseReadAloudService.pause) {
                R.string.service_floating_capsule_read_aloud_paused
            } else {
                R.string.service_floating_capsule_read_aloud_playing
            },
            bookName = ReadBook.book?.name,
            chapterTitle = ReadBook.curTextChapter?.title,
            timeMinute = BaseReadAloudService.timeMinute,
            chapterToStop = BaseReadAloudService.chapterToStop,
        )
        audioPlayPauseButton?.text = context.getString(
            if (AudioPlayService.pause) R.string.service_floating_capsule_resume
            else R.string.service_floating_capsule_pause
        )
        audioPlayStatusText?.text = mediaStatusText(
            context = context,
            statusRes = if (AudioPlayService.pause) {
                R.string.service_floating_capsule_audio_paused
            } else {
                R.string.service_floating_capsule_audio_playing
            },
            bookName = AudioPlay.book?.name,
            chapterTitle = AudioPlay.durChapter?.title,
            timeMinute = AudioPlayService.timeMinute,
            chapterToStop = AudioPlayService.chapterToStop,
        )
        mcpStatusText?.text = if (mcpRunning) {
            val address = McpService.hostAddress.takeIf(ServiceFloatingCapsulePolicy::isCopyableMcpUrl)
            if (address != null) context.getString(R.string.service_floating_capsule_mcp_running_url, address)
            else context.getString(R.string.service_floating_capsule_mcp_running)
        } else {
            context.getString(R.string.service_floating_capsule_mcp_stopped)
        }
        val copyAddressEnabled = ServiceFloatingCapsulePolicy.isCopyableMcpUrl(McpService.hostAddress)
        copyMcpAddressButton?.apply {
            isEnabled = copyAddressEnabled
            alpha = if (copyAddressEnabled) 1f else 0.45f
        }
        startMcpButton?.apply {
            isEnabled = !mcpRunning
            alpha = if (!mcpRunning) 1f else 0.45f
        }
        stopMcpButton?.apply {
            isEnabled = mcpRunning
            alpha = if (mcpRunning) 1f else 0.45f
        }
        autoTaskStatusText?.text = when {
            !autoEnabled -> context.getString(R.string.service_floating_capsule_task_off)
            autoRunning -> context.getString(R.string.service_floating_capsule_task_running)
            nextWakeText != null -> context.getString(R.string.service_floating_capsule_task_next, nextWakeText)
            else -> context.getString(R.string.service_floating_capsule_task_enabled)
        }
        panelScrollView?.maxHeight = ((safeBounds(context).bottom - safeBounds(context).top) * 0.68f)
            .roundToInt()
            .coerceAtLeast(dp(context, 120))
        rootView?.post {
            if (mounted && expanded) clampCurrentPosition(context)
        }
    }

    private fun mediaStatusText(
        context: Context,
        statusRes: Int,
        bookName: String?,
        chapterTitle: String?,
        timeMinute: Int,
        chapterToStop: Int,
    ): String {
        val timerText = when {
            timeMinute > 0 -> context.getString(R.string.service_floating_capsule_timer_minutes, timeMinute)
            chapterToStop > 0 -> context.getString(R.string.service_floating_capsule_timer_chapters, chapterToStop)
            else -> null
        }
        val subtitle = ServiceFloatingCapsulePolicy.formatMediaSubtitle(bookName, chapterTitle, timerText)
        val status = context.getString(statusRes)
        return if (subtitle.isBlank()) status else "$status\n$subtitle"
    }

    private fun copyMcpAddress(context: Context) {
        val address = McpService.hostAddress
        if (ServiceFloatingCapsulePolicy.isCopyableMcpUrl(address)) {
            context.sendToClip(address)
        }
    }

    private fun closeByUser(context: Context) {
        context.putPrefBoolean(PreferKey.serviceFloatingCapsule, false)
        removeOnMain("user_closed")
    }

    private fun scheduleRefresh() {
        mainHandler.removeCallbacks(statusRefresh)
        mainHandler.postDelayed(statusRefresh, 250L)
    }

    private fun periodicRefreshDelay(): Long =
        if (expanded) STATUS_REFRESH_EXPANDED_MS else STATUS_REFRESH_COLLAPSED_MS

    private fun updateLayoutOnMain() {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!mounted) return
        val manager = windowManager ?: return
        val root = rootView ?: return
        val params = layoutParams ?: return
        if (!safeWindowOperation("update") {
            manager.updateViewLayout(root, params)
        }) removeOnMain("update_failed")
    }

    private fun createLayoutParams(context: Context): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = dp(context, 96)
        }
    }

    private data class SafeBounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private fun safeBounds(context: Context): SafeBounds {
        val metrics = context.resources.displayMetrics
        val margin = dp(context, 8).toFloat()
        val statusInset = context.statusBarHeight.toFloat().coerceAtLeast(0f)
        val navigationInset = context.navigationBarHeight.toFloat().coerceAtLeast(0f)
        return SafeBounds(
            left = margin,
            top = statusInset + margin,
            right = (metrics.widthPixels - margin).coerceAtLeast(margin),
            bottom = (metrics.heightPixels - navigationInset - margin)
                .coerceAtLeast(statusInset + margin),
        )
    }

    private fun safeWindowOperation(action: String, block: () -> Unit): Boolean {
        try {
            block()
            return true
        } catch (error: WindowManager.BadTokenException) {
            logWindowFailure(action, error)
        } catch (error: SecurityException) {
            logWindowFailure(action, error)
        } catch (error: IllegalArgumentException) {
            logWindowFailure(action, error)
        } catch (error: IllegalStateException) {
            logWindowFailure(action, error)
        }
        return false
    }

    private fun logWindowFailure(action: String, error: RuntimeException) {
        // 不记录地址、Token、参数或异常 message，避免把潜在敏感内容带入日志。
        AppLog.put(
            "service floating capsule window $action failed (${error.javaClass.simpleName})",
            tag = LOG_TAG,
            error = true,
        )
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    private fun readableForeground(backgroundColor: Int): Int =
        if (Color.luminance(backgroundColor) > 0.5) Color.BLACK else Color.WHITE

    private class MaxHeightScrollView(context: Context) : ScrollView(context) {
        var maxHeight: Int = Int.MAX_VALUE
            set(value) {
                field = value.coerceAtLeast(0)
                requestLayout()
            }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val limitedHeightSpec = if (maxHeight == Int.MAX_VALUE) {
                heightMeasureSpec
            } else {
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST)
            }
            super.onMeasure(widthMeasureSpec, limitedHeightSpec)
        }
    }
}
