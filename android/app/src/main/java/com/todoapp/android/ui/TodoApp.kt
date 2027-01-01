package com.todoapp.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.todoapp.android.BuildConfig
import com.todoapp.android.data.CreateTaskRequest
import com.todoapp.android.data.LabelEntity
import com.todoapp.android.data.ProjectEntity
import com.todoapp.android.data.TaskEntity
import com.todoapp.android.data.UpdateTaskRequest
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private val LABEL_COLORS = listOf(
    "charcoal" to "Gray",
    "red" to "Red",
    "orange" to "Orange",
    "yellow" to "Yellow",
    "green" to "Green",
    "teal" to "Teal",
    "blue" to "Blue",
    "grape" to "Purple",
    "magenta" to "Pink",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoAppScreen(
    vm: TodoViewModel,
    quickAddSignal: Int = 0,
    themeMode: String = "system",
    onThemeChange: (String) -> Unit = {},
) {
    val projects by vm.projects.collectAsState()
    val labels by vm.labels.collectAsState()
    val tasks by vm.tasks.collectAsState()
    val nav by vm.nav.collectAsState()
    val search by vm.search.collectAsState()
    val today by vm.today.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val sseLive by vm.sseLive.collectAsState()
    val pendingCount by vm.pendingCount.collectAsState()
    val statusMsg by vm.statusMsg.collectAsState()
    val availableUpdate by vm.availableUpdate.collectAsState()
    val updatingApp by vm.updatingApp.collectAsState()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var showQuickAdd by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskEntity?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showNewProject by remember { mutableStateOf(false) }
    var showManageProjects by remember { mutableStateOf(false) }
    var showManageLabels by remember { mutableStateOf(false) }

    LaunchedEffect(quickAddSignal) {
        if (quickAddSignal > 0) showQuickAdd = true
    }

    val inboxId = projects.firstOrNull { it.isInbox }?.id ?: projects.firstOrNull()?.id ?: 1L
    val openTasks = tasks.filter { !it.completed && it.parentId == 0L }
    val inboxCount = openTasks.count { it.projectId == inboxId }
    val todayCount = openTasks.count { it.dueDate.isNotEmpty() && it.dueDate <= today }
    val overdueCount = openTasks.count { it.dueDate.isNotEmpty() && it.dueDate < today }
    val upcomingCount = openTasks.count { it.dueDate.isNotEmpty() && it.dueDate >= today }

    val visibleTasks = remember(tasks, nav, search, today, inboxId) {
        val q = search.trim().lowercase()
        tasks.filter { t ->
            if (t.parentId != 0L) return@filter false
            if (q.isNotEmpty()) {
                val hay = "${t.content} ${t.description} ${t.labelsCsv}".lowercase()
                if (!hay.contains(q)) return@filter false
            }
            when (nav) {
                NavTarget.Completed -> t.completed
                NavTarget.Inbox -> !t.completed && t.projectId == inboxId
                NavTarget.Today -> !t.completed && t.dueDate.isNotEmpty() && t.dueDate <= today
                NavTarget.Upcoming -> !t.completed && t.dueDate.isNotEmpty() && t.dueDate >= today
                NavTarget.AllOpen -> !t.completed
                is NavTarget.Project -> !t.completed && t.projectId == (nav as NavTarget.Project).id
                is NavTarget.Label -> !t.completed && t.labelsList().any {
                    it.equals((nav as NavTarget.Label).name, ignoreCase = true)
                }
            }
        }
    }

    val title = when (val cur = nav) {
        NavTarget.Inbox -> "Inbox"
        NavTarget.Today -> "Today"
        NavTarget.Upcoming -> "Upcoming"
        NavTarget.AllOpen -> "All Open"
        NavTarget.Completed -> "Completed"
        is NavTarget.Project -> projects.firstOrNull { it.id == cur.id }?.name ?: "Project"
        is NavTarget.Label -> "@${cur.name}"
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(TodoRed),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text("Bloodist", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        }
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (sseLive) OkGreen else PriorityP4),
                        )
                    }

                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            scope.launch { drawerState.close() }
                            showQuickAdd = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Task")
                    }
                    Spacer(Modifier.height(4.dp))
                    NavigationDrawerItem(
                        label = { Text("Inbox") },
                        icon = { Icon(Icons.Default.Inbox, null) },
                        badge = { if (inboxCount > 0) Text("$inboxCount") },
                        selected = nav == NavTarget.Inbox,
                        onClick = { vm.selectNav(NavTarget.Inbox); scope.launch { drawerState.close() } },
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                    NavigationDrawerItem(
                        label = { Text("Today") },
                        icon = { Icon(Icons.Default.Today, null) },
                        badge = {
                            if (todayCount > 0) {
                                Text(
                                    "$todayCount",
                                    color = if (overdueCount > 0) OverdueRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        selected = nav == NavTarget.Today,
                        onClick = { vm.selectNav(NavTarget.Today); scope.launch { drawerState.close() } },
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                    NavigationDrawerItem(
                        label = { Text("Upcoming") },
                        icon = { Icon(Icons.Default.DateRange, null) },
                        badge = { if (upcomingCount > 0) Text("$upcomingCount") },
                        selected = nav == NavTarget.Upcoming,
                        onClick = { vm.selectNav(NavTarget.Upcoming); scope.launch { drawerState.close() } },
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                    NavigationDrawerItem(
                        label = { Text("All Open") },
                        icon = { Icon(Icons.AutoMirrored.Filled.List, null) },
                        badge = { if (openTasks.isNotEmpty()) Text("${openTasks.size}") },
                        selected = nav == NavTarget.AllOpen,
                        onClick = { vm.selectNav(NavTarget.AllOpen); scope.launch { drawerState.close() } },
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                    NavigationDrawerItem(
                        label = { Text("Completed") },
                        icon = { Icon(Icons.Default.CheckCircle, null) },
                        selected = nav == NavTarget.Completed,
                        onClick = { vm.selectNav(NavTarget.Completed); scope.launch { drawerState.close() } },
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "PROJECTS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row {
                            IconButton(onClick = { showManageProjects = true }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Edit, "Manage projects", modifier = Modifier.size(16.dp))
                            }
                            IconButton(onClick = { showNewProject = true }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Add, "New project", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    projects.filter { !it.isInbox }.forEach { proj ->
                        val count = openTasks.count { it.projectId == proj.id }
                        NavigationDrawerItem(
                            label = { Text(proj.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            icon = {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(projectColor(proj.color)),
                                )
                            },
                            badge = { if (count > 0) Text("$count") },
                            selected = nav == NavTarget.Project(proj.id),
                            onClick = {
                                vm.selectNav(NavTarget.Project(proj.id))
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(horizontal = 10.dp),
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "LABELS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton(onClick = { showManageLabels = true }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Edit, "Manage labels", modifier = Modifier.size(17.dp))
                        }
                    }

                    labels.forEach { lbl ->
                        val cnt = openTasks.count { t -> t.labelsList().any { it.equals(lbl.name, ignoreCase = true) } }
                        NavigationDrawerItem(
                            label = { Text("@${lbl.name}") },
                            icon = {
                                Icon(
                                    Icons.AutoMirrored.Filled.Label,
                                    null,
                                    tint = projectColor(lbl.color),
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            badge = { if (cnt > 0) Text("$cnt") },
                            selected = nav == NavTarget.Label(lbl.name),
                            onClick = {
                                vm.selectNav(NavTarget.Label(lbl.name))
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(horizontal = 10.dp),
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                    NavigationDrawerItem(
                        label = { Text("Server, Reminders & Updates") },
                        icon = { Icon(Icons.Default.Settings, null) },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            showSettings = true
                        },
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                }
            }
        },
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(title, fontWeight = FontWeight.Bold)
                            if (pendingCount > 0 || syncing) {
                                Text(
                                    if (syncing) "Syncing…" else "$pendingCount pending offline changes",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, "Menu")
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.undoLast() }) {
                            Icon(Icons.AutoMirrored.Filled.Undo, "Undo")
                        }
                        IconButton(onClick = { showSearch = !showSearch; if (!showSearch) vm.setSearch("") }) {
                            Icon(Icons.Default.Search, "Search")
                        }
                        IconButton(onClick = { vm.syncNow() }) {
                            Icon(Icons.Default.Refresh, "Sync")
                        }
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Default.Settings, "Settings")
                        }
                    },
                )
            },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = { showQuickAdd = true },
                    containerColor = TodoRed,
                    contentColor = Color.White,
                ) {
                    Icon(Icons.Default.Add, "Add task")
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                availableUpdate?.let { upd ->
                    Surface(
                        color = Color(0xFF192A22),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !updatingApp) { vm.installUpdate() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.SystemUpdate, null, tint = OkGreen, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (updatingApp) "Downloading v${upd.versionName}…" else "Update v${upd.versionName} ready · Tap to install",
                                color = OkGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                val context = androidx.compose.ui.platform.LocalContext.current
                val starPrefs = remember(context) { context.getSharedPreferences("todo_prefs", android.content.Context.MODE_PRIVATE) }
                var showStarPrompt by remember {
                    val never = starPrefs.getBoolean("star_prompt_never", false)
                    val nowSec = System.currentTimeMillis() / 1000L
                    val first = starPrefs.getLong("star_prompt_first_seen", 0L)
                    if (first == 0L) {
                        starPrefs.edit().putLong("star_prompt_first_seen", nowSec).apply()
                        mutableStateOf(false)
                    } else {
                        val ref = starPrefs.getLong("star_prompt_last_shown", first)
                        mutableStateOf(!never && (nowSec - ref) >= 14L * 24L * 60L * 60L)
                    }
                }
                if (showStarPrompt) {
                    Surface(
                        color = Color(0xFF2A2416),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "★ Enjoying Bloodist?",
                                color = Color(0xFFFCD34D),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    starPrefs.edit().putBoolean("star_prompt_never", true).apply()
                                    showStarPrompt = false
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent(
                                                android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse("https://github.com/repfigit/bloodist"),
                                            ),
                                        )
                                    }
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) { Text("Star", color = Color(0xFFFCD34D), fontSize = 12.sp) }
                            TextButton(
                                onClick = {
                                    starPrefs.edit().putLong("star_prompt_last_shown", System.currentTimeMillis() / 1000L).apply()
                                    showStarPrompt = false
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) { Text("Later", color = Color(0xFF93A0B8), fontSize = 12.sp) }
                            TextButton(
                                onClick = {
                                    starPrefs.edit().putBoolean("star_prompt_never", true).apply()
                                    showStarPrompt = false
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) { Text("Don't ask", color = Color(0xFF93A0B8), fontSize = 12.sp) }
                        }
                    }
                }

                if (statusMsg != null) {
                    Surface(
                        color = Color(0xFF2B1C1E),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showSettings = true },
                    ) {
                        Text(
                            "$statusMsg · Tap to configure server",
                            color = OverdueRed,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }

                if (showSearch) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { vm.setSearch(it) },
                        placeholder = { Text("Search tasks…") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }

                if (visibleTasks.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "All clear! Tap + to add a task.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item { Spacer(Modifier.height(4.dp)) }

                        if (nav == NavTarget.Today) {
                            val overdue = visibleTasks.filter { it.dueDate < today }.sortedBy { it.dueDate }
                            val dueToday = visibleTasks.filter { it.dueDate == today }
                            if (dueToday.isNotEmpty()) {
                                item { SectionHeader("Today · $today (${dueToday.size})", OkGreen) }
                                items(dueToday, key = { it.id }) { task ->
                                    TaskCard(
                                        task = task,
                                        projects = projects,
                                        allTasks = tasks,
                                        today = today,
                                        onToggle = { vm.toggleTask(task) },
                                        onDelete = { vm.deleteTask(task) },
                                        onClick = { editingTask = task },
                                    )
                                }
                            }
                            if (overdue.isNotEmpty()) {
                                item {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp, start = 4.dp, end = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "Overdue (${overdue.size})",
                                            color = OverdueRed,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                        )
                                        TextButton(onClick = { vm.rescheduleAllOverdueToToday() }) {
                                            Text("Reschedule all to Today", fontSize = 12.sp, color = OverdueRed)
                                        }
                                    }
                                }
                                items(overdue, key = { it.id }) { task ->
                                    TaskCard(
                                        task = task,
                                        projects = projects,
                                        allTasks = tasks,
                                        today = today,
                                        onToggle = { vm.toggleTask(task) },
                                        onDelete = { vm.deleteTask(task) },
                                        onClick = { editingTask = task },
                                    )
                                }
                            }
                        } else if (nav == NavTarget.Upcoming) {
                            val grouped = visibleTasks.sortedBy { it.dueDate }.groupBy { it.dueDate }
                            grouped.forEach { (date, list) ->
                                item(key = "hdr_$date") {
                                    SectionHeader(
                                        if (date == today) "Today · $date (${list.size})" else "$date (${list.size})",
                                        MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                items(list, key = { it.id }) { task ->
                                    TaskCard(
                                        task = task,
                                        projects = projects,
                                        allTasks = tasks,
                                        today = today,
                                        onToggle = { vm.toggleTask(task) },
                                        onDelete = { vm.deleteTask(task) },
                                        onClick = { editingTask = task },
                                    )
                                }
                            }
                        } else {
                            items(visibleTasks, key = { it.id }) { task ->
                                TaskCard(
                                    task = task,
                                    projects = projects,
                                    allTasks = tasks,
                                    today = today,
                                    onToggle = { vm.toggleTask(task) },
                                    onDelete = { vm.deleteTask(task) },
                                    onClick = { editingTask = task },
                                )
                            }
                        }

                        item { Spacer(Modifier.height(84.dp)) }
                    }
                }
            }
        }
    }

    if (showQuickAdd) {
        val defaultProjectId = when (nav) {
            is NavTarget.Project -> (nav as NavTarget.Project).id
            else -> inboxId
        }
        val defaultDue = if (nav == NavTarget.Today) today else ""
        val defaultLabel = (nav as? NavTarget.Label)?.name
        QuickAddSheet(
            projects = projects,
            labels = labels,
            defaultProjectId = defaultProjectId,
            defaultDue = defaultDue,
            defaultLabel = defaultLabel,
            today = today,
            onDismiss = { showQuickAdd = false },
            onCreateProject = { name, cb -> vm.addProject(name, onCreated = cb) },
            onSubmit = { req ->
                vm.addTask(req)
                showQuickAdd = false
                val pname = projects.firstOrNull { it.id == req.projectId }?.name ?: "Inbox"
                scope.launch {
                    snackbarHostState.showSnackbar("Added \"${req.content}\" → #$pname")
                }
            },
        )
    }

    editingTask?.let { task ->
        val fresh = tasks.firstOrNull { it.id == task.id } ?: task
        val subtasks = tasks.filter { it.parentId == fresh.id }
        TaskDetailSheet(
            task = fresh,
            projects = projects,
            labels = labels,
            subtasks = subtasks,
            today = today,
            onDismiss = { editingTask = null },
            onCreateProject = { name, cb -> vm.addProject(name, onCreated = cb) },
            onSave = { req ->
                vm.updateTask(fresh, req)
                editingTask = null
            },
            onDelete = {
                vm.deleteTask(fresh)
                editingTask = null
            },
            onToggleSubtask = { sub -> vm.toggleTask(sub) },
            onAddSubtask = { text ->
                vm.addTask(
                    CreateTaskRequest(
                        content = text,
                        projectId = fresh.projectId,
                        parentId = fresh.id,
                        quickAdd = false,
                    ),
                )
            },
        )
    }

    if (showSettings) {
        SettingsDialog(
            initialUrl = vm.repo.serverUrl(),
            initialKey = vm.repo.apiKey(),
            themeMode = themeMode,
            onThemeChange = onThemeChange,
            onDismiss = { showSettings = false },
            onSave = { url, key, cb -> vm.saveSettings(url, key, cb) },
            onCheckUpdate = { cb -> vm.checkForUpdate(silent = false, onResult = cb) },
            onInstallUpdate = if (availableUpdate != null) { cb -> vm.installUpdate(cb) } else null,
            onTestReminder = { cb -> vm.sendTestReminder(cb) },
        )
    }

    if (showNewProject) {
        SimpleNameDialog(
            title = "New Project",
            placeholder = "Project name",
            onDismiss = { showNewProject = false },
            onConfirm = { name -> vm.addProject(name); showNewProject = false },
        )
    }

    if (showManageProjects) {
        ManageProjectsDialog(
            projects = projects.filter { !it.isInbox },
            onDismiss = { showManageProjects = false },
            onCreate = { name, color -> vm.addProject(name, color) },
            onUpdate = { id, name, color -> vm.updateProject(id, name, color) },
            onDelete = { proj -> vm.deleteProject(proj) },
        )
    }

    if (showManageLabels) {
        ManageLabelsDialog(
            labels = labels,
            onDismiss = { showManageLabels = false },
            onCreate = { name, color -> vm.addLabel(name, color) },
            onUpdate = { id, name, color -> vm.updateLabel(id, name, color) },
            onDelete = { lbl -> vm.deleteLabel(lbl) },
        )
    }
}

@Composable
private fun SectionHeader(label: String, color: Color) {
    Text(
        text = label,
        color = color,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp, start = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskCard(
    task: TaskEntity,
    projects: List<ProjectEntity>,
    allTasks: List<TaskEntity>,
    today: String,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit,
) {
    val ringColor = priorityColor(task.priority)
    val projName = projects.firstOrNull { it.id == task.projectId }?.name
    val subCount = allTasks.count { it.parentId == task.id }
    val subDone = allTasks.count { it.parentId == task.id && it.completed }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .clickable { onClick() },
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (task.completed) OkGreen else ringColor.copy(alpha = 0.14f))
                    .border(2.dp, if (task.completed) OkGreen else ringColor, CircleShape)
                    .clickable { onToggle() },
                contentAlignment = Alignment.Center,
            ) {
                if (task.completed) {
                    Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.content,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None,
                    color = if (task.completed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                if (task.description.isNotBlank()) {
                    Text(
                        text = task.description,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    if (task.dueDate.isNotEmpty()) {
                        val isOverdue = !task.completed && task.dueDate < today
                        val isToday = task.dueDate == today
                        val dueCol = when {
                            isOverdue -> OverdueRed
                            isToday -> OkGreen
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (task.isRecurring) {
                                Icon(Icons.Default.Repeat, null, tint = dueCol, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(3.dp))
                            }
                            val tm = if (task.dueTime.isNotEmpty()) " ${task.dueTime}" else ""
                            val dur = if (task.durationMins > 0) " · ${task.durationMins}m" else ""
                            Text(
                                text = (if (isToday) "Today" else task.dueDate) + tm + dur,
                                fontSize = 12.sp,
                                color = dueCol,
                            )
                        }
                    }
                    if (task.deadline.isNotEmpty()) {
                        Text("🎯 ${task.deadline}", fontSize = 12.sp, color = PriorityP2)
                    }
                    if (subCount > 0) {
                        Text("↳ $subDone/$subCount", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    task.labelsList().forEach { lbl ->
                        Text("@$lbl", fontSize = 12.sp, color = Color(0xFFC4B5FD))
                    }
                    if (projName != null) {
                        Text("# $projName", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = "Delete task",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun QuickAddSheet(
    projects: List<ProjectEntity>,
    labels: List<LabelEntity>,
    defaultProjectId: Long,
    defaultDue: String,
    defaultLabel: String?,
    today: String,
    onDismiss: () -> Unit,
    onCreateProject: (String, (Long) -> Unit) -> Unit,
    onSubmit: (CreateTaskRequest) -> Unit,
) {
    var content by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var priority by remember { mutableIntStateOf(1) }
    var dueDate by remember { mutableStateOf(defaultDue) }
    var recur by remember { mutableStateOf("") }
    var showDatePicker by remember { mutableStateOf(false) }
    var selectedProjId by remember { mutableStateOf(defaultProjectId) }
    var showInlineNewProj by remember { mutableStateOf(false) }
    var selectedLabels by remember {
        mutableStateOf(if (defaultLabel != null) setOf(defaultLabel) else emptySet())
    }

    val tomorrow = remember(today) {
        runCatching { LocalDate.parse(today).plusDays(1).toString() }.getOrDefault("")
    }
    val nextWeek = remember(today) {
        runCatching { LocalDate.parse(today).plusDays(7).toString() }.getOrDefault("")
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Add Task", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("Task (today, p1-p4, #Project, @label, every week)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description (optional)") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = dueDate == today,
                    onClick = { dueDate = if (dueDate == today) "" else today },
                    label = { Text("Today") },
                )
                FilterChip(
                    selected = dueDate == tomorrow,
                    onClick = { dueDate = if (dueDate == tomorrow) "" else tomorrow },
                    label = { Text("Tomorrow") },
                )
                FilterChip(
                    selected = dueDate == nextWeek,
                    onClick = { dueDate = if (dueDate == nextWeek) "" else nextWeek },
                    label = { Text("+1w") },
                )
                listOf(4 to "P1", 3 to "P2", 2 to "P3", 1 to "P4").forEach { (p, lbl) ->
                    FilterChip(
                        selected = priority == p,
                        onClick = { priority = p },
                        label = { Text(lbl, color = priorityColor(p)) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = dueDate,
                    onValueChange = { dueDate = it },
                    label = { Text("Due (YYYY-MM-DD)") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { showDatePicker = true }) {
                            Icon(Icons.Default.DateRange, "Pick due date")
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = recur,
                    onValueChange = { recur = it },
                    label = { Text("Repeat") },
                    placeholder = { Text("every week") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "" to "No repeat",
                    "every day" to "Daily",
                    "every weekday" to "Weekday",
                    "every week" to "Weekly",
                    "every month" to "Monthly",
                    "every year" to "Yearly",
                ).forEach { (rule, lbl) ->
                    FilterChip(
                        selected = recur == rule,
                        onClick = { recur = rule },
                        label = { Text(lbl, fontSize = 11.sp) },
                    )
                }
            }
            if (showDatePicker) {
                IsoDatePickerDialog(
                    initialIso = dueDate,
                    onDismiss = { showDatePicker = false },
                    onPicked = { picked -> dueDate = picked; showDatePicker = false },
                )
            }
            if (labels.isNotEmpty()) {
                Text("Labels", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    labels.forEach { l ->
                        val active = l.name in selectedLabels
                        FilterChip(
                            selected = active,
                            onClick = {
                                selectedLabels = if (active) selectedLabels - l.name else selectedLabels + l.name
                            },
                            label = { Text("@${l.name}") },
                        )
                    }
                }
            }
            Text("Project", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                projects.forEach { p ->
                    FilterChip(
                        selected = selectedProjId == p.id,
                        onClick = { selectedProjId = p.id },
                        label = { Text(p.name, maxLines = 1) },
                    )
                }
                AssistChip(
                    onClick = { showInlineNewProj = true },
                    label = { Text("+ New") },
                )
            }
            if (showInlineNewProj) {
                SimpleNameDialog(
                    title = "New Project",
                    placeholder = "Project name",
                    onDismiss = { showInlineNewProj = false },
                    onConfirm = { name ->
                        showInlineNewProj = false
                        onCreateProject(name) { newId -> selectedProjId = newId }
                    },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = content.isNotBlank(),
                    onClick = {
                        onSubmit(
                            CreateTaskRequest(
                                content = content.trim(),
                                description = description.trim(),
                                projectId = selectedProjId,
                                priority = if (priority != 1) priority else null,
                                dueDate = dueDate.trim().ifEmpty { null },
                                dueString = recur.trim().ifEmpty { null },
                                isRecurring = if (recur.isNotBlank()) true else null,
                                labels = selectedLabels.toList(),
                                quickAdd = true,
                            ),
                        )
                    },
                ) {
                    Text("Add Task")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TaskDetailSheet(
    task: TaskEntity,
    projects: List<ProjectEntity>,
    labels: List<LabelEntity>,
    subtasks: List<TaskEntity>,
    today: String,
    onDismiss: () -> Unit,
    onCreateProject: (String, (Long) -> Unit) -> Unit,
    onSave: (UpdateTaskRequest) -> Unit,
    onDelete: () -> Unit,
    onToggleSubtask: (TaskEntity) -> Unit,
    onAddSubtask: (String) -> Unit,
) {
    var content by remember(task.id) { mutableStateOf(task.content) }
    var description by remember(task.id) { mutableStateOf(task.description) }
    var priority by remember(task.id) { mutableIntStateOf(task.priority) }
    var projectId by remember(task.id) { mutableStateOf(task.projectId) }
    var showInlineNewProj by remember { mutableStateOf(false) }
    var dueDate by remember(task.id) { mutableStateOf(task.dueDate) }
    var dueTime by remember(task.id) { mutableStateOf(task.dueTime) }
    var durationText by remember(task.id) { mutableStateOf(if (task.durationMins > 0) task.durationMins.toString() else "") }
    var deadline by remember(task.id) { mutableStateOf(task.deadline) }
    var pickDateFor by remember { mutableStateOf<String?>(null) }
    var recur by remember(task.id) { mutableStateOf(if (task.isRecurring) task.dueString else "") }
    var labelsText by remember(task.id) { mutableStateOf(task.labelsCsv) }
    var newSub by remember { mutableStateOf("") }

    val tomorrow = remember(today) {
        runCatching { LocalDate.parse(today).plusDays(1).toString() }.getOrDefault("")
    }
    val nextWeek = remember(today) {
        runCatching { LocalDate.parse(today).plusDays(7).toString() }.getOrDefault("")
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Edit Task", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("Task") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description") },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(4 to "P1", 3 to "P2", 2 to "P3", 1 to "P4").forEach { (p, lbl) ->
                    FilterChip(
                        selected = priority == p,
                        onClick = { priority = p },
                        label = { Text(lbl, color = priorityColor(p)) },
                    )
                }
                AssistChip(onClick = { dueDate = today }, label = { Text("Today") })
                AssistChip(onClick = { dueDate = tomorrow }, label = { Text("Tomorrow") })
                AssistChip(onClick = { dueDate = nextWeek }, label = { Text("+1w") })
                AssistChip(onClick = { dueDate = "" }, label = { Text("Clear") })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = dueDate,
                    onValueChange = { dueDate = it },
                    label = { Text("Due (YYYY-MM-DD)") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { pickDateFor = "due" }) {
                            Icon(Icons.Default.DateRange, "Pick due date")
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = deadline,
                    onValueChange = { deadline = it },
                    label = { Text("Deadline") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { pickDateFor = "deadline" }) {
                            Icon(Icons.Default.DateRange, "Pick deadline")
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = dueTime,
                    onValueChange = { dueTime = it },
                    label = { Text("Time (HH:MM)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = durationText,
                    onValueChange = { durationText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Duration (mins)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            if (pickDateFor != null) {
                IsoDatePickerDialog(
                    initialIso = if (pickDateFor == "due") dueDate else deadline,
                    onDismiss = { pickDateFor = null },
                    onPicked = { picked ->
                        if (pickDateFor == "due") dueDate = picked else deadline = picked
                        pickDateFor = null
                    },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = recur,
                    onValueChange = { recur = it },
                    label = { Text("Recurrence") },
                    placeholder = { Text("every 1st Mar") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = labelsText,
                    onValueChange = { labelsText = it },
                    label = { Text("Labels (comma)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "" to "No repeat",
                    "every day" to "Daily",
                    "every weekday" to "Weekday",
                    "every week" to "Weekly",
                    "every month" to "Monthly",
                    "every year" to "Yearly",
                ).forEach { (rule, lbl) ->
                    FilterChip(
                        selected = recur == rule,
                        onClick = { recur = rule },
                        label = { Text(lbl, fontSize = 11.sp) },
                    )
                }
            }
            if (labels.isNotEmpty()) {
                val curSet = labelsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    labels.forEach { l ->
                        val active = l.name in curSet
                        FilterChip(
                            selected = active,
                            onClick = {
                                val next = if (active) curSet - l.name else curSet + l.name
                                labelsText = next.joinToString(", ")
                            },
                            label = { Text("@${l.name}") },
                        )
                    }
                }
            }
            Text("Project", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                projects.forEach { p ->
                    FilterChip(
                        selected = projectId == p.id,
                        onClick = { projectId = p.id },
                        label = { Text(p.name, maxLines = 1) },
                    )
                }
                AssistChip(
                    onClick = { showInlineNewProj = true },
                    label = { Text("+ New") },
                )
            }
            if (showInlineNewProj) {
                SimpleNameDialog(
                    title = "New Project",
                    placeholder = "Project name",
                    onDismiss = { showInlineNewProj = false },
                    onConfirm = { name ->
                        showInlineNewProj = false
                        onCreateProject(name) { newId -> projectId = newId }
                    },
                )
            }

            HorizontalDivider()
            Text("Subtasks (${subtasks.size})", style = MaterialTheme.typography.labelMedium)
            subtasks.forEach { sub ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleSubtask(sub) }
                        .padding(vertical = 4.dp),
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        null,
                        tint = if (sub.completed) OkGreen else PriorityP4,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        sub.content,
                        textDecoration = if (sub.completed) TextDecoration.LineThrough else TextDecoration.None,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newSub,
                    onValueChange = { newSub = it },
                    placeholder = { Text("Add subtask…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    enabled = newSub.isNotBlank(),
                    onClick = { onAddSubtask(newSub.trim()); newSub = "" },
                ) { Text("Add") }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, null, tint = OverdueRed)
                    Spacer(Modifier.width(4.dp))
                    Text("Delete", color = OverdueRed)
                }
                Row {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = content.isNotBlank(),
                        onClick = {
                            val lblList = labelsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                            onSave(
                                UpdateTaskRequest(
                                    content = content.trim(),
                                    description = description.trim(),
                                    projectId = projectId,
                                    priority = priority,
                                    dueDate = dueDate.trim(),
                                    dueTime = dueTime.trim(),
                                    durationMins = durationText.trim().toIntOrNull() ?: 0,
                                    dueString = recur.trim(),
                                    isRecurring = recur.isNotBlank(),
                                    deadline = deadline.trim(),
                                    labels = lblList,
                                ),
                            )
                        },
                    ) { Text("Save") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManageProjectsDialog(
    projects: List<ProjectEntity>,
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit,
    onUpdate: (Long, String, String) -> Unit,
    onDelete: (ProjectEntity) -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    var newColor by remember { mutableStateOf("blue") }
    var editing by remember { mutableStateOf<ProjectEntity?>(null) }
    var editName by remember { mutableStateOf("") }
    var editColor by remember { mutableStateOf("blue") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manage Projects") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Deleting a project moves its tasks to Inbox (tasks are not deleted).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("New project") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = newName.isNotBlank(),
                        onClick = {
                            onCreate(newName.trim(), newColor)
                            newName = ""
                        },
                    ) { Text("Add") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LABEL_COLORS.forEach { (key, label) ->
                        FilterChip(
                            selected = newColor == key,
                            onClick = { newColor = key },
                            label = { Text(label, fontSize = 11.sp) },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(projectColor(key)),
                                )
                            },
                        )
                    }
                }
                HorizontalDivider()
                if (projects.isEmpty()) {
                    Text("No custom projects yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
                projects.forEach { proj ->
                    if (editing?.id == proj.id) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = editName,
                                onValueChange = { editName = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LABEL_COLORS.forEach { (key, label) ->
                                    FilterChip(
                                        selected = editColor == key,
                                        onClick = { editColor = key },
                                        label = { Text(label, fontSize = 11.sp) },
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                TextButton(onClick = { editing = null }) { Text("Cancel") }
                                Button(
                                    enabled = editName.isNotBlank(),
                                    onClick = {
                                        onUpdate(proj.id, editName.trim(), editColor)
                                        editing = null
                                    },
                                ) { Text("Save") }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(projectColor(proj.color)),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(proj.name, modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = {
                                    editing = proj
                                    editName = proj.name
                                    editColor = proj.color
                                },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Default.Edit, "Rename", modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { onDelete(proj) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Default.Delete, "Delete", tint = OverdueRed, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManageLabelsDialog(
    labels: List<LabelEntity>,
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit,
    onUpdate: (Long, String, String) -> Unit,
    onDelete: (LabelEntity) -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    var newColor by remember { mutableStateOf("blue") }
    var editing by remember { mutableStateOf<LabelEntity?>(null) }
    var editName by remember { mutableStateOf("") }
    var editColor by remember { mutableStateOf("charcoal") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manage Labels") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("New label") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = newName.isNotBlank(),
                        onClick = {
                            onCreate(newName.trim(), newColor)
                            newName = ""
                        },
                    ) { Text("Add") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LABEL_COLORS.forEach { (key, label) ->
                        FilterChip(
                            selected = newColor == key,
                            onClick = { newColor = key },
                            label = { Text(label, fontSize = 11.sp) },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(projectColor(key)),
                                )
                            },
                        )
                    }
                }
                HorizontalDivider()
                if (labels.isEmpty()) {
                    Text("No labels yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
                labels.forEach { lbl ->
                    if (editing?.id == lbl.id) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = editName,
                                onValueChange = { editName = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LABEL_COLORS.forEach { (key, label) ->
                                    FilterChip(
                                        selected = editColor == key,
                                        onClick = { editColor = key },
                                        label = { Text(label, fontSize = 11.sp) },
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                TextButton(onClick = { editing = null }) { Text("Cancel") }
                                Button(
                                    enabled = editName.isNotBlank(),
                                    onClick = {
                                        onUpdate(lbl.id, editName.trim(), editColor)
                                        editing = null
                                    },
                                ) { Text("Save") }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(projectColor(lbl.color)),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("@${lbl.name}", modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = {
                                    editing = lbl
                                    editName = lbl.name
                                    editColor = lbl.color
                                },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Default.Edit, "Rename", modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { onDelete(lbl) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Default.Delete, "Delete", tint = OverdueRed, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun SettingsDialog(
    initialUrl: String,
    initialKey: String,
    themeMode: String,
    onThemeChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String, String, (String) -> Unit) -> Unit,
    onCheckUpdate: ((String) -> Unit) -> Unit,
    onInstallUpdate: (((String) -> Unit) -> Unit)?,
    onTestReminder: ((String) -> Unit) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var key by remember { mutableStateOf(initialKey) }
    var result by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings · v${BuildConfig.VERSION_NAME}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Server URL") },
                    placeholder = { Text("https://todo.example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("API Key (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Theme", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (id, label) ->
                        FilterChip(
                            selected = themeMode == id,
                            onClick = { onThemeChange(id) },
                            label = { Text(label, fontSize = 12.sp) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { result = "Checking…"; onCheckUpdate { result = it } }) {
                        Icon(Icons.Default.SystemUpdate, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Check Update", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { onTestReminder { result = it } }) {
                        Icon(Icons.Default.Notifications, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reminder", fontSize = 12.sp)
                    }
                }
                if (onInstallUpdate != null) {
                    Button(
                        onClick = { result = "Downloading APK…"; onInstallUpdate { result = it } },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Download & Install Update") }
                }
                if (result != null) {
                    Text(result!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                result = "Testing…"
                onSave(url, key) { msg -> result = msg }
            }) { Text("Save & Test") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IsoDatePickerDialog(
    initialIso: String,
    onDismiss: () -> Unit,
    onPicked: (String) -> Unit,
) {
    val initialMillis = remember(initialIso) {
        runCatching {
            LocalDate.parse(initialIso.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }.getOrNull()
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = {
                val ms = state.selectedDateMillis
                if (ms != null) {
                    val picked = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()
                    onPicked(picked)
                } else {
                    onDismiss()
                }
            }) { Text("Select") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DatePicker(state = state)
    }
}

@Composable
private fun SimpleNameDialog(
    title: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(placeholder) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(enabled = text.isNotBlank(), onClick = { onConfirm(text.trim()) }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
