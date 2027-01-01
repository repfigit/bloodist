package com.todoapp.android.data

import android.content.Context
import com.todoapp.android.widget.TodoWidgetProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.time.LocalDate

class TodoRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("todo_prefs", Context.MODE_PRIVATE)
    private val dao = TodoDatabase.get(appContext).dao()

    val api = ApiClient(
        baseUrlProvider = { serverUrl() },
        apiKeyProvider = { apiKey() },
    )

    val projects: Flow<List<ProjectEntity>> = dao.observeProjects()
    val labels: Flow<List<LabelEntity>> = dao.observeLabels()
    val tasks: Flow<List<TaskEntity>> = dao.observeTasks()
    val pendingCount: Flow<Int> = dao.observePendingCount()

    fun serverUrl(): String =
        prefs.getString("server_url", "http://127.0.0.1:8095") ?: "http://127.0.0.1:8095"

    fun apiKey(): String =
        prefs.getString("api_key", "") ?: ""

    suspend fun saveSettings(url: String, key: String) {
        syncMutex.withLock {
            val newUrl = url.trim().trimEnd('/')
            val newKey = key.trim()
            val serverChanged = newUrl != serverUrl()
            prefs.edit()
                .putString("server_url", newUrl)
                .putString("api_key", newKey)
                .apply()
            if (serverChanged) {
                // Keep other servers' pending ops quarantined by origin; only clear active display snapshot
                dao.replaceSnapshot(emptyList(), emptyList(), emptyList())
            }
        }
    }

    suspend fun executeUndo(): String {
        api.executeRaw("POST", "/api/undo", "{}")
        return ""
    }

    suspend fun testConnection(): Result<HealthDto> = runCatching { api.health() }

    suspend fun checkAppVersion(): Result<AppVersionDto> = runCatching { api.appVersion() }

    private suspend fun enqueueForOrigin(
        method: String,
        path: String,
        bodyJson: String,
        localTaskId: Long = 0,
        origin: String = serverUrl(),
    ) {
        dao.enqueueOp(
            PendingOpEntity(
                method = method,
                path = path,
                bodyJson = bodyJson,
                localTaskId = localTaskId,
                origin = origin,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun isTerminalAuthError(e: Throwable): Boolean {
        val msg = e.message ?: return false
        return msg.contains("HTTP 401") || msg.contains("HTTP 403")
    }

    suspend fun sync(fromWorker: Boolean = false): Result<String> = syncMutex.withLock {
        runCatching {
            // 1. Replay queued offline mutations strictly matching the active server origin (quarantine unknown/empty origins)
            val curOrigin = serverUrl()
            val pending = dao.getPendingOps().filter { it.origin == curOrigin && curOrigin.isNotEmpty() }
            for (op in pending) {
                try {
                    api.executeRaw(op.method, op.path, op.bodyJson)
                    dao.removeOp(op.opId)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Drop 404 (already deleted); preserve pending ops on 401/403/5xx so offline work is never silently lost
                    if (e.message?.contains("HTTP 404") == true) {
                        dao.removeOp(op.opId)
                    } else if (op.method == "DELETE" && isTerminalAuthError(e)) {
                        // Quarantine denied DELETE so elevated credentials never silently replay it
                        dao.quarantineOp(op.opId)
                    } else {
                        if (!fromWorker && !isTerminalAuthError(e)) {
                            SyncWorker.enqueueOnConnect(appContext)
                        }
                        throw e
                    }
                }
            }
            // 2. Pull authoritative server snapshot and replace local Room cache atomically
            val snap = api.fetchSync()
            dao.replaceSnapshot(
                projects = snap.projects.map { it.toEntity() },
                labels = snap.labels.map { it.toEntity() },
                tasks = snap.tasks.map { it.toEntity() },
            )
            TodoWidgetProvider.requestUpdate(appContext)
            snap.today
        }
    }

    suspend fun createTask(input: CreateTaskRequest): Result<Unit> = runCatching {
        try {
            val created = api.createTask(input)
            dao.upsertTask(created.toEntity())
            TodoWidgetProvider.requestUpdate(appContext)
            sync()
        } catch (_: Exception) {
            val tempId = -System.currentTimeMillis()
            val now = System.currentTimeMillis()
            dao.upsertTask(
                TaskEntity(
                    id = tempId,
                    projectId = input.projectId ?: 1L,
                    sectionId = 0L,
                    parentId = input.parentId,
                    content = input.content,
                    description = input.description,
                    priority = input.priority ?: 1,
                    priorityCode = priorityCodeOf(input.priority ?: 1),
                    dueDate = input.dueDate.orEmpty(),
                    dueString = input.dueString.orEmpty(),
                    isRecurring = input.isRecurring ?: false,
                    deadline = input.deadline,
                    completed = false,
                    completedAt = 0L,
                    sortOrder = -now,
                    labelsCsv = input.labels.joinToString(","),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            dao.enqueueOp(
                PendingOpEntity(
                    method = "POST",
                    path = "/api/tasks",
                    bodyJson = api.json.encodeToString(input),
                    localTaskId = tempId,
                    origin = serverUrl(),
                    createdAt = now,
                ),
            )
            TodoWidgetProvider.requestUpdate(appContext)
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    suspend fun updateTask(task: TaskEntity, input: UpdateTaskRequest): Result<Unit> = runCatching {
        val nextPrio = input.priority ?: task.priority
        val updatedLocal = task.copy(
            content = input.content ?: task.content,
            description = input.description ?: task.description,
            projectId = input.projectId ?: task.projectId,
            priority = nextPrio,
            priorityCode = priorityCodeOf(nextPrio),
            dueDate = input.dueDate ?: task.dueDate,
            dueString = input.dueString ?: task.dueString,
            isRecurring = input.isRecurring ?: task.isRecurring,
            deadline = input.deadline ?: task.deadline,
            labelsCsv = input.labels?.joinToString(",") ?: task.labelsCsv,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertTask(updatedLocal)
        TodoWidgetProvider.requestUpdate(appContext)

        if (task.id < 0) {
            // Update the queued POST payload for this not-yet-synced task
            val createReq = CreateTaskRequest(
                content = updatedLocal.content,
                description = updatedLocal.description,
                projectId = updatedLocal.projectId,
                parentId = updatedLocal.parentId,
                priority = updatedLocal.priority,
                dueDate = updatedLocal.dueDate.ifEmpty { null },
                dueString = updatedLocal.dueString.ifEmpty { null },
                isRecurring = updatedLocal.isRecurring,
                deadline = updatedLocal.deadline,
                labels = updatedLocal.labelsList(),
                quickAdd = false,
            )
            dao.updatePendingCreatePayload(task.id, api.json.encodeToString(createReq))
            SyncWorker.enqueueOnConnect(appContext)
            return@runCatching
        }

        try {
            val updated = api.updateTask(task.id, input)
            dao.upsertTask(updated.toEntity())
            sync()
        } catch (_: Exception) {
            dao.enqueueOp(
                PendingOpEntity(
                    method = "PATCH",
                    path = "/api/tasks/${task.id}",
                    bodyJson = api.json.encodeToString(input),
                    origin = serverUrl(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    suspend fun toggleComplete(task: TaskEntity): Result<Unit> = runCatching {
        val action = if (task.completed) "reopen" else "complete"
        dao.upsertTask(
            task.copy(
                completed = if (task.isRecurring) false else !task.completed,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        TodoWidgetProvider.requestUpdate(appContext)

        if (task.id < 0) {
            // Preserve offline-created task and patch its queued POST /api/tasks payload with completed state
            val nextCompleted = !task.completed
            val existing = dao.getPendingOps().firstOrNull { it.localTaskId == task.id && it.method == "POST" && it.path == "/api/tasks" }
            if (existing != null) {
                val obj = org.json.JSONObject(existing.bodyJson).apply { put("completed", nextCompleted) }
                dao.updatePendingCreatePayload(task.id, obj.toString())
            }
            return@runCatching
        }

        try {
            val updated = if (task.completed) api.reopenTask(task.id) else api.completeTask(task.id)
            dao.upsertTask(updated.toEntity())
            sync()
        } catch (_: Exception) {
            dao.enqueueOp(
                PendingOpEntity(
                    method = "POST",
                    path = "/api/tasks/${task.id}/$action",
                    bodyJson = "{}",
                    origin = serverUrl(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    suspend fun deleteTask(task: TaskEntity): Result<Unit> = runCatching {
        dao.deleteTask(task.id)
        TodoWidgetProvider.requestUpdate(appContext)
        if (task.id < 0) {
            dao.removeOpsForLocalTask(task.id)
            return@runCatching
        }
        try {
            api.deleteTask(task.id)
            sync()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTerminalAuthError(e)) {
                sync()
                throw e
            }
            dao.enqueueOp(
                PendingOpEntity(
                    method = "DELETE",
                    path = "/api/tasks/${task.id}",
                    bodyJson = "",
                    origin = serverUrl(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    suspend fun createProject(name: String, color: String = "blue"): Result<Long> = runCatching {
        val req = CreateProjectRequest(name = name, color = color)
        try {
            val created = api.createProject(req)
            dao.upsertProject(created.toEntity())
            sync()
            created.id
        } catch (_: Exception) {
            val now = System.currentTimeMillis()
            val tempId = -now
            dao.upsertProject(
                ProjectEntity(
                    id = tempId,
                    name = name,
                    color = color,
                    isInbox = false,
                    isFavorite = false,
                    sortOrder = now,
                    openCount = 0,
                ),
            )
            dao.enqueueOp(
                PendingOpEntity(
                    method = "POST",
                    path = "/api/projects",
                    bodyJson = api.json.encodeToString(req),
                    origin = serverUrl(),
                    createdAt = now,
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
            tempId
        }
    }

    suspend fun updateProject(id: Long, name: String, color: String): Result<Unit> = runCatching {
        val req = UpdateProjectRequest(name = name, color = color)
        dao.upsertProject(
            ProjectEntity(
                id = id,
                name = name,
                color = color,
                isInbox = false,
                isFavorite = false,
                sortOrder = 0,
                openCount = 0,
            ),
        )
        if (id < 0) return@runCatching
        try {
            api.updateProject(id, req)
            sync()
        } catch (_: Exception) {
            dao.enqueueOp(
                PendingOpEntity(
                    method = "PATCH",
                    path = "/api/projects/$id",
                    bodyJson = api.json.encodeToString(req),
                    origin = serverUrl(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    suspend fun deleteProject(id: Long): Result<Unit> = runCatching {
        dao.deleteProject(id)
        if (id < 0) return@runCatching
        try {
            api.deleteProject(id)
            sync()
        } catch (e: Exception) {
            if (isTerminalAuthError(e)) {
                sync()
                throw e
            }
            dao.enqueueOp(
                PendingOpEntity(
                    method = "DELETE",
                    path = "/api/projects/$id",
                    bodyJson = "",
                    origin = serverUrl(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    suspend fun createLabel(name: String, color: String = "charcoal"): Result<Unit> = runCatching {
        val req = CreateLabelRequest(name = name, color = color)
        try {
            api.createLabel(req)
            sync()
        } catch (_: Exception) {
            val now = System.currentTimeMillis()
            dao.upsertLabel(LabelEntity(id = -now, name = name, color = color, isFavorite = false))
            dao.enqueueOp(
                PendingOpEntity(
                    method = "POST",
                    path = "/api/labels",
                    bodyJson = api.json.encodeToString(req),
                    origin = serverUrl(),
                    createdAt = now,
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    suspend fun updateLabel(id: Long, name: String, color: String): Result<Unit> = runCatching {
        val req = UpdateLabelRequest(name = name, color = color)
        dao.upsertLabel(LabelEntity(id = id, name = name, color = color, isFavorite = false))
        if (id < 0) return@runCatching
        try {
            api.updateLabel(id, req)
            sync()
        } catch (_: Exception) {
            dao.enqueueOp(
                PendingOpEntity(
                    method = "PATCH",
                    path = "/api/labels/$id",
                    bodyJson = api.json.encodeToString(req),
                    origin = serverUrl(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    suspend fun deleteLabel(id: Long): Result<Unit> = runCatching {
        dao.deleteLabel(id)
        if (id < 0) return@runCatching
        val reqOrigin = serverUrl()
        try {
            api.deleteLabel(id)
            sync()
        } catch (e: Exception) {
            if (isTerminalAuthError(e)) {
                sync()
                throw e
            }
            dao.enqueueOp(
                PendingOpEntity(
                    method = "DELETE",
                    path = "/api/labels/$id",
                    bodyJson = "",
                    origin = reqOrigin,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            SyncWorker.enqueueOnConnect(appContext)
        }
    }

    companion object {
        private val syncMutex = Mutex()

        fun todayIso(): String = LocalDate.now().toString()

        fun priorityCodeOf(p: Int): String = when (p) {
            4 -> "P1"
            3 -> "P2"
            2 -> "P3"
            else -> "P4"
        }
    }
}

private fun ProjectDto.toEntity() = ProjectEntity(
    id = id,
    name = name,
    color = color,
    isInbox = isInbox,
    isFavorite = isFavorite,
    sortOrder = sortOrder,
    openCount = openCount,
)

private fun LabelDto.toEntity() = LabelEntity(
    id = id,
    name = name,
    color = color,
    isFavorite = isFavorite != 0L,
)

private fun TaskDto.toEntity() = TaskEntity(
    id = id,
    projectId = projectId,
    sectionId = sectionId,
    parentId = parentId,
    content = content,
    description = description,
    priority = priority,
    priorityCode = priorityCode,
    dueDate = dueDate,
    dueTime = dueTime,
    durationMins = durationMins,
    dueString = dueString,
    isRecurring = isRecurring,
    deadline = deadline,
    completed = completed,
    completedAt = completedAt,
    sortOrder = sortOrder,
    labelsCsv = labels.joinToString(","),
    createdAt = createdAt,
    updatedAt = updatedAt,
)
