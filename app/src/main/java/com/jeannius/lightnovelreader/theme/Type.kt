package com.jeannius.lightnovelreader.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

private val defaults = Typography()

val AppTypography: Typography = defaults.copy(
    bodyLarge = defaults.bodyLarge.copy(
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = defaults.bodyMedium.copy(
        fontSize = 14.sp,
        lineHeight = 21.sp
    )
)
