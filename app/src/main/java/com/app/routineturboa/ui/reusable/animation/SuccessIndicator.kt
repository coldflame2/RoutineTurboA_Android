package com.app.routineturboa.ui.reusable.animation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.routineturboa.ui.theme.LocalCustomColors
import kotlinx.coroutines.delay

@Composable
fun SuccessIndicator(
    modifier: Modifier = Modifier,
    showMessage: String = "",
    showTick: Boolean = true,
    onReset: () -> Unit,
    visibilityDuration: Long = 3000,
    isProgressIndicator: Boolean = false
) {
    var isVisible by remember { mutableStateOf(false) }
    val customColors = LocalCustomColors.current

    // Automatically show the indicator after a slight delay
    LaunchedEffect(Unit) {
        delay(1) // Delay before showing
        isVisible = true

        if (isProgressIndicator == false){
            delay(visibilityDuration)
            isVisible = false
            onReset()
        }

    }

    AnimatedVisibility(
        visible = isVisible,
        enter = scaleIn(initialScale = 0f),
        exit = scaleOut(targetScale = 0f)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showTick) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(45.dp)
                        .padding(4.dp)
                        .background(
                            color = customColors.successIndicatorColor.copy(alpha = 0.5f),
                            shape = CircleShape
                        )
                ) {
                    Text(
                        text = "✓",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White
                    )
                }
            }

            // Message on the right, outside the circle
            if (showMessage.isNotBlank()) {
                Text(
                    fontSize = 15.sp,
                    text = showMessage,
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    modifier = Modifier.padding(start = 12.dp)
                )

                Spacer(modifier = Modifier.width(25.dp))

                if (isProgressIndicator){
                    LoadingSpinner()
                }

            }
        }
    }

}


