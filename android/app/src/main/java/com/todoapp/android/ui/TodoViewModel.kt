package com.todoapp.android.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.todoapp.android.BuildConfig
import com.todoapp.android.data.AppVersionDto
import com.todoapp.android.data.CreateTaskRequest
import com.todoapp.android.data.LabelEntity
import com.todoapp.android.data.ProjectEntity
import com.todoapp.android.data.TaskEntity
import com.todoapp.android.data.TodoRepository
import com.todoapp.android.data.UpdateManager
import com.todoapp.android.data.UpdateTaskRequest
import com.todoapp.android.notifications.ReminderWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.sse.EventSource
import java.time.LocalDate

sealed interface NavTarget {
    data object Inbox : NavTarget
    data object Today : NavTarget
    data object Upcoming : NavTarget
    data object AllOpen : NavTarget
    data object Completed : NavTarget
    data class Project(val id: Long) : NavTarget
    data class Label(val name: String) : NavTarget
}

class TodoViewModel(app: Application) : AndroidViewModel(app) {
    private val appContext = app.applicationContext
    val repo = TodoRepository(appContext)

    val projects: StateFlow<List<ProjectEntity>> =
        repo.projects.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val labels: StateFlow<List<LabelEntity>> =
        repo.labels.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tasks: StateFlow<List<TaskEntity>> =
        repo.tasks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingCount: StateFlow<Int> =
        repo.pendingCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _nav = MutableStateFlow<NavTarget>(NavTarget.Today)
    val nav: StateFlow<NavTarget> = _nav.asStateFlow()

    private val _search = MutableStateFlow("")
    val search: StateFlow<String> = _search.asStateFlow()

    private val _today = MutableStateFlow(TodoRepository.todayIso())
    val today: StateFlow<String> = _today.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    private val _sseLive = MutableStateFlow(false)
    val sseLive: StateFlow<Boolean> = _sseLive.asStateFlow()

    private val _statusMsg = MutableStateFlow<String?>(null)
    val statusMsg: StateFlow<String?> = _statusMsg.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AppVersionDto?>(null)
    val availableUpdate: StateFlow<AppVersionDto?> = _availableUpdate.asStateFlow()

    private val _updatingApp = MutableStateFlow(false)
    val updatingApp: StateFlow<Boolean> = _updatingApp.asStateFlow()

