package io.legado.app.ui.book.read

import android.graphics.Color
import androidx.annotation.ColorInt
import com.google.android.material.color.utilities.Hct
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.lib.theme.AppColorScheme
import io.legado.app.lib.theme.AppSchemeColors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 段评弹窗运行时配色。
 * 所有成员均直接派生自当前主题 / 阅读背景色 / 墨水屏模式，不依赖静态 values-night/ 资源，
 * 以便 API < 30、自定义暗色主题及开启「阅读栏跟随页面风格」时都能同步切换。
 */
@Suppress("RestrictedApi")
data class ReviewDialogPalette(
    @param:ColorInt val background: Int,
    @param:ColorInt val toolbarBackground: Int,
    @param:ColorInt val stroke: Int,
    @param:ColorInt val handle: Int,
    @param:ColorInt val sortTrack: Int,
    @param:ColorInt val sortThumb: Int,
    @param:ColorInt val badgeBackground: Int,
    @param:ColorInt val primaryText: Int,
    @param:ColorInt val contentText: Int,
    @param:ColorInt val secondaryText: Int,
    @param:ColorInt val accent: Int,
    val isDark: Boolean,
) {

    companion object {

        private const val BLACK = 0xFF000000.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val EINK_CONTAINER = 0xFFEBEBEB.toInt()
        private const val EINK_SECONDARY = 0xFF424242.toInt()
        private const val DAY_FALLBACK_TEXT = 0xFF1C1B1F.toInt()
        private const val NIGHT_FALLBACK_TEXT = 0xFFE6E1E5.toInt()

        fun current(): ReviewDialogPalette {
            val scheme = AppColorScheme.current
            val durConfig = ReadBookConfig.durConfig
            val followPage = AppConfig.readBarStyleFollowPage && durConfig.curBgType() == 0
            val pageBg = if (followPage) {
                runCatching { Color.parseColor(durConfig.curBgStr()) }.getOrNull()
            } else {
                null
            }
            val pageText = if (followPage) durConfig.curTextColor() else null
            return resolve(
                scheme = scheme,
                isNightTheme = AppConfig.isNightTheme,
                isEInkMode = AppConfig.isEInkMode,
                followPage = followPage,
                pageBackground = pageBg,
                pageTextColor = pageText,
                accentColor = scheme.primary,
            )
        }

        fun resolve(
            scheme: AppSchemeColors,
            isNightTheme: Boolean,
            isEInkMode: Boolean,
            followPage: Boolean = false,
            @ColorInt pageBackground: Int? = null,
            @ColorInt pageTextColor: Int? = null,
            @ColorInt accentColor: Int = scheme.primary,
        ): ReviewDialogPalette {
            if (isEInkMode) {
                return ReviewDialogPalette(
                    background = WHITE,
                    toolbarBackground = WHITE,
                    stroke = BLACK,
                    handle = BLACK,
                    sortTrack = EINK_CONTAINER,
                    sortThumb = WHITE,
                    badgeBackground = EINK_CONTAINER,
                    primaryText = BLACK,
                    contentText = BLACK,
                    secondaryText = EINK_SECONDARY,
                    accent = BLACK,
                    isDark = false,
                )
            }

            if (followPage && pageBackground != null) {
                val bg = stripAlpha(pageBackground)
                val dark = relativeLuminance(bg) < 0.5
                val toolbarBg = bg.shiftTone(if (dark) 5.0 else -3.0)
                val track = bg.shiftTone(if (dark) 12.0 else -7.0)
                val thumb = when {
                    dark -> bg.shiftTone(22.0)
                    Hct.fromInt(bg).tone >= 96.0 -> WHITE
                    else -> bg.shiftTone(6.0)
                }
                val candidatePrimary = pageTextColor?.let(::stripAlpha)
                val primary = if (candidatePrimary != null && contrastRatio(candidatePrimary, bg) >= 4.5) {
                    candidatePrimary
                } else {
                    if (dark) NIGHT_FALLBACK_TEXT else DAY_FALLBACK_TEXT
                }
                val resolvedAccent = if (contrastRatio(stripAlpha(accentColor), bg) >= 3.0) {
                    stripAlpha(accentColor)
                } else {
                    primary
                }
                return ReviewDialogPalette(
                    background = bg,
                    toolbarBackground = toolbarBg,
                    stroke = withAlpha(primary, if (dark) 0.18f else 0.12f),
                    handle = withAlpha(primary, if (dark) 0.32f else 0.24f),
                    sortTrack = track,
                    sortThumb = thumb,
                    badgeBackground = withAlpha(primary, if (dark) 0.14f else 0.08f),
                    primaryText = primary,
                    contentText = withAlpha(primary, if (dark) 0.92f else 0.88f),
                    secondaryText = withAlpha(primary, if (dark) 0.70f else 0.60f),
                    accent = resolvedAccent,
                    isDark = dark,
                )
            }

            val dark = isNightTheme || relativeLuminance(scheme.background) < 0.5
            return ReviewDialogPalette(
                background = scheme.background,
                toolbarBackground = scheme.surfaceContainer,
                stroke = withAlpha(scheme.onSurface, if (dark) 0.18f else 0.10f),
                handle = withAlpha(scheme.onSurface, if (dark) 0.30f else 0.22f),
                sortTrack = scheme.surfaceContainerHigh,
                sortThumb = if (dark) scheme.surfaceContainerHighest else scheme.surfaceContainerLowest,
                badgeBackground = withAlpha(scheme.onSurface, if (dark) 0.14f else 0.08f),
                primaryText = scheme.onSurface,
                contentText = withAlpha(scheme.onSurface, if (dark) 0.92f else 0.88f),
                secondaryText = scheme.onSurfaceVariant,
                accent = accentColor,
                isDark = dark,
            )
        }

        internal fun stripAlpha(@ColorInt color: Int): Int = (-0x1000000) or color

        internal fun withAlpha(@ColorInt baseColor: Int, alpha: Float): Int {
            val a = min(255, max(0, (alpha * 255f).roundToInt())) shl 24
            return a or (0x00FFFFFF and baseColor)
        }

        internal fun relativeLuminance(@ColorInt color: Int): Double {
            fun channel(value: Int): Double {
                val normalized = value / 255.0
                return if (normalized <= 0.03928) {
                    normalized / 12.92
                } else {
                    ((normalized + 0.055) / 1.055).pow(2.4)
                }
            }
            return 0.2126 * channel(color shr 16 and 0xFF) +
                    0.7152 * channel(color shr 8 and 0xFF) +
                    0.0722 * channel(color and 0xFF)
        }

        internal fun contrastRatio(@ColorInt foreground: Int, @ColorInt background: Int): Double {
            val l1 = relativeLuminance(foreground)
            val l2 = relativeLuminance(background)
            return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
        }

        private fun Int.shiftTone(delta: Double): Int {
            val hct = Hct.fromInt(this)
            return Hct.from(hct.hue, hct.chroma, (hct.tone + delta).coerceIn(0.0, 100.0)).toInt()
        }
    }
}
