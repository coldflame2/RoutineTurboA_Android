package com.app.routineturboa.ui.main

import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.app.routineturboa.core.dbutils.Converters.timeToUiString
import com.app.routineturboa.core.dbutils.TaskTypes
import com.app.routineturboa.core.dbutils.TaskTypes.utilsGetColor
import com.app.routineturboa.core.models.DataOperationEvents
import com.app.routineturboa.core.models.StateChangeEvents
import com.app.routineturboa.core.models.UiScreen
import com.app.routineturboa.core.models.UiState
import com.app.routineturboa.data.room.entities.TaskEntity
import com.app.routineturboa.ui.reusable.animation.FullEditingAnimation
import com.app.routineturboa.ui.reusable.animation.PrimaryTaskViewAnimation
import com.app.routineturboa.ui.tasks.childItems.HourColumn
import com.app.routineturboa.ui.tasks.childItems.InLineQuickEdit
import com.app.routineturboa.ui.tasks.childItems.PrimaryTaskView
import com.app.routineturboa.ui.tasks.dialogs.TaskDetailsDialog
import com.app.routineturboa.ui.tasks.form.FullEditForm
import com.app.routineturboa.ui.theme.LocalCustomColors
import com.app.routineturboa.ui.theme.TaskContainerLayout
import kotlinx.coroutines.launch
import java.time.LocalTime

