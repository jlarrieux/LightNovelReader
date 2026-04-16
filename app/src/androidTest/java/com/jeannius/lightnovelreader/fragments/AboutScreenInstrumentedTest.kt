package com.jeannius.lightnovelreader.fragments

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AboutScreenInstrumentedTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun logo_is_present() {
        rule.setContent {
            AboutScreen(themeMode = "system", onThemeModeChange = {})
        }
        rule.onNodeWithTag("about_logo").assertExists()
    }

    @Test
    fun light_mode_shows_light_segment_selected() {
        rule.setContent {
            AboutScreen(themeMode = "light", onThemeModeChange = {})
        }
        rule.onNodeWithTag("about_segment_light").assertIsSelected()
        rule.onNodeWithTag("about_segment_system").assertIsNotSelected()
        rule.onNodeWithTag("about_segment_dark").assertIsNotSelected()
    }

    @Test
    fun tapping_dark_segment_fires_callback_with_dark() {
        val captures = mutableListOf<String>()
        rule.setContent {
            AboutScreen(themeMode = "light", onThemeModeChange = { captures.add(it) })
        }
        rule.onNodeWithTag("about_segment_dark").performClick()
        assertEquals(listOf("dark"), captures)
    }

    @Test
    fun tapping_system_segment_fires_callback_with_system() {
        val captures = mutableListOf<String>()
        rule.setContent {
            AboutScreen(themeMode = "light", onThemeModeChange = { captures.add(it) })
        }
        rule.onNodeWithTag("about_segment_system").performClick()
        assertEquals(listOf("system"), captures)
    }
}
