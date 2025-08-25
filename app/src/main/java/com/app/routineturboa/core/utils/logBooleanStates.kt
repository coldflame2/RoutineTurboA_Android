package com.app.routineturboa.core.utils

import android.util.Log
import androidx.compose.runtime.Composable

fun logBooleanStates(TAG: String, booleanStates: Map<String, Boolean>) {
    booleanStates.forEach { (name, value) ->
        Log.d(TAG, "$name: $value")
    }
}
