package io.legado.app.service

import java.net.URI
import kotlin.math.abs

/**
 * 服务悬浮胶囊的纯 JVM 策略逻辑。
 *
 * 不依赖 Android 类型，便于在宿主代码与单元测试间共享显隐、文案、URL 校验和几何计算规则。
 */
internal object ServiceFloatingCapsulePolicy {

    data class State(
        val featureEnabled: Boolean,
        val hasOverlayPermission: Boolean,
        val mcpRunning: Boolean,
        val autoTaskEnabled: Boolean,
        val readAloudRunning: Boolean = false,
        val audioPlayRunning: Boolean = false
    )

    data class Position(val x: Float, val y: Float)

    data class RatioPosition(val xRatio: Float, val yRatio: Float)

    /**
     * 只有用户启用了悬浮胶囊，且至少一个相关服务处于需要展示的状态时显示。
     * 定时任务以“总开关启用”为展示依据，即使当前没有任务正在执行也保持可见。
     */
    fun shouldShow(
        featureEnabled: Boolean,
        hasOverlayPermission: Boolean,
        mcpRunning: Boolean,
        autoTaskEnabled: Boolean,
        readAloudRunning: Boolean = false,
        audioPlayRunning: Boolean = false
    ): Boolean = featureEnabled && hasOverlayPermission &&
        (mcpRunning || autoTaskEnabled || readAloudRunning || audioPlayRunning)

    fun shouldShow(state: State): Boolean = shouldShow(
        featureEnabled = state.featureEnabled,
        hasOverlayPermission = state.hasOverlayPermission,
        mcpRunning = state.mcpRunning,
        autoTaskEnabled = state.autoTaskEnabled,
        readAloudRunning = state.readAloudRunning,
        audioPlayRunning = state.audioPlayRunning
    )

    /** 只允许带 host、且无用户信息的 http/https 绝对地址进入剪贴板。 */
    fun isCopyableMcpUrl(url: String?): Boolean {
        val text = url?.trim().orEmpty()
        if (text.isEmpty()) return false
        val uri = try {
            URI(text)
        } catch (_: Exception) {
            return false
        }
        if (!uri.isAbsolute || uri.host.isNullOrBlank() || uri.userInfo != null) return false
        if (!uri.scheme.equals("http", ignoreCase = true) && !uri.scheme.equals("https", ignoreCase = true)) {
            return false
        }
        if (uri.port < -1 || uri.port > 65535) return false
        return true
    }

    /**
     * 生成胶囊单行摘要。MCP 未运行时不展示端口；定时任务关闭时不展示运行/唤醒信息。
     */
    fun formatCapsuleLabel(
        mcpRunning: Boolean,
        mcpPort: Int?,
        autoTaskEnabled: Boolean,
        autoTaskRunning: Boolean,
        nextWakeTimeText: String?,
        readAloudRunning: Boolean = false,
        readAloudPlaying: Boolean = false,
        audioPlayRunning: Boolean = false,
        audioPlayPlaying: Boolean = false
    ): String {
        val parts = ArrayList<String>(4)
        if (readAloudRunning) {
            parts += if (readAloudPlaying) "▶ 朗读" else "⏸ 朗读"
        }
        if (audioPlayRunning) {
            parts += if (audioPlayPlaying) "▶ 听书" else "⏸ 听书"
        }
        if (mcpRunning) {
            val port = mcpPort?.takeIf { it in 1..65535 }
            parts += if (port == null) "MCP 运行中" else "MCP :$port"
        }
        if (autoTaskEnabled) {
            val wake = nextWakeTimeText?.trim().orEmpty()
            parts += when {
                autoTaskRunning -> "自动任务运行中"
                wake.isNotEmpty() -> "自动任务 $wake"
                else -> "自动任务已启用"
            }
        }
        return when (parts.size) {
            0 -> ""
            1 -> parts.first()
            2 -> parts.joinToString(" · ")
            else -> "${parts.first()} +${parts.size - 1}"
        }
    }

    fun formatCountdownLabel(timeMinute: Int, chapterToStop: Int): String? = when {
        timeMinute > 0 -> "${timeMinute}分钟后停"
        chapterToStop > 0 -> "剩${chapterToStop}章后停"
        else -> null
    }

