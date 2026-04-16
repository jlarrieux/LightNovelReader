package com.jeannius.lightnovelreader.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LightNovelReaderThemeInstrumentedTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun captureScheme(themeMode: String?): ColorScheme {
        var captured: ColorScheme? = null
        rule.setContent {
            LightNovelReaderTheme(themeMode = themeMode) {
                val scheme = MaterialTheme.colorScheme
                SideEffect { captured = scheme }
                androidx.compose.material3.Surface {}
            }
        }
        rule.waitForIdle()
        return captured!!
    }

    private fun expectedLight(): ColorScheme {
        val ctx = rule.activity
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicLightColorScheme(ctx) else LightColorScheme
    }

    private fun expectedDark(): ColorScheme {
        val ctx = rule.activity
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(ctx) else DarkColorScheme
    }

    @Test
    fun themeMode_light_uses_expected_scheme_for_current_sdk() {
        val captured = captureScheme("light")
        assertEquals(expectedLight().primary, captured.primary)
    }

    @Test
    fun themeMode_dark_uses_expected_scheme_for_current_sdk() {
        val captured = captureScheme("dark")
        assertEquals(expectedDark().primary, captured.primary)
    }

    private fun expectedForSystem(): ColorScheme {
        // Match LightNovelReaderTheme's system-mode resolution: read isSystemInDarkTheme
        // via the test's own composition. Since captureScheme runs setContent, we re-read
        // it consistently by composing a probe.
        var probe: Boolean? = null
        rule.setContent {
            probe = androidx.compose.foundation.isSystemInDarkTheme()
        }
        rule.waitForIdle()
        return if (probe == true) expectedDark() else expectedLight()
    }

    @Test
    fun themeMode_null_resolves_as_system() {
        val captured = captureScheme(null)
        val expected = expectedForSystem()
        assertEquals(expected.primary, captured.primary)
    }

    @Test
    fun themeMode_mixed_case_resolves_as_system() {
        val captured = captureScheme("Light")
        val expected = expectedForSystem()
        assertEquals(expected.primary, captured.primary)
    }

    @Test
    fun themeMode_empty_resolves_as_system() {
        val captured = captureScheme("")
        val expected = expectedForSystem()
        assertEquals(expected.primary, captured.primary)
    }
}
