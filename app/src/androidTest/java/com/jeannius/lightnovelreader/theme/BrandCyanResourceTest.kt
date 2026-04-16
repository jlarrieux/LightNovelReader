package com.jeannius.lightnovelreader.theme

import androidx.test.platform.app.InstrumentationRegistry
import com.jeannius.lightnovelreader.R
import org.junit.Assert.assertEquals
import org.junit.Test

class BrandCyanResourceTest {
    @Test
    fun brandCyan_kotlin_val_equals_xml_resource() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val xmlArgb: Int = ctx.getColor(R.color.brand_cyan)
        val kotlinArgb: Int = (BrandCyan.value.toLong() ushr 32).toInt()
        assertEquals(
            "BrandCyan Kotlin and @color/brand_cyan XML must pack the same ARGB",
            xmlArgb, kotlinArgb
        )
    }
}
