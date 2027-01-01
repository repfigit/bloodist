package com.todoapp.android.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val color: String,
    val isInbox: Boolean,
    val isFavorite: Boolean,
    val sortOrder: Long,
    val openCount: Long,
)

@Entity(tableName = "labels")
data class LabelEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val color: String,
    val isFavorite: Boolean,
)

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey val id: Long,
    val projectId: Long,
    val sectionId: Long,
    val parentId: Long,
    val content: String,
    val description: String,
    val priority: Int,
    val priorityCode: String,
    val dueDate: String,
    val dueTime: String = "",
    val durationMins: Int = 0,
    val dueString: String,
    val isRecurring: Boolean,
    val deadline: String,
    val completed: Boolean,
    val completedAt: Long,
    val sortOrder: Long,
    val labelsCsv: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun labelsList(): List<String> =
        if (labelsCsv.isBlank()) emptyList() else labelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(tableName = "pending_ops")
data class PendingOpEntity(
    @PrimaryKey(autoGenerate = true) val opId: Long = 0,
    val method: String,
    val path: String,
    val bodyJson: String,
    val localTaskId: Long = 0,
    val origin: String = "",
    val createdAt: Long,
)

// API DTOs matching Blood server JSON exactly
@Serializable
data class ProjectDto(
    val id: Long,
    val name: String,
    val color: String = "charcoal",
    @SerialName("is_inbox") val isInbox: Boolean = false,
    @SerialName("is_favorite") val isFavorite: Boolean = false,
    @SerialName("sort_order") val sortOrder: Long = 0,
    @SerialName("open_count") val openCount: Long = 0,
)

@Serializable
data class LabelDto(
    val id: Long,
    val name: String,
    val color: String = "charcoal",
    @SerialName("is_favorite") val isFavorite: Long = 0,
)

@Serializable
data class TaskDto(
    val id: Long,
    @SerialName("project_id") val projectId: Long,
    @SerialName("section_id") val sectionId: Long = 0,
    @SerialName("parent_id") val parentId: Long = 0,
    val content: String,
    val description: String = "",
    val priority: Int = 1,
    @SerialName("priority_code") val priorityCode: String = "P4",
    @SerialName("due_date") val dueDate: String = "",
    @SerialName("due_time") val dueTime: String = "",
    @SerialName("duration_mins") val durationMins: Int = 0,
    @SerialName("due_string") val dueString: String = "",
    @SerialName("is_recurring") val isRecurring: Boolean = false,
    val deadline: String = "",
    val completed: Boolean = false,
    @SerialName("completed_at") val completedAt: Long = 0,
    @SerialName("sort_order") val sortOrder: Long = 0,
    val labels: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("updated_at") val updatedAt: Long = 0,
)

@Serializable
data class ViewCountsDto(
    val inbox: Long = 0,
    val today: Long = 0,
    val overdue: Long = 0,
    val upcoming: Long = 0,
    val completed: Long = 0,
    @SerialName("total_open") val totalOpen: Long = 0,
)

@Serializable
data class SyncSnapshotDto(
    val today: String,
    @SerialName("server_time_ms") val serverTimeMs: Long = 0,
    val counts: ViewCountsDto = ViewCountsDto(),
    val projects: List<ProjectDto> = emptyList(),
    val labels: List<LabelDto> = emptyList(),
    val tasks: List<TaskDto> = emptyList(),
)

@Serializable
data class CreateTaskRequest(
    val content: String,
    val description: String = "",
    @SerialName("project_id") val projectId: Long? = null,
    @SerialName("parent_id") val parentId: Long = 0,
    val priority: Int? = null,
    @SerialName("due_date") val dueDate: String? = null,
    @SerialName("due_time") val dueTime: String? = null,
    @SerialName("duration_mins") val durationMins: Int? = null,
    @SerialName("due_string") val dueString: String? = null,
    @SerialName("is_recurring") val isRecurring: Boolean? = null,
    val deadline: String = "",
    val labels: List<String> = emptyList(),
    @SerialName("quick_add") val quickAdd: Boolean = true,
)

@Serializable
data class UpdateTaskRequest(
    val content: String? = null,
    val description: String? = null,
    @SerialName("project_id") val projectId: Long? = null,
    val priority: Int? = null,
    @SerialName("due_date") val dueDate: String? = null,
    @SerialName("due_time") val dueTime: String? = null,
    @SerialName("duration_mins") val durationMins: Int? = null,
    @SerialName("due_string") val dueString: String? = null,
    @SerialName("is_recurring") val isRecurring: Boolean? = null,
    val deadline: String? = null,
    val labels: List<String>? = null,
)

@Serializable
data class CreateProjectRequest(
    val name: String,
    val color: String = "blue",
)

@Serializable
data class UpdateProjectRequest(
    val name: String? = null,
    val color: String? = null,
)

@Serializable
data class CreateLabelRequest(
    val name: String,
    val color: String = "charcoal",
)

@Serializable
data class UpdateLabelRequest(
    val name: String? = null,
    val color: String? = null,
)

@Serializable
data class AppVersionDto(
    @SerialName("version_code") val versionCode: Int = 0,
    @SerialName("version_name") val versionName: String = "",
    @SerialName("apk_available") val apkAvailable: Boolean = false,
    @SerialName("apk_url") val apkUrl: String = "/download/todo-app.apk",
    @SerialName("apk_sha256") val apkSha256: String = "",
)

@Serializable
data class HealthDto(
    val ok: Boolean = false,
    val app: String = "",
    val db: String = "",
    val sse: Boolean = false,
)
