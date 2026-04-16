package com.jeannius.lightnovelreader.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorTest {
    @Test
    fun brandCyan_matches_color_resource_packing() {
        val kotlinArgb = BrandCyan.value.toLong() ushr 32
        assertEquals(0xFF3DD2F0L, kotlinArgb)
    }

    @Test
    fun lightColorScheme_primary_equals_BrandCyan() {
        assertEquals(BrandCyan, LightColorScheme.primary)
    }

    @Test
    fun darkColorScheme_primary_equals_BrandCyan() {
        assertEquals(BrandCyan, DarkColorScheme.primary)
    }

    @Test
    fun non_primary_slots_equal_material3_defaults() {
        val refLight = lightColorScheme()
        val refDark = darkColorScheme()
        assertEquals(refLight.onSurface, LightColorScheme.onSurface)
        assertEquals(refLight.background, LightColorScheme.background)
        assertEquals(refLight.error, LightColorScheme.error)
        assertEquals(refDark.onSurface, DarkColorScheme.onSurface)
        assertEquals(refDark.background, DarkColorScheme.background)
        assertEquals(refDark.error, DarkColorScheme.error)
    }
}
