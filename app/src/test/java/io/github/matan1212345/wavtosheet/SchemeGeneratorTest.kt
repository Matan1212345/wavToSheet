package io.github.matan1212345.wavtosheet

import io.github.matan1212345.wavtosheet.data.Settings
import io.github.matan1212345.wavtosheet.ui.theme.SchemeGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SchemeGeneratorTest {
    private val seeds = Settings.ACCENTS + listOf(0xFF808080.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFFEB3B.toInt())

    @Test
    fun rolesKeepTheirContrastForEverySeed() {
        for (seed in seeds) for (dark in listOf(false, true)) {
            val s = SchemeGenerator.scheme(seed, dark)
            val label = "seed ${Integer.toHexString(seed)} dark=$dark"
            assertTrue("$label primary", SchemeGenerator.contrast(s.primary, s.onPrimary) >= 4.5)
            assertTrue("$label container", SchemeGenerator.contrast(s.primaryContainer, s.onPrimaryContainer) >= 4.5)
            assertTrue("$label secondary container", SchemeGenerator.contrast(s.secondaryContainer, s.onSecondaryContainer) >= 4.5)
            assertTrue("$label surface", SchemeGenerator.contrast(s.surface, s.onSurface) >= 7.0)
            assertTrue("$label variant", SchemeGenerator.contrast(s.surfaceContainer, s.onSurfaceVariant) >= 4.5)
            assertTrue("$label error", SchemeGenerator.contrast(s.error, s.onError) >= 4.5)
        }
    }

    @Test
    fun rolesSitAtTheirTones() {
        val light = SchemeGenerator.scheme(Settings.ACCENTS[0], dark = false)
        assertEquals(40.0, SchemeGenerator.toLch(light.primary).first, 1.0)
        assertEquals(90.0, SchemeGenerator.toLch(light.primaryContainer).first, 1.0)
        assertEquals(98.0, SchemeGenerator.toLch(light.surface).first, 1.0)
        val dark = SchemeGenerator.scheme(Settings.ACCENTS[0], dark = true)
        assertEquals(80.0, SchemeGenerator.toLch(dark.primary).first, 1.0)
        assertEquals(6.0, SchemeGenerator.toLch(dark.surface).first, 1.0)
    }

    @Test
    fun greySeedsGiveCalmSchemes() {
        val s = SchemeGenerator.scheme(0xFF808080.toInt(), dark = false)
        assertTrue(SchemeGenerator.toLch(s.primary).second < 3.0)
        val pure = SchemeGenerator.scheme(Settings.ACCENTS[0], dark = true, pureBlack = true)
        assertEquals(0xFF000000.toInt(), pure.surface)
        assertEquals(0xFF111114.toInt(), pure.surfaceContainer)
    }

    @Test
    fun titleSeedsAreStable() {
        assertEquals(SchemeGenerator.seedFor("Starless"), SchemeGenerator.seedFor("starless"))
        assertTrue(SchemeGenerator.seedFor("Starless") != SchemeGenerator.seedFor("Red"))
    }
}
