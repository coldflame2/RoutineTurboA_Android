package com.app.routineturboa.ui.theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object MainLazyColumnPadding {
    val left = 6.dp
    val top = 10.dp
    val right = 6.dp
    val bottom = 4.dp
}

object Spacing {
    val spaceBetweenTasks = 16.dp
}

object TaskContainerLayout {
    val maxHeight = 250.dp  // Gradient and dotted line at this height
    val minPadding = 0.dp
    val maxPadding = 10.dp
    val minFontSize = 15.sp
    val maxFontSize = 20.sp
    val heightWhenFullEditing = 350.dp
    val heightWhenQuickEditing = 200.dp
    val heightForQuickTasks = 30.dp
    val heightForUnexpectedTaskTypes = 55.dp
    val heightPerMinute = 1.8.dp  // Height increment per minute of task duration
    val verySmallDurationThreshold = 10 // in minutes
    val heightForShortTasks = 30.dp // fixed height for very short tasks (different than QuickTasks)
    val maxHeightForPaddingAndFontSize = 65.dp // After this, padding and font don't increment
}