@RequiresApi(Build.VERSION_CODES.S)
@Composable
fun ParentContainerLayout(
    task: TaskEntity,
    indexInList: Int,
    lazyListState: LazyListState,
    uiState: UiState,
    onStateChangeEvents: StateChangeEvents,
    onDataOperationEvents: DataOperationEvents,
) {
    val tag = "ParentContainerLayout"
    val coroutineScope = rememberCoroutineScope()

    // region: booleanStates (clicked, quickEdit, fullEdit, showDetails, longPressMenu)
    val isThisTaskClicked =  (uiState.taskContext.clickedTask?.id == task.id)

    val isThisTaskQuickEditing =
        (uiState.uiScreen is UiScreen.QuickEditOverlay) &&
                (uiState.taskContext.inEditTask?.id == task.id)

    val isThisTaskFullEditing =
        (uiState.uiScreen is UiScreen.FullEditing) &&
                (uiState.taskContext.inEditTask?.id == task.id)

    val isAnotherTaskEditing =
        (uiState.uiScreen is UiScreen.QuickEditOverlay) &&
                (uiState.taskContext.inEditTask?.id != task.id)

    val isThisTaskShowDetails =
        (uiState.uiScreen is UiScreen.DetailsView) &&
                (uiState.taskContext.showingDetailsTask?.id == task.id)

    val isThisLatestTask = uiState.taskContext.latestTasks.contains(task)

    val isThisTaskLongPressMenu =
        (uiState.uiScreen is UiScreen.LongPressMenu) &&
                (uiState.taskContext.longPressMenuTask?.id == task.id)

    val isTaskWithinCurrentTimeRange = remember { mutableStateOf(false) }

    val booleanStatesMap = mapOf(
        // region: booleanStates
        "isThisTaskClicked" to isThisTaskClicked,
        "isThisTaskQuickEditing" to isThisTaskQuickEditing,
        "isThisTaskFullEditing" to isThisTaskFullEditing,
        "isThisTaskShowDetails" to isThisTaskShowDetails,
        "isAnotherTaskEditing" to isAnotherTaskEditing,
        "isThisLatestTask" to isThisLatestTask,
        "isThisTaskLongPressMenu" to isThisTaskLongPressMenu
        // endregion
    )
    // endregion

    val isThisTaskShort = task.duration?.let { it <= TaskContainerLayout.verySmallDurationThreshold } ?: false

    val cardHeight = when {
        isThisTaskFullEditing -> TaskContainerLayout.heightWhenFullEditing
        isThisTaskQuickEditing -> TaskContainerLayout.heightWhenQuickEditing
        else -> {
            when (task.type) {
                TaskTypes.MAIN, TaskTypes.HELPER, TaskTypes.BASICS -> {
                    task.duration?.let { durationMinutes ->
                        if (isThisTaskShort) {
                            TaskContainerLayout.heightForShortTasks
                        } else {
                            (TaskContainerLayout.heightPerMinute.value * durationMinutes).dp.coerceAtMost(TaskContainerLayout.maxHeight)
                        }
                    } ?: TaskContainerLayout.heightForUnexpectedTaskTypes
                }
                TaskTypes.QUICK -> TaskContainerLayout.heightForQuickTasks
                else -> TaskContainerLayout.heightForUnexpectedTaskTypes
            }
        }
    }

    // Dynamic calculation for topPadding based on cardHeight
    val topPadding = when {
        // Case 1: for short tasks, use minimum padding
        isThisTaskShort -> TaskContainerLayout.minPadding

        // Case 2: If card height exceeds the threshold for max padding, use max padding
        cardHeight >= TaskContainerLayout.maxHeightForPaddingAndFontSize -> TaskContainerLayout.maxPadding

        // Case 3: Linear interpolation between min and max padding based on height
        else -> {
            val heightRange = TaskContainerLayout.maxHeightForPaddingAndFontSize.value - TaskContainerLayout.heightForShortTasks.value
            val paddingRange = TaskContainerLayout.maxPadding.value - TaskContainerLayout.minPadding.value

            // Calculate progress (0..1) within the height range
            val progress = ((cardHeight.value - TaskContainerLayout.heightForShortTasks.value) / heightRange).coerceIn(0f, 1f)

            // Apply progress to padding range and add to min padding
            val calculatedPadding = TaskContainerLayout.minPadding.value + (progress * paddingRange)

            calculatedPadding.dp
        }
    }

    // Dynamic calculation for taskNameFontSize based on cardHeight
    val taskNameFontSize = when {
        // Case 1: Short tasks get minimum font size
        isThisTaskShort -> TaskContainerLayout.minFontSize

        // Case 2: Tall tasks get maximum font size
        cardHeight >= TaskContainerLayout.maxHeightForPaddingAndFontSize -> TaskContainerLayout.maxFontSize

        // Case 3: Linear interpolation between min and max font sizes
        else -> {
            val heightRange = TaskContainerLayout.maxHeightForPaddingAndFontSize.value - TaskContainerLayout.heightForShortTasks.value
            val fontSizeRange = TaskContainerLayout.maxFontSize.value - TaskContainerLayout.minFontSize.value

            // Calculate progress (0..1) within the height range
            val progress = (cardHeight.value - TaskContainerLayout.heightForShortTasks.value) / heightRange

            // Apply progress to font size range and add to min size
            val calculatedSize = TaskContainerLayout.minFontSize.value + (progress * fontSizeRange)

            calculatedSize.sp
        }
    }

    val customColors = LocalCustomColors.current

    val cardBgColor = when {
        else -> utilsGetColor(customColors, task.type)
    }

    val cardBorder = when {
        isTaskWithinCurrentTimeRange.value -> null
        isThisTaskQuickEditing -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha=1f))
        else -> null
    }

    val startTime = timeToUiString(task.startTime)
    val fontStyle = MaterialTheme.typography.titleMedium.copy(
        fontSize = taskNameFontSize, fontWeight = FontWeight.Normal, color = customColors.taskNameFontColor
    )

    var menuOffsetOnLongPress by remember { mutableStateOf(Offset.Zero) }

    // get task within current time range
    LaunchedEffect(Unit) {
        val currentTime = LocalTime.now()
        isTaskWithinCurrentTimeRange.value = task.startTime?.let { start ->
            task.endTime?.let { end ->
                val isWithinRange = start <= currentTime && currentTime < end
                if (isWithinRange) {
                    Log.d(tag, "LaunchedEffect: Task (${task.name}) is within current time range")
                }
                isWithinRange
            }
        } == true
    }

    Box(
        modifier = Modifier
            .padding(horizontal = 0.dp)
            .wrapContentHeight()
            .height(cardHeight)
            .alpha(if (isAnotherTaskEditing) 0.3f else 1f)
    ) {

        // region: time box
        val timeBoxColor = if (isThisTaskClicked) customColors.successIndicatorColor
                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        Box(
            modifier = Modifier
                .absoluteOffset(y = (-15).dp, x = (-1).dp)
                .align(Alignment.TopStart)
                .zIndex(1f)
                .background(
                    color = timeBoxColor,
                    shape = RoundedCornerShape(12.dp)
                )
        ) {
            Text(
                text = startTime ?: "-",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = fontStyle.copy(fontSize = 12.sp),
                modifier = Modifier
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .align(Alignment.Center)
            )
        }
        //endregion

        Card(
            colors = CardDefaults.cardColors(containerColor = cardBgColor),
            shape = RoundedCornerShape(10.dp),
            border = cardBorder,
            modifier = Modifier
                .height(cardHeight)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onLongPress = { offset ->
                            onStateChangeEvents.onTaskLongPress(task)
                            menuOffsetOnLongPress = offset
                        },
                        onTap = { onStateChangeEvents.onTaskClick(task) }
                    )
                },
        ) {
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                // Your main content
                Row {
                    // region: HourColumn (Not using anymore)
//                    HourColumn(
//                        startTime = task.startTime,
//                        duration = task.duration,
//                        isThisTaskClicked = isThisTaskClicked,
//                        isCurrentTask = isTaskWithinCurrentTimeRange.value,
//                        height = cardHeight,
//                        topPadding = topPadding
//                    )
                    // endregion

                    // PrimaryTaskView
                    PrimaryTaskViewAnimation(
                        visible = !(isThisTaskQuickEditing || isThisTaskShowDetails || isThisTaskFullEditing)
                    ) {
                        PrimaryTaskView(
                            task = task,
                            isThisTaskClicked = isThisTaskClicked,
                            isThisTaskLongPressMenu = isThisTaskLongPressMenu,
                            isThisLatestTask = isThisLatestTask,
                            isThisTaskShort = isThisTaskShort,
                            stateChangeEvents = onStateChangeEvents,
                            dataOperationEvents = onDataOperationEvents,
                            cardHeight = cardHeight,
                            topPadding = topPadding,
                            taskNameFontSize = taskNameFontSize,
                            bgColor = MaterialTheme.colorScheme.background
                        )
                    }

                    // Full Editing
                    FullEditingAnimation(visible = isThisTaskFullEditing) {
                        FullEditForm(
                            taskInEdit = task,
                            onStateChangeEvents = onStateChangeEvents,
                            onDataOperationEvents = onDataOperationEvents,
                            taskOperationState = uiState.taskOperationState,
                        )
                    }

                    // Quick Editing
                    AnimatedVisibility(visible = isThisTaskQuickEditing) {
                        InLineQuickEdit(
                            task = task,
                            onCancelClick = { onStateChangeEvents.onDismissOrReset(task) },
                            isFullEditing = isThisTaskFullEditing,
                            onShowFullEditClick = { id ->
                                coroutineScope.launch {
                                    onStateChangeEvents.onShowFullEditClick()
                                }
                            },
                            onUpdateTaskConfirmClick = { editedFormData ->
                                coroutineScope.launch {
                                    onDataOperationEvents.onUpdateTaskConfirmClick(
                                        editedFormData
                                    )
                                }
                            }
                        )
                    }

                    // Show Task Details
                    AnimatedVisibility(visible = isThisTaskShowDetails) {
                        TaskDetailsDialog(
                            task = task,
                            onDismiss = { onStateChangeEvents.onDismissOrReset(task) }
                        )
                    }
                }

                // Add the gradient overlay at the bottom of the Box
                if (cardHeight == TaskContainerLayout.maxHeight) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                            .align(Alignment.BottomCenter) // Align it to the bottomCenter
                            .background(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,      // Start with transparent to show content
                                        Color.Transparent,
                                        MaterialTheme.colorScheme.background, // Full background color (behind it) to complete the fade
                                    )
                                )
                            )
                    )

                    // Dotted line effect at the bottom of the card
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp) // Increase the height to accommodate both lines
                            .align(Alignment.BottomCenter)
                    ) {
                        val dotRadius = 3f // Radius for each dot
                        val dotSpacing = 5f  // Spacing between dots
                        val lineSpacing = 3.dp.toPx() // Vertical distance between the two dotted lines

                        var xPosition = 0f // Starting x-position of the dots

                        // Draw the first dotted line
                        while (xPosition < size.width) {
                            drawCircle(
                                color = cardBgColor,
                                radius = dotRadius,
                                center = Offset(xPosition, size.height / 2 - lineSpacing / 2)
                            )
                            xPosition += dotRadius * 2 + dotSpacing
                        }

                        // Reset xPosition for the second line
                        xPosition = 0f

                        // Draw the second dotted line
                        while (xPosition < size.width) {
                            drawCircle(
                                color = cardBgColor.copy(alpha = 0.5f), // Adjust alpha to 0.5 for transparency
                                radius = dotRadius,
                                center = Offset(xPosition, size.height / 2 + lineSpacing / 2)
                            )
                            xPosition += dotRadius * 2 + dotSpacing
                        }
                    }


                }
            }
        }

    }
}
