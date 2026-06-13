package com.app.routineturboa.ui.models

import com.app.routineturboa.core.dbutils.RecurrenceType
import com.app.routineturboa.core.dbutils.TaskTypes
import com.app.routineturboa.data.room.entities.TaskEntity
import java.time.LocalDate
import java.time.LocalTime

// Aligns 1:1 with TaskEntity field names and intent.
// Nullable here so the form can be incomplete while the user is editing.

data class TaskFormData(
    val id: Int = 0,
    val syncId: String = "syncID",
    // Keep these nullable in the form so partial edits are possible.
    val position: Int? = null,
    val name: String? = null,

    val startTime: LocalTime? = null,
    val endTime: LocalTime? = null,
    val duration: Long? = null,

    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,

    val reminder: LocalTime? = null,
    val type: String? = TaskTypes.BASICS,
    val notes: String? = null,

    val linkedMainIfHelper: Int? = null,

    // Recurrence
    val isRecurring: Boolean = false,
    val recurrenceType: RecurrenceType? = null,
    val recurrenceFrequency: Int? = null
)

// TaskFormData -> TaskEntity (for create/save).
// Requires all fields that are non-nullable in TaskEntity.
// Provides sensible defaults only where your entity has them (type/notes/duration).
fun TaskFormData.toEntity(): TaskEntity = TaskEntity(
    id = id,
    syncId = requireNotNull(syncId) { "syncId is required"},
    position = requireNotNull(position) { "position is required" },
    name = requireNotNull(name) { "name is required" },

    startTime = requireNotNull(startTime) { "startTime is required" },
    endTime   = requireNotNull(endTime)   { "endTime is required" },
    duration  = duration ?: 1L,

    startDate = requireNotNull(startDate) { "startDate is required" },
    endDate   = requireNotNull(endDate)   { "endDate is required" },

    reminder = requireNotNull(reminder) { "reminder is required" },
    type     = type ?: TaskTypes.BASICS,
    notes    = notes ?: "",

    linkedMainIfHelper = linkedMainIfHelper,

    isRecurring = isRecurring,
    recurrenceType = recurrenceType,
    recurrenceFrequency = recurrenceFrequency
)