package com.jeannius.lightnovelreader.theme

import org.junit.Assert.assertTrue
import org.junit.Test

class TypographyTest {
    @Test
    fun bodyLarge_fontSize_is_at_least_16sp() {
        val size = AppTypography.bodyLarge.fontSize.value
        assertTrue("bodyLarge.fontSize >= 16sp but was $size", size >= 16f)
    }

    @Test
    fun bodyLarge_lineHeight_ratio_is_at_least_1_4() {
        val size = AppTypography.bodyLarge.fontSize.value
        val lineHeight = AppTypography.bodyLarge.lineHeight.value
        val ratio = lineHeight / size
        assertTrue("bodyLarge lineHeight ratio >= 1.4 but was $ratio", ratio >= 1.4f)
    }

    @Test
    fun bodyMedium_lineHeight_ratio_is_at_least_1_4() {
        val size = AppTypography.bodyMedium.fontSize.value
        val lineHeight = AppTypography.bodyMedium.lineHeight.value
        val ratio = lineHeight / size
        assertTrue("bodyMedium lineHeight ratio >= 1.4 but was $ratio", ratio >= 1.4f)
    }
}
