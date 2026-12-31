package com.todoapp.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiClient(
    private val baseUrlProvider: () -> String,
    private val apiKeyProvider: () -> String,
) {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun buildUrl(path: String): String {
        val base = baseUrlProvider().trim().trimEnd('/')
        return "$base$path"
    }

    private fun Request.Builder.withAuth(): Request.Builder {
        val key = apiKeyProvider().trim()
        if (key.isNotEmpty()) {
            header("Authorization", "Bearer $key")
        }
        return this
    }

    suspend fun health(): HealthDto = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(buildUrl("/health")).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            json.decodeFromString(resp.body?.string() ?: "{}")
        }
    }

    suspend fun appVersion(): AppVersionDto = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(buildUrl("/api/app-version")).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            json.decodeFromString(resp.body?.string() ?: "{}")
        }
    }

    suspend fun fetchSync(): SyncSnapshotDto = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(buildUrl("/api/sync"))
            .header("Cache-Control", "no-cache")
            .withAuth()
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            json.decodeFromString(resp.body?.string() ?: "{}")
        }
    }

    suspend fun executeRaw(method: String, path: String, bodyJson: String): String = withContext(Dispatchers.IO) {
        val rb = Request.Builder().url(buildUrl(path)).withAuth()
        when (method.uppercase()) {
            "POST" -> rb.post(bodyJson.toRequestBody(jsonMedia))
            "PATCH" -> rb.patch(bodyJson.toRequestBody(jsonMedia))
            "DELETE" -> rb.delete()
            else -> rb.get()
        }
        client.newCall(rb.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: ${resp.body?.string().orEmpty()}")
            resp.body?.string().orEmpty()
        }
    }

    suspend fun createTask(input: CreateTaskRequest): TaskDto {
        val raw = executeRaw("POST", "/api/tasks", json.encodeToString(input))
        return json.decodeFromString(raw)
    }

    suspend fun updateTask(id: Long, input: UpdateTaskRequest): TaskDto {
        val raw = executeRaw("PATCH", "/api/tasks/$id", json.encodeToString(input))
        return json.decodeFromString(raw)
    }

    suspend fun completeTask(id: Long): TaskDto {
        val raw = executeRaw("POST", "/api/tasks/$id/complete", "{}")
        return json.decodeFromString(raw)
    }

    suspend fun reopenTask(id: Long): TaskDto {
        val raw = executeRaw("POST", "/api/tasks/$id/reopen", "{}")
        return json.decodeFromString(raw)
    }

    suspend fun deleteTask(id: Long) {
        executeRaw("DELETE", "/api/tasks/$id", "")
    }

    suspend fun createProject(input: CreateProjectRequest): ProjectDto {
        val raw = executeRaw("POST", "/api/projects", json.encodeToString(input))
        return json.decodeFromString(raw)
    }

    suspend fun updateProject(id: Long, input: UpdateProjectRequest): ProjectDto {
        val raw = executeRaw("PATCH", "/api/projects/$id", json.encodeToString(input))
        return json.decodeFromString(raw)
    }

    suspend fun deleteProject(id: Long) {
        executeRaw("DELETE", "/api/projects/$id", "")
    }

    suspend fun createLabel(input: CreateLabelRequest): LabelDto {
        val raw = executeRaw("POST", "/api/labels", json.encodeToString(input))
        return json.decodeFromString(raw)
    }

    suspend fun updateLabel(id: Long, input: UpdateLabelRequest): LabelDto {
        val raw = executeRaw("PATCH", "/api/labels/$id", json.encodeToString(input))
        return json.decodeFromString(raw)
    }

    suspend fun deleteLabel(id: Long) {
        executeRaw("DELETE", "/api/labels/$id", "")
    }

    fun openSse(onEvent: () -> Unit, onStatus: (Boolean) -> Unit): EventSource {
        val key = apiKeyProvider().trim()
        val path = if (key.isNotEmpty()) "/api/events?token=$key" else "/api/events"
        val req = Request.Builder().url(buildUrl(path)).withAuth().get().build()
        return EventSources.createFactory(sseClient).newEventSource(
            req,
            object : EventSourceListener() {
                override fun onOpen(eventSource: EventSource, response: Response) {
                    onStatus(true)
                }

                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    if (type == "sync") onEvent()
                }

                override fun onClosed(eventSource: EventSource) {
                    onStatus(false)
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    onStatus(false)
                }
            },
        )
    }
}
