package com.khodroyar.app.ui

import androidx.compose.ui.graphics.Color
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.orbitColorScheme
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class OrbitThemeTest {
    @Test fun allLegacyPaletteWiresAreStillRecognised() {
        listOf("indigo", "petrol", "purple", "blue", "orange", "brown", "black").forEach { assertEquals(it, AppPalette.fromWire(it).wire) }
    }
    @Test fun newDefaultAndUnknownWireAreSafe() {
        // 6.0.0: the approved "Indigo Paper" design is the default; the 5.x "orbit" wire still resolves to Orbit.
        assertSame(AppPalette.ORBIT, AppPalette.fromWire("orbit"))
        assertSame(AppPalette.INDIGO_PAPER, AppPalette.fromWire("indigo_paper"))
        assertSame(AppPalette.INDIGO_PAPER, AppPalette.fromWire(null))
        assertSame(AppPalette.INDIGO_PAPER, AppPalette.fromWire("unknown"))
        assertSame(AppPalette.INDIGO_PAPER, AppPalette.DEFAULT)
        assertEquals("indigo_paper", com.khodroyar.app.data.prefs.AppSettings.THEME_COLOR_DEFAULT)
    }
    @Test fun pickerHasUniqueStableKeys() { assertEquals(9, AppPalette.all.size); assertEquals(9, AppPalette.all.map { it.wire }.distinct().size) }
    @Test fun indigoPaperMatchesTheApprovedDesign() {
        val light = orbitColorScheme(AppPalette.INDIGO_PAPER, false)
        assertEquals(Color(0xFF4447B5), light.primary)
        assertEquals(Color(0xFF0D6A62), light.secondary)
        assertEquals(Color(0xFFF6F6FB), light.background)
        assertEquals(Color.White, light.surface)
        // Every other palette keeps its exact 5.9.2 scheme.
        assertEquals(Color(0xFF086D61), orbitColorScheme(AppPalette.ORBIT, false).primary)
        assertEquals(Color(0xFFF4F6F7), orbitColorScheme(AppPalette.ORBIT, false).background)
    }
    @Test fun defaultDarkModeIsPetrolNight() {
        // Approved 6.0.0 mix: light = Indigo Paper (B), dark = Petrol Night (A).
        val dark = orbitColorScheme(AppPalette.INDIGO_PAPER, true)
        assertEquals(Color(0xFF5ED3C3), dark.primary)
        assertEquals(Color(0xFFAEB4FF), dark.secondary)
        assertEquals(Color(0xFF0B1416), dark.background)
        assertEquals(Color(0xFFE5EEEE), dark.onSurface)
        assertTrue(contrast(dark.outline, dark.background) >= 3.0)
        // Legacy palettes keep their 5.9.2 dark scheme.
        assertEquals(Color(0xFF71DFCC), orbitColorScheme(AppPalette.ORBIT, true).primary)
    }
    @Test fun bodyTextAndPrimaryControlsHaveReadableContrastInEveryTheme() {
        AppPalette.all.forEach { palette -> listOf(false, true).forEach { dark ->
            val s = orbitColorScheme(palette, dark)
            listOf(s.onSurface to s.surface, s.onSurfaceVariant to s.surfaceContainerLowest, s.onPrimary to s.primary,
                s.onPrimaryContainer to s.primaryContainer, s.onErrorContainer to s.errorContainer).forEach { (text, background) ->
                assertTrue("${palette.wire} dark=$dark contrast=${contrast(text, background)}", contrast(text, background) >= 4.5)
            }
        } }
    }
    private fun luminance(c: Color): Double {
        fun linear(v: Float) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * linear(c.red) + 0.7152 * linear(c.green) + 0.0722 * linear(c.blue)
    }
    private fun contrast(a: Color, b: Color): Double {
        val x = luminance(a); val y = luminance(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }
}