    private var sseSource: EventSource? = null
    private var sseReconnectJob: kotlinx.coroutines.Job? = null
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            syncNow()
            reconnectSse()
        }
    }

    init {
        runCatching {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(req, networkCallback)
        }
        syncNow()
        reconnectSse()
        checkForUpdate(silent = true)
    }

    fun selectNav(target: NavTarget) {
        _nav.value = target
    }

    fun setSearch(query: String) {
        _search.value = query
    }

    fun syncNow() {
        viewModelScope.launch {
            _syncing.value = true
            repo.sync()
                .onSuccess { serverToday ->
                    _today.value = serverToday
                    _statusMsg.value = null
                }
                .onFailure { err ->
                    _statusMsg.value = "Offline mode (${err.message ?: "unreachable"})"
                }
            _syncing.value = false
        }
    }

    fun reconnectSse() {
        sseReconnectJob?.cancel()
        sseSource?.cancel()
        sseSource = runCatching {
            repo.api.openSse(
                onEvent = { syncNow() },
                onStatus = { live ->
                    _sseLive.value = live
                    if (!live) scheduleSseReconnect()
                },
            )
        }.getOrNull()
        if (sseSource == null) scheduleSseReconnect()
    }

    private fun scheduleSseReconnect() {
        if (sseReconnectJob?.isActive == true) return
        sseReconnectJob = viewModelScope.launch {
            kotlinx.coroutines.delay(3000L)
            if (!_sseLive.value) {
                reconnectSse()
            }
        }
    }

    fun onForeground() {
        syncNow()
        if (!_sseLive.value) reconnectSse()
    }

    fun checkForUpdate(silent: Boolean = false, onResult: ((String) -> Unit)? = null) {
        viewModelScope.launch {
            repo.checkAppVersion()
                .onSuccess { info ->
                    if (info.apkAvailable && info.versionCode > BuildConfig.VERSION_CODE) {
                        _availableUpdate.value = info
                        onResult?.invoke("Update available: v${info.versionName}")
                    } else {
                        _availableUpdate.value = null
                        if (!silent) onResult?.invoke("Up to date (v${BuildConfig.VERSION_NAME})")
                    }
                }
                .onFailure { e ->
                    if (!silent) onResult?.invoke("Update check failed: ${e.message}")
                }
        }
    }

    fun installUpdate(onResult: ((String) -> Unit)? = null) {
        val info = _availableUpdate.value ?: return
        viewModelScope.launch {
            _updatingApp.value = true
            UpdateManager.downloadAndInstall(
                context = appContext,
                baseUrl = repo.serverUrl(),
                apkPath = info.apkUrl,
                apiKey = repo.apiKey(),
                expectedSha256 = info.apkSha256,
            ).onSuccess {
                onResult?.invoke("Installer launched")
            }.onFailure { e ->
                _statusMsg.value = "Update failed: ${e.message}"
                onResult?.invoke("Update failed: ${e.message}")
            }
            _updatingApp.value = false
        }
    }

    fun sendTestReminder(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val posted = ReminderWorker.postDueSummary(appContext, forceIfEmpty = true)
            onResult(if (posted) "Reminder sent!" else "Enable notification permission in Android Settings")
        }
    }

    fun saveSettings(url: String, key: String, onTested: (String) -> Unit) {
        viewModelScope.launch {
            repo.saveSettings(url, key)
            reconnectSse()
            repo.testConnection()
                .onSuccess { h ->
                    onTested("Connected (${h.app} · ${h.db})")
                    syncNow()
                    checkForUpdate(silent = true)
                }
                .onFailure { e ->
                    onTested("Saved, but unreachable: ${e.message}")
                }
        }
    }

    fun undoLast() {
        viewModelScope.launch {
            runCatching {
                repo.executeUndo()
            }.onSuccess { msg ->
                _statusMsg.value = null
                syncNow()
                if (msg.isNotBlank()) _statusMsg.value = msg
            }.onFailure { e ->
                _statusMsg.value = "Undo: ${e.message}"
            }
        }
    }

    fun addTask(input: CreateTaskRequest) {
        viewModelScope.launch {
            repo.createTask(input).onFailure { e ->
                _statusMsg.value = "Save failed: ${e.message}"
            }
        }
    }

    fun updateTask(task: TaskEntity, input: UpdateTaskRequest) {
        viewModelScope.launch {
            repo.updateTask(task, input).onFailure { e ->
                _statusMsg.value = "Update failed: ${e.message}"
            }
        }
    }

    fun rescheduleTask(task: TaskEntity, offsetDays: Long) {
        val base = runCatching { LocalDate.parse(_today.value) }.getOrElse { LocalDate.now() }
        val nextDate = base.plusDays(offsetDays).toString()
        updateTask(task, UpdateTaskRequest(dueDate = nextDate))
    }

    fun rescheduleAllOverdueToToday() {
        val curToday = _today.value
        val overdue = tasks.value.filter { !it.completed && it.parentId == 0L && it.dueDate.isNotEmpty() && it.dueDate < curToday }
        viewModelScope.launch {
            for (t in overdue) {
                repo.updateTask(t, UpdateTaskRequest(dueDate = curToday))
            }
        }
    }

    fun toggleTask(task: TaskEntity) {
        viewModelScope.launch {
            repo.toggleComplete(task).onFailure { e ->
                _statusMsg.value = "Toggle failed: ${e.message}"
            }
        }
    }

    fun deleteTask(task: TaskEntity) {
        viewModelScope.launch {
            repo.deleteTask(task).onFailure { e ->
                _statusMsg.value = "Delete failed: ${e.message}"
            }
        }
    }

    fun addProject(name: String, color: String = "blue", onCreated: ((Long) -> Unit)? = null) {
        viewModelScope.launch {
            repo.createProject(name, color)
                .onSuccess { id -> onCreated?.invoke(id) }
                .onFailure { e -> _statusMsg.value = "Create project failed: ${e.message}" }
        }
    }

    fun updateProject(id: Long, name: String, color: String) {
        viewModelScope.launch {
            repo.updateProject(id, name, color).onFailure { e ->
                _statusMsg.value = "Update project failed: ${e.message}"
            }
        }
    }

    fun deleteProject(project: ProjectEntity) {
        viewModelScope.launch {
            repo.deleteProject(project.id).onFailure { e ->
                _statusMsg.value = "Delete project failed: ${e.message}"
            }
            val curNav = _nav.value
            if (curNav is NavTarget.Project && curNav.id == project.id) {
                _nav.value = NavTarget.Inbox
            }
        }
    }

    fun addLabel(name: String, color: String = "charcoal") {
        viewModelScope.launch {
            repo.createLabel(name, color).onFailure { e ->
                _statusMsg.value = "Create label failed: ${e.message}"
            }
        }
    }

    fun updateLabel(id: Long, name: String, color: String) {
        viewModelScope.launch {
            repo.updateLabel(id, name, color).onFailure { e ->
                _statusMsg.value = "Update label failed: ${e.message}"
            }
        }
    }

    fun deleteLabel(label: LabelEntity) {
        viewModelScope.launch {
            repo.deleteLabel(label.id).onFailure { e ->
                _statusMsg.value = "Delete label failed: ${e.message}"
            }
            val curNav = _nav.value
            if (curNav is NavTarget.Label && curNav.name == label.name) {
                _nav.value = NavTarget.Today
            }
        }
    }

    override fun onCleared() {
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        sseReconnectJob?.cancel()
        sseSource?.cancel()
        super.onCleared()
    }
}
