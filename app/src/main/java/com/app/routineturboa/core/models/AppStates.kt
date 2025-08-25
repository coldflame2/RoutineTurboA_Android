package com.app.routineturboa.core.models

import com.app.routineturboa.data.room.entities.TaskEntity
import com.app.routineturboa.ui.models.TaskFormData

/**
 * UiScreen — drives overlays/modes (add dialog, quick edit, details, date picker).
 * It answers “which layer is up?” and even exposes shouldShowLazyColumn().
 *
 * TaskInInteraction — the “cursor” into your task world:
 * what’s clicked, what’s in edit, what’s below, what’s being shown in details, and a small “latestTasks” tail.
 *
 * TaskOperationState — the current mutation phase (idle/loading/filling/success/error),
 * and its payload (op type, ids, message). This maps straight to progress bars, buttons disabled, etc.
 *
 * MsalAuthState & OnedriveSyncState — header/user chip, sign-in button state, sync spinner, and error toasts.
 *
 */
data class AppStates(
    val uiScreen: UiScreen = UiScreen.Home,
    val taskInInteraction: TaskInInteraction = TaskInInteraction(),
    val taskOperationState: TaskOperationState = TaskOperationState.Idle,
    val msalAuthState: MsalAuthState = MsalAuthState(),
    val oneDriveSyncStatus: OneDriveSyncStatus = OneDriveSyncStatus.Idle,
)

sealed class UiScreen {
    open fun shouldShowLazyColumn(): Boolean? = true
    data object AddingNew : UiScreen() {
        override fun shouldShowLazyColumn() = false
    }
    data object FullEditing : UiScreen() {
        override fun shouldShowLazyColumn() = true
    }
    data object QuickEditOverlay : UiScreen() {
        override fun shouldShowLazyColumn() = true
    }
    data object DetailsView : UiScreen() {
        override fun shouldShowLazyColumn() = true
    }
    data object LongPressMenu: UiScreen() {
        override fun shouldShowLazyColumn() = true
    }
    data object FinishedTasksView : UiScreen()
    data object DatePicker : UiScreen()
    data object Home : UiScreen()
}


// --------- Task currently being interacted with (clicked, edited, etc.) --------- //
data class TaskInInteraction(
    val clickedTask: TaskEntity? = null,
    val longPressMenuTask: TaskEntity? = null,
    val taskBelowClickedTask: TaskEntity? = null,
    val inEditTask: TaskEntity? = null,
    val showingDetailsTask: TaskEntity? = null,
    val latestTasks: List<TaskEntity> = emptyList()
)

// --------- Task Add/Edit state (idle/filling details/success/failure) --------- //

sealed class TaskOperationState {
    data object Idle : TaskOperationState()
    data object Loading : TaskOperationState()

    data class FillingDetails(
        val operationType: TaskOperationType,
        val formData: TaskFormData,
    ) : TaskOperationState()

    data class Success(
        val operationType: TaskOperationType,
        val taskId: Int,
        val message: String? = null
    ) : TaskOperationState()

    data class Error(
        val operationType: TaskOperationType,
        val taskId: Int,
        val message: String? = null
    ) : TaskOperationState()
}

data class MsalAuthState(
    val signInStatus: SignInStatus = SignInStatus.Idle,
    val username: String = "",
    val profileImageUrl: String? = null,
)

sealed class OneDriveSyncStatus {
    data object Idle : OneDriveSyncStatus()
    data object Syncing : OneDriveSyncStatus()
    data object Success : OneDriveSyncStatus()
    data class Error(val message: String) : OneDriveSyncStatus()
}


// ------ Enums (Supporters for Sealed or data classes) ------ //

// Indicates if adding new or editing
enum class TaskOperationType {
    NEW_TASK,
    EDIT_TASK,
    DELETE_TASK
}

enum class SignInStatus {
    Idle,       // No ongoing sign-in process
    SigningIn,  // User is currently signing in
    SignedIn,   // User has successfully signed in
    Error       // An error occurred during sign-in
}
