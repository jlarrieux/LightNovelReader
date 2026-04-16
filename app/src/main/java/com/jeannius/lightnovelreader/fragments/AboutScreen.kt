package com.jeannius.lightnovelreader.fragments

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.jeannius.lightnovelreader.BuildConfig
import com.jeannius.lightnovelreader.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    themeMode: String,
    onThemeModeChange: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(R.drawable.brand_logo),
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .testTag("about_logo")
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Light Novel Reader",
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = BuildConfig.VERSION_NAME + " (" + BuildConfig.BUILD_TYPE + ")",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(32.dp))
        Text(
            text = "Appearance",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.Start)
        )
        Spacer(Modifier.height(8.dp))
        val options = listOf("system" to "System", "light" to "Light", "dark" to "Dark")
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, pair ->
                val value = pair.first
                val label = pair.second
                SegmentedButton(
                    selected = themeMode == value,
                    onClick = { onThemeModeChange(value) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    modifier = Modifier.testTag("about_segment_$value")
                ) {
                    Text(label)
                }
            }
        }
    }
}
