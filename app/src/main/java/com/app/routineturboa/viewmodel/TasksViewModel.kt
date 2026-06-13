package com.app.routineturboa.viewmodel

import android.app.Activity
import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.routineturboa.data.room.entities.TaskEntity
import com.app.routineturboa.data.onedrive.MsalApp
import com.app.routineturboa.data.repository.AppRepository
import com.app.routineturboa.data.room.TaskCompletionHistory
import com.app.routineturboa.core.models.UiScreen
import com.app.routineturboa.core.models.TaskInInteraction
import com.app.routineturboa.core.models.TaskOperationState
import com.app.routineturboa.core.models.TaskOperationType.EDIT_TASK
import com.app.routineturboa.core.models.TaskOperationType.NEW_TASK
import com.app.routineturboa.core.models.AppStates
import com.app.routineturboa.ui.models.TaskFormData
import com.app.routineturboa.core.dbutils.TaskTypes
import com.app.routineturboa.core.models.MsalAuthState
import com.app.routineturboa.core.models.OneDriveSyncStatus
import com.app.routineturboa.core.models.SignInStatus
import com.app.routineturboa.core.utils.getBasicTasksList
import com.app.routineturboa.core.utils.getSampleTasksList
import com.microsoft.identity.client.IAccount
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.Math.random
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "src TasksViewModel"

