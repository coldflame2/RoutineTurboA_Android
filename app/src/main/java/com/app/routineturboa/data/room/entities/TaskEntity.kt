package com.app.routineturboa.data.room.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverters
import com.app.routineturboa.core.dbutils.DbConstants
import com.app.routineturboa.core.dbutils.RecurrenceType
import com.app.routineturboa.core.dbutils.RoutineTurboTypeConverters
import com.app.routineturboa.core.dbutils.TaskTypes
import java.time.LocalDate
import java.time.LocalTime

@Entity(tableName = DbConstants.TASKS_TABLE)
@TypeConverters(RoutineTurboTypeConverters::class)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,

    val syncId: String = "syncID",  // stable across devices

    /**
     * 'position' is CRUCIAL: Tasks are displayed by 'positions', not Ids.
     * And that also affects logic of data handling.
     */
    val position: Int = 1,

    val name: String = "New",
    val startTime: LocalTime,
    val endTime: LocalTime,
    val duration: Long = 1,



    val startDate: LocalDate,
    val endDate: LocalDate,  // Same as startDate if non-recurring

    val reminder: LocalTime = startTime.minusMinutes(15),
    val type: String = TaskTypes.BASICS,  // Types: Basics, Main, HELPER, Quick, etc.
    val notes: String = "",

    // if TaskType is HELPER, linkedMainIfHelper defines the link with another task (Main Task)
    val linkedMainIfHelper: Int? = null,

    // Recurrence fields
    val isRecurring: Boolean = false,
    val recurrenceType: RecurrenceType? = null,  // Daily, Weekly, etc.
    val recurrenceFrequency: Int? = null,  //
)