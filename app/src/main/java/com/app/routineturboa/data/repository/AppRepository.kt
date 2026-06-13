package com.app.routineturboa.data.repository

import android.content.Context
import android.util.Log
import androidx.room.Room
import com.app.routineturboa.core.dbutils.DbConstants
import com.app.routineturboa.data.room.AppDao
import com.app.routineturboa.data.room.entities.TaskCompletionEntity
import com.app.routineturboa.data.room.entities.TaskEntity
import com.app.routineturboa.data.room.TaskCompletionHistory
import com.app.routineturboa.data.room.entities.NonRecurringTaskDateEntity
import com.app.routineturboa.core.dbutils.RecurrenceType
import com.app.routineturboa.core.dbutils.RoutineTurboTypeConverters.stringToDate
import com.app.routineturboa.core.dbutils.RoutineTurboTypeConverters.stringToTime
import com.app.routineturboa.core.models.TaskOperationState
import com.app.routineturboa.core.models.TaskOperationType.EDIT_TASK
import com.app.routineturboa.core.models.TaskOperationType.NEW_TASK
import com.app.routineturboa.data.onedrive.OneDriveData
import com.app.routineturboa.data.onedrive.OneDriveManager
import com.app.routineturboa.data.onedrive.toTaskEntity
import com.microsoft.identity.client.IAuthenticationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import javax.inject.Inject


// region Tune log verbosity without editing call sites.
private const val TAG = "src AppRepository"
private const val LOG_PIPELINE_EVENTS = true           // high-level pipeline logs
private const val LOG_DAO_TIMING = true                // timing for DAO queries
private const val LOG_PER_TASK_DECISIONS = false       // VERY noisy; enable only when debugging logic
private const val LOG_RECURRING_REASONING = true      // logs inside recurring rule evaluation

// endregion