@HiltViewModel
class TasksViewModel @Inject constructor(
    private val repository: AppRepository,
    private val msalApp: MsalApp
) : ViewModel() {

    // region: ------------ Core setup: Init() and Flows for UI ---------  //
    
    // UI States
    private val _appStates = MutableStateFlow(AppStates())
    val appStates: StateFlow<AppStates> = _appStates.asStateFlow()

    // Date selected
    private val _selectedDate = MutableStateFlow(LocalDate.now())
    val selectedDate: StateFlow<LocalDate> get() = _selectedDate
    
    // Scroll Events SharedFlow
    private val _scrollToTaskEvent = MutableSharedFlow<Int>() // Emits task IDs
    val scrollToTaskEvent: SharedFlow<Int> = _scrollToTaskEvent.asSharedFlow()


    /**
     * MsalApp/Onedrive is initialized
     */
    init {
        Log.d(TAG, "init: Initial setup of Msal/OneDrive")
        viewModelScope.launch {
            try {
                Log.d(TAG, "init: Updating MsalAuthState to 'Signing in'")
                updateAppStateForMsalAtInit()

                Log.d(TAG, "init: Waiting for MsalApp to initialize")

                msalApp.waitForInitialization()

                Log.d(TAG, "Getting Msal App and updating MsalAuthState")
                // fetch account + update UI (two-step)
                getMsalAndUpdateSignInState() // suspend

            }
            catch (ce: CancellationException) {
                Log.e(TAG, "Error during MSAL initialization", ce)
                throw ce
            }
            catch (e: Exception) {
                Log.e(TAG, "Error during MSAL initialization", e)
                updateState(
                    msalAuthState = MsalAuthState(signInStatus = SignInStatus.Error),
                    oneDriveSyncStatus = OneDriveSyncStatus.Error("Initialization failed: ${e.message}")
                )
            }
        }
    }

    // MAIN Flow - Observed by UI (tasks filtered by selected date)
    @OptIn(ExperimentalCoroutinesApi::class)
    val tasksByDate: StateFlow<List<TaskEntity>> = _selectedDate
        .onEach { selectedDate ->
            Log.d(TAG, "Selected date: $selectedDate")
        }
        .flatMapLatest { date ->
            repository.getTasksByDate(date)  // itself a flow from Repository
                .onEach { tasks ->
                    Log.d(TAG, "Tasks emitted for date $date: ${tasks.size} tasks")
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // endregion


    // region: -------- On UI interaction that affects data  --------- //


    // ----- New Task Addition  ----

    /**
     * Show New Task Add Screen, provide TaskFormData
     */
    suspend fun onShowAddNewTaskClick() {
        Log.d(TAG, "Show Add New Task Clicked")

        val clickedTask = _appStates.value.taskInInteraction.clickedTask
        val posOfClickedTask = clickedTask?.position

        val posOfTaskBelow = posOfClickedTask?.plus(1)
        val taskBelow = posOfTaskBelow?.let { getTaskAtPosition(it) }

        // if no clicked Task or no task below clicked, don't show addNew Task screen
        if (clickedTask != null) {
            if (taskBelow != null) {
                Log.d(TAG, "Creating Initial form Data based on clickedTask.")
                val initialFormData = TaskFormData(
                    name = "New",
                    syncId = random().toBigDecimal().toString(),
                    startTime = clickedTask.endTime,
                    endTime = clickedTask.endTime.plusMinutes(1),
                    notes = "",
                    type = TaskTypes.QUICK,
                    linkedMainIfHelper = null,
                    position = posOfClickedTask + 1,
                    duration = 1,
                    reminder = clickedTask.endTime,
                    startDate = LocalDate.now(),
                    isRecurring = false,
                    recurrenceType = null,
                    recurrenceFrequency = null,
                    endDate = null,
                )

                updateState(
                    uiScreen = UiScreen.AddingNew,
                    taskOperationState = TaskOperationState.FillingDetails(
                        operationType = NEW_TASK,
                        formData = initialFormData,
                    ),
                    taskInInteractionUpdater = { taskContext ->
                        taskContext.copy(
                            clickedTask = clickedTask,
                            taskBelowClickedTask = taskBelow
                        )
                    }
                )
            } else {
                Log.e(TAG, "No taskBelow")
            }
        } else {
            Log.e(TAG, "No clicked Task.")
        }
    }

    /**
     * Steps:
     * - Create a new task entity from the form data.
     * - Begin new task operations by interacting with the repository.
     * - Update the UI state based on the result of the operation.
     * - Return the result of the task creation operation.
     */
    suspend fun onNewTaskConfirmClick(
        newTaskFormData: TaskFormData,
    ): TaskOperationState {

        Log.d(TAG, "onNewTaskConfirmClick...")
        val clickedTask = _appStates.value.taskInInteraction.clickedTask
        val taskBelow = _appStates.value.taskInInteraction.taskBelowClickedTask

        if (clickedTask == null || taskBelow == null) return TaskOperationState.Error(
            operationType = NEW_TASK, taskId = -1, message = "No clickedTask and/or to insert")

        val toInsertNewTaskEntity = convertFormToTaskEntity(taskFormData = newTaskFormData)
        val returnedOperationState = repository.addNewAndUpdateBelow(
            toInsertNewTaskEntity, clickedTask, taskBelow
        )

        updateAppStartAfterNewTaskOperation(returnedOperationState, clickedTask)

        return returnedOperationState
    }


    // ----- Task Editing  ----

    /**
     * Show FullEdit Screen, provide TaskFormData
     * And update App State
     */
    suspend fun onShowFullEditClick() {
        val clickedTask = _appStates.value.taskInInteraction.clickedTask
        if (clickedTask != null) {
            Log.d(TAG, "Show Full Edit Clicked for task: ${clickedTask.name}")

            val initialFormData = TaskFormData(
                id = clickedTask.id,
                syncId = "HI, random string",
                name = clickedTask.name,
                startTime = clickedTask.startTime,
                endTime = clickedTask.endTime,
                notes = clickedTask.notes,
                type = clickedTask.type,
                linkedMainIfHelper = clickedTask.linkedMainIfHelper,

                position = clickedTask.position,
                duration = clickedTask.duration,
                reminder = clickedTask.reminder,
                startDate = clickedTask.startDate,
                isRecurring = clickedTask.isRecurring,
                recurrenceType = clickedTask.recurrenceType,
                recurrenceFrequency = clickedTask.recurrenceFrequency,
                endDate = clickedTask.endDate,
            )

            updateState(
                uiScreen = UiScreen.FullEditing,
                taskOperationState = TaskOperationState.FillingDetails(
                    operationType = EDIT_TASK,
                    formData = initialFormData
                ),
                taskInInteractionUpdater = { taskContext ->
                    taskContext.copy(
                        clickedTask = clickedTask,
                        inEditTask = clickedTask
                    )
                }
            )
        }


    }

    /**
     * Confirm changes after Task editing
     * And update App State
     */
    suspend fun onFullEditConfirm(updatedTaskFormData: TaskFormData) {
        Log.d(
            TAG,
            "onFullEditConfirm Clicked. Id: ${updatedTaskFormData.id}. Name: ${updatedTaskFormData.name}"
        )

        val toUpdateTaskEntity = convertFormToTaskEntity(taskFormData = updatedTaskFormData)
        val returnedOperationState = repository.onEditUpdateTaskCurrentAndBelow(toUpdateTaskEntity)

        updateAppStartAfterEditTaskOperation(returnedOperationState, toUpdateTaskEntity)
    }

    /**
     * Delete a task from the database
     * And update App State
     */
    suspend fun onDeleteTaskConfirmClick(task: TaskEntity) {
        Log.d(TAG, "Confirm task delete clicked...")
        task.let {
            Log.d(TAG, "Deleting task: ${task.name}")
            repository.deleteTask(task)
            updateState(
                taskOperationState = TaskOperationState.Idle,
                uiScreen = UiScreen.Home,
            )
        }
    }

    /**
     * Special cases (Dev/Debugging/Testing)
     */
    fun onDeleteAllClicked() {
        Log.d(TAG, "Deleting all tasks...")
        viewModelScope.launch { repository.deleteAllTasks() }
        Log.d(TAG, "All tasks deleted.")
    }


    // ------- Misc -------

    fun onQuickDaySetupClicked() {
        Log.d(TAG, "Inserting tasks for a quick day setup...")
        val tasks = getBasicTasksList(selectedDate = selectedDate.value)
        viewModelScope.launch {
            try {
                val result = repository.clearOldAndInsertNewTasks(tasks)
                if (result.isSuccess) {
                    Log.d(TAG, "Quick Day setup completed successfully.")
                } else {
                    Log.e(TAG,"Failed to complete Quick Day setup " +
                            "${result.exceptionOrNull()?.message}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected error during quick day setup: ${e.message}")
            }
        }
    }

    fun onInsertSampleRoutineClicked() {
        Log.d(TAG, "Inserting sample tasks...")
        val sampleTasks = getSampleTasksList(selectedDate = selectedDate.value)
        viewModelScope.launch {
            try {
                val result = repository.clearOldAndInsertNewTasks(sampleTasks)
                if (result.isSuccess) {
                    Log.d(TAG, "Sample routine inserted successfully.")
                } else {
                    Log.e(TAG,"Failed to insert sample routine: ${result.exceptionOrNull()?.message}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error when inserting sample routine: ${e.message}")
            }
        }
    }


    // endregion ---------------------------------------------


    // region: ---------- On UI interactions (No data involved) -----------

    /**
     * For dev/debugging reasons
     */
    suspend fun onLogTasksClicked() {
        Log.d(TAG, "**********Logging all tasks***********")
        val allTasksList = withContext(Dispatchers.IO) {
            repository.getAllTasksList()
        }

        // Log each task with a line break between them
        allTasksList.forEach { task ->
            Log.d(TAG, "......")
            Log.d(TAG, "$task")
        }
    }

    suspend fun onMainTasksRequested(): List<TaskEntity> {
        Log.d(TAG, "Main tasks requested...")
        return repository.getAllMainTasks()
    }

    // Handle task click events
    fun onTaskClick(taskClicked: TaskEntity) {
        Log.d(TAG, "Task clicked: ${taskClicked.name}")

        // Some task in FullEdit
        if (_appStates.value.uiScreen is UiScreen.FullEditing) {
            // No changes no matter what the clicked task is
            return // User has to click 'Cancel' Button
        }

        // Some task in quick edit
        if (_appStates.value.uiScreen is UiScreen.QuickEditOverlay) {
            // No changes if clicked task is same as quick edit task
            if (taskClicked == _appStates.value.taskInInteraction.inEditTask) {
                return // no changes are needed
            }

            // Handle case when a different task is clicked
            else {
                updateState(
                    uiScreen = UiScreen.Home,
                    taskOperationState = TaskOperationState.Idle,
                    taskInInteractionUpdater = { taskContext ->
                        taskContext.copy(
                            clickedTask = taskContext.inEditTask,
                            inEditTask = null,
                            taskBelowClickedTask = null
                        )
                    }
                )
            }
        }

        // No Task in either Full or quick Edit Mode
        else {
            updateState(
                uiScreen = UiScreen.Home,
                taskOperationState = TaskOperationState.Idle,
                taskInInteractionUpdater = { taskContext ->
                    taskContext.copy(
                        clickedTask = taskClicked,
                        inEditTask = null,
                        taskBelowClickedTask = null
                    )
                }
            )
        }
    }

    // Show Quick Edit UI for a task
    suspend fun onShowQuickEditClick(taskToEdit: TaskEntity) {
        Log.d(TAG, "Quick edit click for task: ${taskToEdit.name}. ID:${taskToEdit.id}")

        val clickedTaskPosition = _appStates.value.taskInInteraction.clickedTask?.position
        val taskBelowPosition = clickedTaskPosition?.plus(1)
        val taskBelowClickedTask = taskBelowPosition?.let { getTaskAtPosition(it) }

        _scrollToTaskEvent.emit(taskToEdit.id)

        updateState(
            uiScreen = UiScreen.QuickEditOverlay,
            taskOperationState = TaskOperationState.Idle,
            taskInInteractionUpdater = { taskContext ->
                taskContext.copy(
                    clickedTask = taskToEdit,
                    inEditTask = taskToEdit,
                    taskBelowClickedTask = taskBelowClickedTask
                )
            }
        )

    }

    // Show task details
    fun onTaskDetailsClick(task: TaskEntity) {
        Log.d(TAG, "Show task details clicked: ${task.name}")
        updateState(
            uiScreen = UiScreen.DetailsView, // Update as needed
            taskInInteractionUpdater = { taskContext ->
                taskContext.copy(
                    clickedTask = task,
                    showingDetailsTask = task
                )
            }
        )
    }

    fun onShowFinishedTasksView() {
        Log.d(TAG, "Show completed tasks clicked")
        updateState(
            uiScreen = UiScreen.FinishedTasksView, // Update as needed
        )
    }

    fun onTaskLongPress(task: TaskEntity) {
        Log.d(TAG, "Long press on task: ${task.name}")
        updateState(
            uiScreen = UiScreen.LongPressMenu, // Update as needed
            taskInInteractionUpdater = { taskContext ->
                taskContext.copy(
                    clickedTask = task,
                    longPressMenuTask = task
                )
            }
        )
    }

    fun onDismissOrReset(task:TaskEntity? = null) {
        if (task != null) {
            Log.d(TAG, "Dismiss or Reset from task: ${task.name}")
        } else {
            Log.d(TAG, "Dismiss or Reset (no task provided)")
        }

        viewModelScope.launch {
            val newClickedTask = when (_appStates.value.uiScreen) {
                UiScreen.AddingNew -> _appStates.value.taskInInteraction.clickedTask
                UiScreen.FullEditing -> _appStates.value.taskInInteraction.inEditTask
                UiScreen.QuickEditOverlay -> _appStates.value.taskInInteraction.inEditTask
                UiScreen.DetailsView -> _appStates.value.taskInInteraction.showingDetailsTask
                UiScreen.FinishedTasksView -> _appStates.value.taskInInteraction.clickedTask
                UiScreen.Home -> _appStates.value.taskInInteraction.clickedTask
                else -> _appStates.value.taskInInteraction.clickedTask
            }

            updateState(
                uiScreen = UiScreen.Home,
                taskOperationState = TaskOperationState.Idle,
                taskInInteractionUpdater = { taskContext ->
                    taskContext.copy(
                        clickedTask = newClickedTask,
                        longPressMenuTask = null,
                        taskBelowClickedTask = null,
                        inEditTask = null,
                        showingDetailsTask = null
                    )
                },
                oneDriveSyncStatus = OneDriveSyncStatus.Idle
            )
        }
    }

    // Date Picker
    fun onDatePickerClick() {
        Log.d(TAG, "Date picker clicked")
        updateState(
            uiScreen = UiScreen.DatePicker,
        )
    }

    // set the selected Date
    fun onDateChangeClick(date: LocalDate) {
        Log.d(TAG, "Date changed to: $date")
        _selectedDate.value = date  // Update the selected date in the ViewModel
        updateState(
            uiScreen = UiScreen.Home,
        )
    }

    suspend fun setUiStateToDefault() {
        viewModelScope.launch {
            val firstTask = getFirstTask()
            updateState(
                uiScreen = UiScreen.Home, // Update as needed
                taskOperationState = TaskOperationState.Idle,
                taskInInteractionUpdater = { taskContext ->
                    taskContext.copy(
                        clickedTask = firstTask,
                        inEditTask = null,
                        latestTasks = emptyList(),
                        taskBelowClickedTask = null
                    )
                }
            )
        }
    }


    // endregion


    // region: ------ OneDrive SignIn, SignOut, and Sync  ------

    /**
     * Start Signing in Process for OneDrive.
     * Calls signIn function of MSAL class.
     */
    fun onSignInClick(activity: Activity) {
        Log.d(TAG, "OneDrive Sign-in button clicked.")
        viewModelScope.launch {
            try {
                updateState(
                    msalAuthState = MsalAuthState(
                        signInStatus = SignInStatus.SigningIn
                    ),
                    oneDriveSyncStatus = OneDriveSyncStatus.Idle
                )

                // Attempt to sign in
                val result = msalApp.signIn(activity)

                Log.d(TAG, "Sign-in result: $result")

                // Update state if sign-in is successful
                updateState(
                    msalAuthState = MsalAuthState(
                        username = result.account.username,
                        profileImageUrl = msalApp.getProfileImageUrl(),
                        signInStatus = SignInStatus.SignedIn
                    ),
                    oneDriveSyncStatus = OneDriveSyncStatus.Idle
                )

                Log.d(TAG, "Sign-in successful for ${result.account.username}")

            } catch (e: Exception) {

                Log.e(TAG, "Sign-in failed", e)
                updateState(
                    msalAuthState = MsalAuthState(
                        signInStatus = SignInStatus.Error
                    ),
                    oneDriveSyncStatus = OneDriveSyncStatus.Error("Sign-in failed: ${e.message}")
                )
            }
        }
    }

    /**
     * Start OneDrive Sync Process
     * Calls syncTasksFromOneDrive func of AppRepository
     */
    fun onSyncButtonClick(context: Context) {
        Log.d(TAG, "Syncing tasks from OneDrive...")
        viewModelScope.launch {
            try {
                updateState(
                    oneDriveSyncStatus = OneDriveSyncStatus.Syncing
                )

                // Perform the sync
                val authResult = msalApp.signIn(context as Activity)
                repository.syncTasksFromOneDrive(authResult, context)

                updateState(
                    oneDriveSyncStatus = OneDriveSyncStatus.Success
                )
                Log.d(TAG, "Task sync successful.")
            } catch (e: Exception) {
                Log.e(TAG, "Task sync failed", e)
                updateState(
                    oneDriveSyncStatus = OneDriveSyncStatus.Error("Sync failed: ${e.message}")
                )
            }
        }
    }

    fun onSignOutClick(activity: Activity) {
        Log.d(TAG, "Sign-out initiated.")
        viewModelScope.launch {
            try {
                updateState(
                    msalAuthState = MsalAuthState(
                        signInStatus = SignInStatus.SigningIn // Indicating sign-out is in progress
                    ),
                    oneDriveSyncStatus = OneDriveSyncStatus.Syncing
                )

                // Perform sign-out
                msalApp.signOut {
                    Log.d(TAG, "Sign-out successful.")
                    updateState(
                        msalAuthState = MsalAuthState(
                            signInStatus = SignInStatus.Idle
                        ),
                        oneDriveSyncStatus = OneDriveSyncStatus.Idle
                    )
                    Toast.makeText(activity, "Signed out successfully", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Sign-out failed", e)
                updateState(
                    oneDriveSyncStatus = OneDriveSyncStatus.Error("Sign-out failed: ${e.message}"),
                    msalAuthState = MsalAuthState(
                        signInStatus = SignInStatus.Error
                    )
                )
                Toast.makeText(activity, "Failed to sign out: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }


    // endregion ---------------------------------------------


    // region: ---------- Helpers/Private Functions -------- //

    /**
     * Helper function to create a TaskEntity from TaskFormData
      */
    private fun convertFormToTaskEntity(
        taskFormData: TaskFormData,
        taskId: Int = taskFormData.id  // Default to taskFormData's ID if not provided
    ): TaskEntity {
        Log.d(TAG, "Converting TaskFormData to TaskEntity for task ${taskFormData.name}. Id:${taskFormData.id}")

        val task = TaskEntity(
            id = taskId,
            syncId = requireNotNull(taskFormData.syncId) {"syncId is required"},
            position = requireNotNull(taskFormData.position) { "position is required" },
            name = requireNotNull(taskFormData.name) { "name is required" },

            startTime = requireNotNull(taskFormData.startTime) { "startTime is required" },
            endTime   = requireNotNull(taskFormData.endTime)   { "endTime is required" },
            duration  = taskFormData.duration ?: 1L,

            startDate = requireNotNull(taskFormData.startDate) { "startDate is required" },
            endDate   = requireNotNull(taskFormData.endDate)   { "endDate is required" },

            reminder = requireNotNull(taskFormData.reminder) { "reminder is required" },
            type     = taskFormData.type ?: TaskTypes.BASICS,
            notes    = taskFormData.notes ?: "",

            linkedMainIfHelper = taskFormData.linkedMainIfHelper,

            isRecurring = taskFormData.isRecurring,
            recurrenceType = taskFormData.recurrenceType,
            recurrenceFrequency = taskFormData.recurrenceFrequency
        )
        return task
    }

    /**
     * Called from init
     * As soon as view model initializes, this function is called
     */
    private suspend fun getMsalAndUpdateSignInState() {
        Log.d(TAG, "Getting/Refreshing MSAL auth state...")

        try {
            // Step 0: fetch account (IO)
            val account = withContext(Dispatchers.IO) { msalApp.getCurrentAccount() }

            if (account == null) {
                Log.d(TAG, "getMsalAndUpdateSignInState(): No account found.")
                updateAppStatesAfterGettingMsal(account)
                return
            }

            // Step 1: immediate UI feedback when account found (signed in, avatar pending)
            val expectedUsername = account.username
            Log.d(TAG, "Account found: $expectedUsername (avatar pending)")
            updateAppStatesAfterGettingMsal(account, expectedUsername)

            // Step 2: fetch avatar without blocking step 1
            val photoUrl = try {
                withContext(Dispatchers.IO) { msalApp.getProfileImageUrl() }
            }
            catch (ce: CancellationException) {
                Log.e(TAG, "Cancellation Exception when getting ProfileImage: $ce ")
                throw ce
            }
            catch (exception: Exception) {
                Log.e(TAG, "Exception when getting ProfileImage: $exception ")
                null // avatar failure shouldn't flip auth to Error
            }


            // Before updating with Profile Image URL, check if it's the same user
            val current = _appStates.value.msalAuthState
            val isSameUser = current.signInStatus == SignInStatus.SignedIn &&
                    current.username == expectedUsername

            if (isSameUser && photoUrl != null) {
                updateAppStatesAfterGettingMsal(account, expectedUsername, photoUrl)
                Log.d(TAG, "Avatar loaded for $expectedUsername")
            } else {
                Log.d(TAG, "Avatar load skipped (stale or null): expected=$expectedUsername, current=${current.username}")
            }

        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching MSAL account", e)
            updateState(
                msalAuthState = MsalAuthState(
                    username = "",
                    profileImageUrl = null,
                    signInStatus = SignInStatus.Error
                ),
                oneDriveSyncStatus = OneDriveSyncStatus.Error(
                    "Error fetching account: ${e.message ?: e.javaClass.simpleName}"
                )
            )
        }
    }

    private fun updateState(
        uiScreen: UiScreen? = null,
        taskInInteractionUpdater: (TaskInInteraction) -> TaskInInteraction = { it },
        taskOperationState: TaskOperationState? = null,
        msalAuthState: MsalAuthState? = null,
        oneDriveSyncStatus: OneDriveSyncStatus? = null,
    ) {
        _appStates.update { currentState ->
            currentState.copy(
                uiScreen = uiScreen ?: currentState.uiScreen,
                taskInInteraction = taskInInteractionUpdater(currentState.taskInInteraction),
                taskOperationState = taskOperationState ?: currentState.taskOperationState,
                msalAuthState = msalAuthState ?: currentState.msalAuthState,
                oneDriveSyncStatus = oneDriveSyncStatus ?: currentState.oneDriveSyncStatus,
            )
        }
    }

    private fun updateAppStatesAfterGettingMsal(
        account: IAccount? = null,
        expectedUsername: String? = null,
        photoUrl: String? = null,
    ) {
        // When no Msal account is found.
        if (account == null) {
            updateState(
                msalAuthState = MsalAuthState(
                    username = "",
                    profileImageUrl = null,
                    signInStatus = SignInStatus.Idle
                ),
                oneDriveSyncStatus = OneDriveSyncStatus.Idle
            )
        }

        // When Msal Account found and there's a username
        if (expectedUsername != null) {
            updateState(
                msalAuthState = MsalAuthState(
                    username = expectedUsername,
                    profileImageUrl = null, // intentionally empty for now
                    signInStatus = SignInStatus.SignedIn
                ),
                oneDriveSyncStatus = OneDriveSyncStatus.Idle
            )
        }

        // Update State when Photo URL is fetched
        if (expectedUsername != null) {
            val current = _appStates.value.msalAuthState
            updateState(msalAuthState = current.copy(profileImageUrl = photoUrl))
        }
    }

    private fun updateAppStateForMsalAtInit() {
        // show "Signing in..." while MSAL warms up
        updateState(
            msalAuthState = MsalAuthState(signInStatus = SignInStatus.SigningIn),
            oneDriveSyncStatus = OneDriveSyncStatus.Idle
        )
    }

    private suspend fun updateAppStartAfterNewTaskOperation(
        returnedOperationState: TaskOperationState,
        clickedTask: TaskEntity
    ) {
        Log.d(TAG, "Updating States after New Task Operation...")

        when (returnedOperationState) {

            is TaskOperationState.Error -> {
                Log.d(TAG, "Task could not be added. Error message: ${returnedOperationState.message}")
                updateState(
                    taskOperationState = returnedOperationState,
                    uiScreen = UiScreen.Home,
                    taskInInteractionUpdater = { taskContext ->
                        taskContext.copy(clickedTask = clickedTask)
                    }
                )
            }

            is TaskOperationState.Success -> {
                Log.d(TAG, "Task confirmed successfully with ID: ${returnedOperationState.taskId}")
                val newTask = getTaskById(returnedOperationState.taskId)

                updateState(
                    taskOperationState = returnedOperationState,
                    uiScreen = UiScreen.Home,
                    taskInInteractionUpdater = { taskContext ->
                        taskContext.copy(
                            clickedTask = clickedTask,
                            latestTasks = taskContext.latestTasks + listOfNotNull(newTask)
                        )
                    }
                )
            }

            else -> {
                Log.e(TAG, "Error in taskOperationState after adding a new task,")
            }
        }
    }

    // Updating State after task edit
    private suspend fun updateAppStartAfterEditTaskOperation(
        returnedOperationState: TaskOperationState,
        toUpdateTaskEntity: TaskEntity
    ) {
        Log.d(TAG, "Updating States after New Task Operation...")

        when (returnedOperationState) {

            is TaskOperationState.Error -> {
                Log.d(TAG, "Task could not be updated. Error message: ${returnedOperationState.message}")
                updateState(
                    taskOperationState = returnedOperationState,
                    uiScreen = UiScreen.Home,
                    taskInInteractionUpdater = { taskContext ->
                        taskContext.copy(
                            clickedTask = toUpdateTaskEntity,
                        )
                    }

                )
            }

            is TaskOperationState.Success -> {
                Log.d(TAG, "Task confirmed successfully with ID: ${returnedOperationState.taskId}")
                val updatedTask = getTaskById(returnedOperationState.taskId)
                updateState(
                    taskOperationState = returnedOperationState,
                    uiScreen = UiScreen.Home,
                    taskInInteractionUpdater = { taskContext ->
                        taskContext.copy(
                            clickedTask = updatedTask,
                            latestTasks = taskContext.latestTasks + listOfNotNull(updatedTask)
                        )
                    }
                )
            }

            else -> {
                Log.e(TAG, "Error in taskOperationState after adding a new task,")
            }
        }
    }


    // ------------ Task Getters  ----------- //

    private suspend fun getTaskAtPosition(taskPosition: Int): TaskEntity? {
        return repository.getTaskAtPosition(taskPosition)
    }

    private suspend fun getTaskById(taskId: Int): TaskEntity? {
        return repository.getTaskById(taskId)
    }

    private suspend fun getFirstTask(): TaskEntity? {
        val firstTask = repository.getTaskAtPosition(1)
        return firstTask
    }

    // endregion-------------------------------------------------


    // region: ---------------------- Task Completion Handling -------------------------

    // Flow for task completions
    private val _taskCompletions = MutableStateFlow<List<TaskCompletionHistory>>(emptyList())
    val taskCompletions: StateFlow<List<TaskCompletionHistory>> = _taskCompletions.asStateFlow()

    // Load task completions into the flow
    fun loadTaskCompletions() {
        Log.d(TAG, "Loading task completions...")
        viewModelScope.launch {
            _taskCompletions.value = repository.getTasksWithCompletionStatus()
        }
    }

    // endregion
}
