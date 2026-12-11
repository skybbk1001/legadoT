package io.legado.app.ui.book.read

import io.legado.app.lib.theme.AppColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewDialogPaletteTest {

    @Test
    fun `day theme uses light surfaces and dark readable text`() {
        val scheme = AppColorScheme.buildScheme(
            seed = 0xFF3D7EFF.toInt(),
            isDark = false,
            surfaceAnchor = 0xFFFAFAFA.toInt(),
            isEInk = false,
        )
        val palette = ReviewDialogPalette.resolve(
            scheme = scheme,
            isNightTheme = false,
            isEInkMode = false,
        )

        assertFalse(palette.isDark)
        assertTrue(ReviewDialogPalette.relativeLuminance(palette.background) > 0.5)
        assertTrue(ReviewDialogPalette.contrastRatio(palette.primaryText, palette.background) >= 4.5)
        assertTrue(ReviewDialogPalette.contrastRatio(palette.contentText, palette.background) >= 4.5)
    }

    @Test
    fun `night theme switches to dark surfaces and light text`() {
        val dayScheme = AppColorScheme.buildScheme(
            seed = 0xFF3D7EFF.toInt(),
            isDark = false,
            surfaceAnchor = 0xFFFAFAFA.toInt(),
            isEInk = false,
        )
        val dayPalette = ReviewDialogPalette.resolve(
            scheme = dayScheme,
            isNightTheme = false,
            isEInkMode = false,
        )

        val nightScheme = AppColorScheme.buildScheme(
            seed = 0xFF5E9BFF.toInt(),
            isDark = true,
            surfaceAnchor = 0xFF121212.toInt(),
            isEInk = false,
        )
        val nightPalette = ReviewDialogPalette.resolve(
            scheme = nightScheme,
            isNightTheme = true,
            isEInkMode = false,
        )

        assertTrue(nightPalette.isDark)
        assertTrue(ReviewDialogPalette.relativeLuminance(nightPalette.background) < 0.2)
        assertTrue(ReviewDialogPalette.relativeLuminance(nightPalette.toolbarBackground) < 0.25)
        assertTrue(
            ReviewDialogPalette.relativeLuminance(nightPalette.background) <
                ReviewDialogPalette.relativeLuminance(dayPalette.background)
        )
        assertNotEquals(nightPalette.sortTrack, nightPalette.sortThumb)
        assertTrue(ReviewDialogPalette.contrastRatio(nightPalette.primaryText, nightPalette.background) >= 4.5)
        assertTrue(ReviewDialogPalette.contrastRatio(nightPalette.contentText, nightPalette.background) >= 4.5)
    }

    @Test
    fun `follow dark reading page adapts even when night flag is off`() {
        val dayScheme = AppColorScheme.buildScheme(
            seed = 0xFF3D7EFF.toInt(),
            isDark = false,
            surfaceAnchor = 0xFFFAFAFA.toInt(),
            isEInk = false,
        )
        val palette = ReviewDialogPalette.resolve(
            scheme = dayScheme,
            isNightTheme = false,
            isEInkMode = false,
            followPage = true,
            pageBackground = 0xFF000000.toInt(),
            pageTextColor = 0xFFADADAD.toInt(),
        )

        assertTrue(palette.isDark)
        assertEquals(0xFF000000.toInt(), palette.background)
        assertNotEquals(palette.background, palette.toolbarBackground)
        assertNotEquals(palette.background, palette.sortTrack)
        assertTrue(ReviewDialogPalette.contrastRatio(palette.primaryText, palette.background) >= 4.5)
        assertTrue(ReviewDialogPalette.contrastRatio(palette.contentText, palette.background) >= 4.5)
    }

    @Test
    fun `follow light reading page uses page color and dark text`() {
        val nightScheme = AppColorScheme.buildScheme(
            seed = 0xFF5E9BFF.toInt(),
            isDark = true,
            surfaceAnchor = 0xFF121212.toInt(),
            isEInk = false,
        )
        val palette = ReviewDialogPalette.resolve(
            scheme = nightScheme,
            isNightTheme = true,
            isEInkMode = false,
            followPage = true,
            pageBackground = 0xFFC0EDC6.toInt(),
            pageTextColor = 0xFF0B0B0B.toInt(),
        )

        assertFalse(palette.isDark)
        assertEquals(0xFFC0EDC6.toInt(), palette.background)
        assertTrue(ReviewDialogPalette.contrastRatio(palette.primaryText, palette.background) >= 4.5)
        assertTrue(ReviewDialogPalette.contrastRatio(palette.contentText, palette.background) >= 4.5)
    }

    @Test
    fun `eink mode forces crisp black on white`() {
        val nightScheme = AppColorScheme.buildScheme(
            seed = 0xFF5E9BFF.toInt(),
            isDark = true,
            surfaceAnchor = 0xFF121212.toInt(),
            isEInk = true,
        )
        val palette = ReviewDialogPalette.resolve(
            scheme = nightScheme,
            isNightTheme = true,
            isEInkMode = true,
        )

        assertFalse(palette.isDark)
        assertEquals(0xFFFFFFFF.toInt(), palette.background)
        assertEquals(0xFF000000.toInt(), palette.primaryText)
        assertEquals(0xFF000000.toInt(), palette.contentText)
        assertEquals(0xFF000000.toInt(), palette.stroke)
    }

    @Test
    fun `low contrast page text color falls back to readable foreground`() {
        val scheme = AppColorScheme.buildScheme(
            seed = 0xFF3D7EFF.toInt(),
            isDark = false,
            surfaceAnchor = 0xFFFAFAFA.toInt(),
            isEInk = false,
        )
        val palette = ReviewDialogPalette.resolve(
            scheme = scheme,
            isNightTheme = true,
            isEInkMode = false,
            followPage = true,
            pageBackground = 0xFF101010.toInt(),
            pageTextColor = 0xFF121212.toInt(),
        )

        assertTrue(palette.isDark)
        assertTrue(ReviewDialogPalette.contrastRatio(palette.primaryText, palette.background) >= 4.5)
    }
}