class AppRepository @Inject constructor(
    private val appDao: AppDao
) {
    // region:----------------- TasksByDate StateFlow -----------------

    // Flow to observe all tasks
    val allTasks: Flow<List<TaskEntity>> = appDao.getAllTasks()  // appDao flow

    /**
     * Returns a live `Flow<List<TaskEntity>>` of tasks that occur on the given [date].
     *
     * Data sources involved:
     * - `allTasks`: a hot `Flow<List<TaskEntity>>` of every task, ordered by `position ASC`.
     * - `appDao.getNonRecurringTaskIdsForDate(date)`: one DB query that returns **only** IDs of
     *   non-recurring tasks that are explicitly scheduled for [date] in the `task_dates` table.
     *
     * How the flow transforms:
     * 1) `map` step runs whenever `allTasks` emits:
     *    - Fetch all non-recurring IDs for [date] **once** (single DAO call).
     *    - Iterate the full task list:
     *      * If a task is non-recurring → include it when its ID is in that set.
     *      * If a task is recurring → include it when `isRecurringOnDate(date, task)` returns true.
     *    - Build a new list preserving source order (the DAO query already orders by `position`).
     *
     * Threading:
     * - `.flowOn(Dispatchers.IO)` ensures the `map` block (DAO + iteration) runs on the IO dispatcher.
     *   This keeps DB I/O and the per-emission filtering off the main thread.
     *
     * Emission behavior:
     * - `.distinctUntilChanged()` suppresses re-emissions when the resulting list is equal to the
     *   previously emitted list (helps avoid redundant UI recompositions).
     *
     * Notes on correctness:
     * - The recurrence logic is **pure** (no DB I/O). Non-recurring membership is decided entirely by
     *   the fetched ID set for [date].
     * - If a task’s `startDate` is null, this code treats **“today”** as the start (see `isRecurringOnDate`).
     *   That makes the rule date-dependent; consider persisting a real start date to avoid ambiguity.
     */
    fun getTasksByDate(date: LocalDate): Flow<List<TaskEntity>> =
        allTasks
            .map { tasks ->
                // --- Optional high-level pipeline logging
                if (LOG_PIPELINE_EVENTS) {
                    Log.d(TAG, "getTasksByDate[$date] — source emitted ${tasks.size} tasks")
                }

                // --- One suspend
                val tDaoStart = System.nanoTime()

                // suspend DAO query for OneTime tasks on [date]
                val nonRecTaskIds = appDao.getNonRecTaskIdsForDate(date).toSet() // .toSet is for speed
                if (LOG_DAO_TIMING) {
                    val ms = (System.nanoTime() - tDaoStart) / 1_000_000
                    Log.d(TAG, "Fetched one time tasks (size=${nonRecTaskIds.size}) in ${ms}ms")
                }

                // --- Filter tasks into the output list, preserving order
                val out = ArrayList<TaskEntity>(tasks.size)
                for (t in tasks) {
                    val include =
                        // if task is non-recurring
                        if (t.isRecurring == false) {
                            // Non-recurring: appear only if there is a row for [date] in task_dates
                            val present = nonRecTaskIds.contains(t.id)
                            if (LOG_PER_TASK_DECISIONS) {
                                Log.d(
                                    TAG,
                                    "Task#${t.id} '${t.name}' [non-recurring] → presentOnDate=$present"
                                )
                            }
                            present
                        } else {
                            // Recurring: evaluate pure rule; no DB access here
                            val present = isRecurringOnDate(date, t)
                            if (LOG_PER_TASK_DECISIONS) {
                                Log.d(
                                    TAG,
                                    "Task#${t.id} '${t.name}' [recurring ${t.recurrenceType} every ${t.recurrenceFrequency ?: 1}] → presentOnDate=$present"
                                )
                            }
                            present
                        }

                    if (include) out += t
                }

                if (LOG_PIPELINE_EVENTS) {
                    Log.d(TAG, "getTasksByDate[$date] — emitting ${out.size} tasks after filter")
                }
                out
            }
            // Ensure the DAO call and filtering work happen on IO
            .flowOn(Dispatchers.IO)
            // Avoid redundant emissions if the list content hasn't changed
            .distinctUntilChanged()

    /**
     * Determines whether a **recurring** [queriedTask] should be shown on [queriedDate].
     *
     * This function is *pure* (no database calls):
     * - It reads fields on [queriedTask]: `startDate`, `endDate`, `recurrenceType`, `recurrenceFrequency`.
     * - It rejects dates outside the inclusive window `[startDate, endDate]`.
     * - Otherwise, it computes the number of whole units (days/weeks/months/years) between `startDate`
     *   and `targetDate`, and checks whether that count is a multiple of the interval.
     *
     * Field handling details:
     * - `startDate`:
     *   - If null, falls back to `LocalDate.now()`. This makes eligibility depend on the *current* day
     *     when the check runs. Persisting a real start date is usually clearer.
     * - `endDate`:
     *   - If null, we treat it as open-ended by substituting `targetDate.plusYears(100)`. This means
     *     most checks will pass the "within window" gate unless an explicit end date is set.
     * - `recurrenceFrequency`:
     *   - If null, defaults to 1 (every unit).
     * - `recurrenceType`:
     *   - DAILY: uses whole days between start and target
     *   - WEEKLY: uses whole weeks
     *   - MONTHLY: uses whole calendar months
     *   - YEARLY: uses whole calendar years
     *   - CUSTOM: currently treated as DAILY units (placeholder)
     *
     * Returns:
     * - `true` if the task should appear on [queriedDate] according to its recurrence settings.
     * - `false` otherwise.
     */
    private fun isRecurringOnDate(queriedDate: LocalDate, queriedTask: TaskEntity): Boolean {
        val start = queriedTask.startDate
        val end = queriedTask.endDate

        // Guard 1: queriedDate must lie within the window [start, end]
        if (queriedDate.isBefore(start) || queriedDate.isAfter(end)) {
            if (LOG_RECURRING_REASONING) {
                Log.d(TAG, "Queried Task (ID:${queriedTask.id}, '${queriedTask.name}' outside the date range")
            }
            return false
        }

        // Interval defaults to 1 (every unit)
        val interval = queriedTask.recurrenceFrequency ?: 1

        // Compute how many whole units have elapsed since start
        val steps = when (queriedTask.recurrenceType) {
            RecurrenceType.DAILY   -> ChronoUnit.DAYS.between(start, queriedDate)
            RecurrenceType.WEEKLY  -> ChronoUnit.WEEKS.between(start, queriedDate)
            RecurrenceType.MONTHLY -> ChronoUnit.MONTHS.between(start, queriedDate)
            RecurrenceType.YEARLY  -> ChronoUnit.YEARS.between(start, queriedDate)
            RecurrenceType.CUSTOM  -> ChronoUnit.DAYS.between(start, queriedDate) // current placeholder
            else -> {
                return false
            }
        }

        // Rule: we include the start date itself (steps == 0), and then every Nth unit.
        val include = (steps % interval) == 0L

        if (LOG_RECURRING_REASONING) {
            Log.d(
                TAG,
                "---isRecurringOnDate:" +
                        "Task#${queriedTask.id} '${queriedTask.name}' " +
                        "type=${queriedTask.recurrenceType}, interval=$interval, " +
                        "start=$start, target=$queriedDate, steps=$steps → include=$include"
            )
        }

        return include
    }

    // Check if a task occurs on a given date based on recurrence or specific date
    private suspend fun isTaskOnDate(targetDate: LocalDate, taskEntity: TaskEntity): Boolean {
        // If task is one-time (non recurring), simply check the TASK_DATES_TABLE
        if (taskEntity.isRecurring == false) {
            Log.d(TAG, "Task is not recurring, checking TaskDatesEntity")
            return isOneTimeTaskOnDate(taskEntity.id, targetDate)
        }

        // if task is recurring...

        val startDate = getStartDate(taskEntity)
        val endDate = taskEntity.endDate  // if not set, treat as far in the future from targetDate

        // Quick guard: targetDate must be before within [startDate, endDate].
        // if before startDate, task is in the future date
        // if after endDate, task was in the past
        if (targetDate.isBefore(startDate) || targetDate.isAfter(endDate)) {
            return false
        }

        val recurrenceFrequency = taskEntity.recurrenceFrequency ?: 1

        // Count whole "units" of time from startDate to targetDate based on the interval/frequency.
        // Example: DAILY/WEEKLY/MONTHLY/YEARLY recurrence would have days/weeks/months/years units between.
        val timeUnitsBetweenStartAndTargetDate = when (taskEntity.recurrenceType) {
            RecurrenceType.DAILY -> ChronoUnit.DAYS.between(startDate, targetDate)
            RecurrenceType.WEEKLY  -> ChronoUnit.WEEKS.between(startDate, targetDate)
            RecurrenceType.MONTHLY -> ChronoUnit.MONTHS.between(startDate, targetDate)
            RecurrenceType.YEARLY -> ChronoUnit.YEARS.between(startDate, targetDate)
            RecurrenceType.CUSTOM -> ChronoUnit.DAYS.between(startDate, targetDate)  // 'CUSTOM' is placeholder
            else -> return false
        }

        // Task occurs on targetDate when the days/weeks/months since startDate is an exact multiple of interval.
        // interval=3 → counts 0,3,6,9… match (start date counts as 0).
        return timeUnitsBetweenStartAndTargetDate % recurrenceFrequency == 0L
    }


    // Get the start date of the task.
    private fun getStartDate(task: TaskEntity): LocalDate {
        return task.startDate
    }

    // Check if a non-recurring task exists for the given date in TaskDatesEntity.
    private suspend fun isOneTimeTaskOnDate(taskId: Int, date: LocalDate): Boolean {
        Log.d(TAG, "Checking non-recurring. taskID: $taskId. Date: $date")

        val isTrue = appDao.isNonRecurringTaskOnThisDate(taskId, date)
        Log.d(TAG, "this task exists on this date? $isTrue...")

        return isTrue
    }

    // endregion


    // region: ------------- Database Operations (Add, update, Delete) ------------- //

    suspend fun addNewAndUpdateBelow(
        newTaskToInsert: TaskEntity,
        clickedTask: TaskEntity,
        taskBelow: TaskEntity,
    ): TaskOperationState {
        Log.d(TAG, "Starting the transaction for new Task operations in Repository...")

        return try {
            runAsTransaction {
                Log.d(TAG, "Original clickedTask: ID=${clickedTask.id}, Name=${clickedTask.name}, Position=${clickedTask.position}")
                Log.d(TAG, "newTaskToInsertData: Name=${newTaskToInsert.name}, Position=${newTaskToInsert.position}. ID not yet generated.")

                // Step 1: Before insertion, increment Positions starting from TaskToShift-Before-Insertion
                val taskBelowBeforeNewInsertionPosition = taskBelow.position
                incrementTasksPositionBelow(taskBelowBeforeNewInsertionPosition)

                // step 2: Update TaskBelow-After-Insertion (position is already incremented above)
                // Now the initialTaskBelow is updated with new position. So get the updated Entity.
                // Unsure if this is needed. Because initially it was thought that,
                // ... updating position would alter the task. But it does not. ID remains same.
                // So updatedTaskBelow is the same as initial Task Below, even though....
                // .... during the process, initial taskBelow's position has updated.
                // Let's keep the updated one for now.
                val updatedTaskBelow =  getTaskById(taskBelow.id)
                Log.d(TAG, "newTaskBelowAfterInsertion: ID: ${updatedTaskBelow?.id}. Name:${updatedTaskBelow?.name}. Position: ${updatedTaskBelow?.position}")

                // Now update it's startTime and duration.
                // Unsure how these checks (let and if) matter before updating task Below
                newTaskToInsert.endTime.let {
                    if (updatedTaskBelow != null) {
                        updateTaskBelowAfterInsertion(updatedTaskBelow, it)
                    }
                }

                // Step 2: Insert the new task (already has provided position clickedTask.position+1)
                val newTaskId = appDao.safeInsertTask(newTaskToInsert)
                Log.d(TAG, "New Task '${newTaskToInsert.name}' Added Successfully. ID: ${newTaskId}.")

                Log.d(TAG, "Transaction Complete: Committing transaction and creating TaskOperationState.Success")

                // Return the custom data class wrapped in Result
                TaskOperationState.Success(
                    operationType = NEW_TASK,
                    taskId = newTaskId.toInt(),
                    message = "New Task '${updatedTaskBelow?.name}' Added Successfully. ID: ${updatedTaskBelow?.id}.")
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error in beginNewTaskOperations", e)
            TaskOperationState.Error(
                operationType = NEW_TASK,
                taskId = -1,
                message = "Error when inserting new task '${newTaskToInsert.name}'"
            )
        }
    }

    // Update Position, StarTime, Duration of Task-To-Shift
    private suspend fun updateTaskBelowAfterInsertion(
        taskToShift: TaskEntity, newTaskEndTime: LocalTime
    ): TaskEntity {
        Log.d(TAG, "Updating the Shifted Task startTime, and duration.")

        // newTaskEndTime will be the new startTime of the taskToShift
        val newStartTimeTaskToShift = newTaskEndTime

        if (
            taskToShift.endTime != null &&
            taskToShift.duration != null &&
            taskToShift.position != null
        ) {
            val durationDifference = taskToShift.endTime.until(
                newStartTimeTaskToShift, ChronoUnit.MINUTES
            )
            val newDuration = (taskToShift.duration - durationDifference)
            val updatedTaskBelow = taskToShift.copy(
                startTime = newTaskEndTime,
                duration = newDuration,
            )

            // Update taskBelow in the database
            appDao.updateTask(updatedTaskBelow)

            Log.d(TAG, "Updated taskBelow: startTime=${updatedTaskBelow.startTime}, duration=${updatedTaskBelow.duration}, position=${updatedTaskBelow.position}")

            return updatedTaskBelow

        } else {
            Log.e(TAG, "Invalid duration calculated for task below.")
            throw Exception("Invalid duration calculated for task below.")
        }
    }

    // Increment the position of all tasks below the reference task.
    private suspend fun incrementTasksPositionBelow(startingPosition: Int) {
        try {
            val startingTask = getTaskAtPosition(startingPosition)
            Log.d(TAG, "Calling Dao's incrementPositionBelow. startingTask:$startingTask." +
                    "position: $startingPosition")
            appDao.incrementPositionsBelow(startingPosition)

        } catch (e: Exception) {
            Log.e(TAG, "Error incrementing task positions below reference task", e)
        }
    }


    // Update a task and adjust the next task.
    suspend fun onEditUpdateTaskCurrentAndBelow(taskToEdit: TaskEntity): TaskOperationState {
        return try {
            // If the current task is the last one, update only taskToEdit
            if (isTaskLast(taskToEdit)) {
                Log.d(TAG, "Current task is the last one, updating the task only.")
                updateTask(taskToEdit)

                TaskOperationState.Success(
                    operationType = EDIT_TASK,
                    taskId = taskToEdit.id,
                    message = "Updated the last task successfully."
                )
            }

            // Get the task below the current task based on position
            val taskBelow = taskToEdit.position?.let { getNextTask(it) }

            // If taskBelow is null, update only taskToEdit
            if (taskBelow == null) {
                Log.d(TAG, "No task below found, updating the task only.")
                updateTask(taskToEdit)
                TaskOperationState.Success(
                    operationType = EDIT_TASK,
                    taskId = taskToEdit.id,
                    message = "Updated the task successfully (no Task Below was found)."
                )

            } else {
                Log.d(TAG, "Task below found, updating both tasks.")
                // Calculate the duration between taskToEdit's end time and taskBelow end time
                val durationBetween = Duration.between(taskToEdit.endTime, taskBelow.endTime).toMinutes()
                val updatedTaskBelow = taskBelow.copy(duration = durationBetween, startTime = taskToEdit.endTime)

                // Update both tasks within a transaction
                runAsTransaction {
                    updateTask(taskToEdit)
                    updateTask(updatedTaskBelow)
                }
                TaskOperationState.Success(
                    operationType = EDIT_TASK,
                    taskId = taskToEdit.id,
                    message = "Updated the task and the task below successfully."
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error updating task and adjusting next", e)
            TaskOperationState.Success(
                operationType = EDIT_TASK,
                taskId = -1,
                message = "Task updated failed. $e"
            )
        }
    }


    suspend fun clearOldAndInsertNewTasks(tasks: List<TaskEntity>): Result<Boolean> {
        return try {
            // Run the following as a single transaction
            runAsTransaction {
                // Step 1: Delete existing tasks
                appDao.deleteAllTasks()

                // Step 2: Insert demo tasks
                tasks.forEach { task ->
                    val result = appDao.safeInsertTask(task)
                    if (result == -1L) {
                        throw Exception("Failed to insert task: ${task.name}")
                    }
                }
            }
            Result.success(true) // Return success if the transaction completes without exceptions
        } catch (e: Exception) {
            Log.e(TAG, "Error inserting demo tasks in transaction: ${e.message}")
            Result.failure(e) // Return failure if an exception occurs
        }
    }

    // Insert task on Task dates
    private suspend fun insertInNonRecurringTaskEntity(taskId: Int, date: LocalDate) {
        val nonRecurringTaskDateEntity = NonRecurringTaskDateEntity(
            taskId = taskId,
            taskDate = date
        )

        appDao.insertInNonRecurringTaskEntity(nonRecurringTaskDateEntity)
    }

    // endregion


    // region:------------ Task Retrieval and filtering ----------------

    // function to get the task at the specified position
    suspend fun getTaskAtPosition(position: Int): TaskEntity? {
        return appDao.getTaskAtPosition(position)
    }

    // Function to retrieve taskEntity based on taskID
    suspend fun getTaskById(taskId: Int): TaskEntity? {
        return appDao.getTaskEntityById(taskId)
    }

    // Function to get the next task, also perform the `isTaskLast` check
    private suspend fun getNextTask(referenceTaskPosition: Int): TaskEntity? {
        val nextTask = appDao.getTaskAtPosition(referenceTaskPosition + 1)
        return nextTask
    }

    // Function to check if a task is the last in the list
    suspend fun isTaskLast(task: TaskEntity): Boolean {
        // Use the DAO to check if there's any task with a position greater than the current task
        return task.position.let { appDao.getTasksCountWithPositionGreaterThan(it) } == 0
    }

    suspend fun getTaskName(taskId: Int): String? {
        return appDao.getTaskName(taskId)
    }

    suspend fun getAllTasksList(): List<TaskEntity> {
        return appDao.getAllTasksList()
    }

    suspend fun getAllMainTasks(): List<TaskEntity> {
        return appDao.getAllMainTasks()
    }
    // endregion


    // region:------------------------- Sync Operations -------------------------

    // Repository
    suspend fun syncTasksFromOneDrive(authResult: IAuthenticationResult, context: Context) {
        val oneDriveManager = OneDriveManager.fromAuthResult(authResult)
        val dbPath: File = oneDriveManager.downloadFromOneDrive(context)
            ?: throw IllegalStateException("OneDrive DB not found or download failed")
        Log.d(TAG, "Downloaded OneDrive DB to $dbPath")

        checkpointWal(dbPath)
        debugTableInfo(dbPath)

        // **Force a fresh copy** from source into temporary import_tmp.db
        val tempDbFile = "temp_onedrive_db.db"
        nukeOldImportDb(context, tempDbFile)
        debugInspectSqlite(dbPath)

        val extDb = Room.databaseBuilder(context, OneDriveData::class.java, tempDbFile)
            .createFromFile(dbPath)
            .build()
        try {
            Log.d(TAG, "Importing tasks from OneDrive")
            val rows = extDb.extDao().getAll()
            val entities = rows.map { row -> row.toTaskEntity(::stringToTime, ::stringToDate) }
            Log.d(TAG, "Importing ${entities.size} tasks from OneDrive")
            appDao.upsertTasks(entities)
        } finally {
            extDb.close()
        }
    }

    private fun nukeOldImportDb(context: Context, tempDbFile: String) {
        val base = context.getDatabasePath(tempDbFile)
        val wal  = File(base.parentFile, "$tempDbFile-wal")
        val shm  = File(base.parentFile, "$tempDbFile-shm")
        listOf(base, wal, shm).forEach { f ->
            if (f.exists()) {
                Log.d(TAG, "Deleting stale import DB piece: ${f.absolutePath}")
                f.delete()
            }
        }
    }

    private fun debugTableInfo(dbFile: File) {
        val db = android.database.sqlite.SQLiteDatabase.openDatabase(
            dbFile.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY
        )
        db.rawQuery("SELECT sql FROM sqlite_master WHERE type='table' AND name='tasks_table'", null).use {
            if (it.moveToFirst()) Log.d("Schema", it.getString(0))
        }
        db.rawQuery("PRAGMA table_info(tasks_table)", null).use {
            while (it.moveToNext()) {
                val cid = it.getInt(0)
                val name = it.getString(1)
                val type = it.getString(2)
                val notnull = it.getInt(3)
                val dflt = it.getString(4)
                val pk = it.getInt(5)
                Log.d("Schema", "cid=$cid name=$name type=$type notnull=$notnull dflt=$dflt pk=$pk")
            }
        }
        db.close()
    }

    private fun debugInspectSqlite(dbPath: File) {
        try {
            val db = android.database.sqlite.SQLiteDatabase.openDatabase(
                dbPath.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            )
            db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name;", null).use { c ->
                while (c.moveToNext()) {
                    Log.d(TAG, "Table: ${c.getString(0)}")
                }
            }
            // Replace with your actual table name if DbConstants is wrong
            db.rawQuery("SELECT COUNT(*) FROM ${com.app.routineturboa.core.dbutils.DbConstants.TASKS_TABLE};", null).use { c ->
                if (c.moveToFirst()) {
                    Log.d(TAG, "Row count in ${DbConstants.TASKS_TABLE}: ${c.getLong(0)}")
                }
            }
            db.rawQuery("PRAGMA journal_mode;", null).use { c ->
                if (c.moveToFirst()) Log.d(TAG, "journal_mode=${c.getString(0)}")
            }
            db.close()
        } catch (e: Exception) {
            Log.w(TAG, "DB inspect failed: ${e.message}")
        }
    }

    // Repository (right after you get dbPath from manager)
    private fun checkpointWal(dbPath: File) {
        try {
            val db = android.database.sqlite.SQLiteDatabase.openDatabase(
                dbPath.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READWRITE
            )
            db.rawQuery("PRAGMA wal_checkpoint(FULL);", null).use { /* no-op */ }
            db.close()
            Log.d(TAG, "Checkpointed WAL for ${dbPath.absolutePath}")
        } catch (e: Exception) {
            Log.w(TAG, "Could not checkpoint WAL (continuing): ${e.message}")
        }
    }


    // endregion


    // region: ------------------------- Task Utilities -------------------------


    private suspend fun updateTask(task: TaskEntity) {
        Log.d(TAG, "Updating task: ${task.name} (id:${task.id})")
        appDao.updateTask(task)
    }

    // Delete a task.
    suspend fun deleteTask(task: TaskEntity) {
        appDao.deleteTask(task)
    }

    // Delete all tasks.
    suspend fun deleteAllTasks() {
        appDao.deleteAllTasks()
    }

    // endregion


    // region:---------------------- Task Completion and Others ---------------------

    // Mark a task as completed for today.
    suspend fun markTaskAsCompleted(taskId: Int) {
        val today = LocalDate.now()
        val taskCompletion = TaskCompletionEntity(taskId = taskId, date = today, isCompleted = true)
        appDao.insertTaskCompletion(taskCompletion)
    }

    // Get tasks with their completion status.
    suspend fun getTasksWithCompletionStatus(): List<TaskCompletionHistory> {
        return appDao.getTasksWithCompletionStatus()
    }


    // ------------------------- Database Helpers -------------------------

    // Run a block of operations as a transaction.
    private suspend fun <T> runAsTransaction(block: suspend () -> T): T {
        return withContext(Dispatchers.IO) {
            var result: T? = null
            appDao.runTaskTransaction {
                result = block() // Execute the block and assign the result
            }
            result ?: throw IllegalStateException("Transaction block did not return a result")
        }
    }

    // endregion
}