    fun formatMediaSubtitle(
        bookName: String?,
        chapterTitle: String?,
        timerText: String?
    ): String {
        fun compact(text: String?, maxLength: Int): String? {
            val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (value.length <= maxLength) value else value.take(maxLength - 1) + "…"
        }

        val book = compact(bookName, 18)
        val chapter = compact(chapterTitle, 22)
        val timer = compact(timerText, 12)
        return listOfNotNull(book, chapter, timer).joinToString(" · ")
    }

    /**
     * 将左上角坐标限制在安全区内，使胶囊完整可见。
     * 当安全区比胶囊更窄/更矮时，将该轴固定到安全区起点作为确定性的窄屏兜底。
     */
    fun clampPosition(
        x: Float,
        y: Float,
        capsuleWidth: Float,
        capsuleHeight: Float,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float
    ): Position {
        val minX = safeLeft.coerceAtMost(safeRight)
        val minY = safeTop.coerceAtMost(safeBottom)
        val maxX = (safeRight - capsuleWidth.coerceAtLeast(0f)).coerceAtLeast(minX)
        val maxY = (safeBottom - capsuleHeight.coerceAtLeast(0f)).coerceAtLeast(minY)
        return Position(x.coerceIn(minX, maxX), y.coerceIn(minY, maxY))
    }

    /** 将位置吸附到最近的水平边缘，同时保持 Y 在安全区内。 */
    fun dockToEdge(
        x: Float,
        y: Float,
        capsuleWidth: Float,
        capsuleHeight: Float,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float
    ): Position {
        val clamped = clampPosition(
            x, y, capsuleWidth, capsuleHeight,
            safeLeft, safeTop, safeRight, safeBottom
        )
        val minX = safeLeft.coerceAtMost(safeRight)
        val maxX = (safeRight - capsuleWidth.coerceAtLeast(0f)).coerceAtLeast(minX)
        val dockX = if (abs(clamped.x - minX) <= abs(maxX - clamped.x)) minX else maxX
        return Position(dockX, clamped.y)
    }

    /**
     * 由 0..1 比例恢复左上角位置；比例会裁剪到合法范围，因此可跨旋转/尺寸变化稳定恢复。
     */
    fun positionFromRatio(
        xRatio: Float,
        yRatio: Float,
        capsuleWidth: Float,
        capsuleHeight: Float,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float
    ): Position {
        val minX = safeLeft.coerceAtMost(safeRight)
        val minY = safeTop.coerceAtMost(safeBottom)
        val spanX = (safeRight - capsuleWidth.coerceAtLeast(0f) - minX).coerceAtLeast(0f)
        val spanY = (safeBottom - capsuleHeight.coerceAtLeast(0f) - minY).coerceAtLeast(0f)
        return Position(
            minX + spanX * xRatio.coerceIn(0f, 1f),
            minY + spanY * yRatio.coerceIn(0f, 1f)
        )
    }

    /** 将当前位置转换成安全区可移动范围内的 0..1 比例。 */
    fun ratioFromPosition(
        x: Float,
        y: Float,
        capsuleWidth: Float,
        capsuleHeight: Float,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float
    ): RatioPosition {
        val p = clampPosition(
            x, y, capsuleWidth, capsuleHeight,
            safeLeft, safeTop, safeRight, safeBottom
        )
        val minX = safeLeft.coerceAtMost(safeRight)
        val minY = safeTop.coerceAtMost(safeBottom)
        val spanX = (safeRight - capsuleWidth.coerceAtLeast(0f) - minX).coerceAtLeast(0f)
        val spanY = (safeBottom - capsuleHeight.coerceAtLeast(0f) - minY).coerceAtLeast(0f)
        return RatioPosition(
            if (spanX == 0f) 0f else ((p.x - minX) / spanX).coerceIn(0f, 1f),
            if (spanY == 0f) 0f else ((p.y - minY) / spanY).coerceIn(0f, 1f)
        )
    }

    /** 位移在系统 touchSlop 方形阈值内视为点击；等于阈值仍算点击。 */
    fun isClick(dx: Float, dy: Float, touchSlop: Float): Boolean {
        val slop = touchSlop.coerceAtLeast(0f)
        return abs(dx) <= slop && abs(dy) <= slop
    }
}
