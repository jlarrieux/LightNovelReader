package com.jeannius.lightnovelreader.fragments

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import com.jeannius.lightnovelreader.theme.LightNovelReaderTheme

class AboutFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val prefs = requireContext().getSharedPreferences("tts_config", Context.MODE_PRIVATE)
        val raw = prefs.getString("theme_mode", null)
        val validated: String = when (raw) {
            "system", "light", "dark" -> raw
            else -> {
                prefs.edit().putString("theme_mode", "system").apply()
                "system"
            }
        }
        (view as ComposeView).setContent {
            var themeMode by remember { mutableStateOf(validated) }
            LightNovelReaderTheme(themeMode = themeMode) {
                AboutScreen(
                    themeMode = themeMode,
                    onThemeModeChange = { newMode ->
                        themeMode = newMode
                        prefs.edit().putString("theme_mode", newMode).apply()
                    }
                )
            }
        }
    }
}
