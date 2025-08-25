package com.app.routineturboa.data.onedrive

import android.util.Log
import androidx.room.*
import com.app.routineturboa.core.dbutils.DbConstants
import com.app.routineturboa.core.dbutils.RecurrenceType
import com.app.routineturboa.data.room.entities.TaskEntity
import java.time.LocalDate
import java.time.LocalTime

/**
 * Mirror of the OneDrive SQLite table.
 * Columns match the external DB exactly so Room can read it as-is.
 *
 * NOTE: If DbConstants.TASKS_TABLE != "tasks_table" in the external file,
 * change the tableName below to the literal external name.
 */
@Entity(tableName = DbConstants.TASKS_TABLE)
data class OneDriveTaskEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int,                     // NOT NULL

    @ColumnInfo(name = "position")
    val position: Int,               // NOT NULL

    @ColumnInfo(name = "name")
    val name: String,                // NOT NULL

    @ColumnInfo(name = "startTime")
    val startTime: String,           // NOT NULL

    @ColumnInfo(name = "endTime")
    val endTime: String,             // NOT NULL

    @ColumnInfo(name = "duration")
    val duration: Long,              // NOT NULL

    @ColumnInfo(name = "startDate")
    val startDate: String,           // NOT NULL

    @ColumnInfo(name = "endDate")
    val endDate: String,             // NOT NULL

    @ColumnInfo(name = "reminder")
    val reminder: String,            // NOT NULL

    @ColumnInfo(name = "type")
    val type: String,                // NOT NULL

    @ColumnInfo(name = "notes")
    val notes: String,               // NOT NULL

    @ColumnInfo(name = "linkedMainIfHelper")
    val linkedMainIfHelper: Int?,    // NULL ok

    @ColumnInfo(name = "isRecurring")
    val isRecurring: Int,            // NOT NULL (0/1)

    @ColumnInfo(name = "recurrenceType")
    val recurrenceType: String?,     // NULL ok

    @ColumnInfo(name = "recurrenceFrequency")
    val recurrenceFrequency: Int?    // NULL ok
)


@Dao
interface OneDriveDao {
    // If the external table is literally named "tasks_table", keep this query.
    // Otherwise, swap the table name here as needed.
    @Query("SELECT * FROM ${DbConstants.TASKS_TABLE} ORDER BY position ASC")
    suspend fun getAll(): List<OneDriveTaskEntity>
}

@Database(entities = [OneDriveTaskEntity::class], version = 1, exportSchema = false)
abstract class OneDriveData : RoomDatabase() {
    abstract fun extDao(): OneDriveDao
}

/* ---------- Mapping to your current TaskEntity ---------- */

/**
 * Convert an ExternalTaskEntity row (strings from external DB)
 * into your strict TaskEntity (non-null fields).
 *
 * @param parseTime  function that parses external time TEXT -> LocalTime?
 * @param parseDate  function that parses external date TEXT -> LocalDate?
 *
 * Required (non-null in TaskEntity): position, name, startTime, endTime, startDate, endDate.
 * If reminder is missing, we default to startTime.minusMinutes(15) to match TaskEntity’s default.
 */
fun OneDriveTaskEntity.toTaskEntity(
    parseTime: (String?) -> LocalTime?,
    parseDate: (String?) -> LocalDate?
): TaskEntity {
    Log.d("Converting", "Converting")
    val startTimeLt = requireNotNull(parseTime(startTime)) { "startTime missing/invalid for external id=$id" }
    val endTimeLt   = requireNotNull(parseTime(endTime))   { "endTime missing/invalid for external id=$id" }
    val startDateLd = requireNotNull(parseDate(startDate)) { "startDate missing/invalid for external id=$id" }
    val endDateLd   = requireNotNull(parseDate(endDate))   { "endDate missing/invalid for external id=$id" }

    val reminderLt  = parseTime(reminder) ?: startTimeLt.minusMinutes(15)

    return TaskEntity(
        id = 0, // let Room assign new ids on import; set to `this.id` only if you truly want to preserve them
        position = requireNotNull(position) { "position missing for external id=$id" },
        name = requireNotNull(name) { "name missing for external id=$id" },

        startTime = startTimeLt,
        endTime = endTimeLt,
        duration = (duration ?: 1L),

        startDate = startDateLd,
        endDate = endDateLd,

        reminder = reminderLt,
        type = (type ?: com.app.routineturboa.core.dbutils.TaskTypes.BASICS),
        notes = (notes ?: ""),

        linkedMainIfHelper = linkedMainIfHelper,

        isRecurring = (isRecurring ?: 0) == 1,
        recurrenceType = recurrenceType?.let { runCatching { RecurrenceType.valueOf(it) }.getOrNull() },
        recurrenceFrequency = recurrenceFrequency
    )
}
