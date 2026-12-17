package com.hdrdualcontroller.app.ui

import androidx.compose.ui.graphics.Color
import com.hdrdualcontroller.app.stream.MetricHealth

fun MetricHealth.color(): Color = when(this) {
    MetricHealth.GOOD -> Color(0xFF64D98B)
    MetricHealth.FAIR -> Color(0xFFFFD166)
    MetricHealth.POOR -> Color(0xFFFF777F)
    MetricHealth.UNKNOWN -> Color(0xFFB0B0B8)
}
