import SwiftUI

struct ContentView: View {
    @ObservedObject var store: TodoStore
    @Environment(\.scenePhase) private var scenePhase
    @State private var showQuickAdd = false
    @State private var editingTaskId: Int64? = nil
    @State private var showSettings = false
    @State private var showManageProjects = false
    @State private var showManageLabels = false
    @State private var showNewProject = false
    @State private var newProjectName = ""
    @State private var toastText: String? = nil

    private var navSelection: Binding<NavTarget?> {
        Binding(
            get: { store.nav },
            set: { if let v = $0 { store.nav = v } }
        )
    }

    private var titleText: String {
        switch store.nav {
        case .inbox: return "Inbox"
        case .today: return "Today"
        case .upcoming: return "Upcoming"
        case .allOpen: return "All Open"
        case .completed: return "Completed"
        case .project(let id): return store.projectName(for: id) ?? "Project"
        case .label(let name): return "@\(name)"
        }
    }

    @Environment(\.openURL) private var openURL
    @AppStorage("starPromptFirstSeen") private var starFirstSeen: Double = 0
    @AppStorage("starPromptLastShown") private var starLastShown: Double = 0
    @AppStorage("starPromptNever") private var starNever: Bool = false

    private var shouldShowStarPrompt: Bool {
        if starNever || starFirstSeen <= 0 { return false }
        let ref = starLastShown > 0 ? starLastShown : starFirstSeen
        return (Date().timeIntervalSince1970 - ref) >= (14 * 24 * 60 * 60)
    }

    var body: some View {
        NavigationSplitView {
            List(selection: navSelection) {
                Section {
                    Button {
                        showQuickAdd = true
                    } label: {
                        Label("Add Task", systemImage: "plus.circle.fill")
                            .font(.body.weight(.semibold))
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(TodoPalette.accent)
                    .listRowInsets(EdgeInsets(top: 6, leading: 8, bottom: 6, trailing: 8))
                    .listRowBackground(Color.clear)
                }

                Section {
                    navRow("Inbox", systemImage: "tray", count: store.inboxCount, warn: false)
                        .tag(NavTarget.inbox)
                    navRow("Today", systemImage: "calendar", count: store.todayCount, warn: store.overdueCount > 0)
                        .tag(NavTarget.today)
                    navRow("Upcoming", systemImage: "calendar.badge.clock", count: store.upcomingCount, warn: false)
                        .tag(NavTarget.upcoming)
                    navRow("All Open", systemImage: "list.bullet", count: store.openTopLevelTasks.count, warn: false)
                        .tag(NavTarget.allOpen)
                    navRow("Completed", systemImage: "checkmark.circle", count: store.completedCount, warn: false)
                        .tag(NavTarget.completed)
                }

                Section {
                    ForEach(store.projects.filter { !$0.isInbox }) { proj in
                        let cnt = store.openTopLevelTasks.filter { $0.projectId == proj.id }.count
                        HStack {
                            Circle()
                                .fill(TodoPalette.namedColor(proj.color))
                                .frame(width: 9, height: 9)
                            Text(proj.name)
                                .lineLimit(1)
                            Spacer()
                            if cnt > 0 {
                                Text("\(cnt)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .tag(NavTarget.project(proj.id))
                    }
                } header: {
                    HStack {
                        Text("Projects")
                        Spacer()
                        Button {
                            showManageProjects = true
                        } label: {
                            Image(systemName: "slider.horizontal.3")
                        }
                        .buttonStyle(.plain)
                        Button {
                            newProjectName = ""
                            showNewProject = true
                        } label: {
                            Image(systemName: "plus")
                        }
                        .buttonStyle(.plain)
                    }
                }

                Section {
                    ForEach(store.labels) { lbl in
                        let cnt = store.openTopLevelTasks.filter { $0.labels.contains(lbl.name) }.count
                        HStack {
                            Image(systemName: "tag.fill")
                                .font(.caption)
                                .foregroundStyle(TodoPalette.namedColor(lbl.color))
                            Text("@\(lbl.name)")
                                .lineLimit(1)
                            Spacer()
                            if cnt > 0 {
                                Text("\(cnt)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .tag(NavTarget.label(lbl.name))
                    }
                } header: {
                    HStack {
                        Text("Labels")
                        Spacer()
                        Button {
                            showManageLabels = true
                        } label: {
                            Image(systemName: "slider.horizontal.3")
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .navigationTitle("Bloodist")
            .onAppear {
                if starFirstSeen == 0 {
                    starFirstSeen = Date().timeIntervalSince1970
                }
            }
            .toolbar {
                ToolbarItem(placement: .automatic) {
                    Circle()
                        .fill(store.isSSELive ? TodoPalette.okGreen : TodoPalette.p4)
                        .frame(width: 9, height: 9)
                        .help(store.isSSELive ? "Live SSE connected" : "Offline / reconnecting")
                }
            }
        } detail: {
            VStack(spacing: 0) {
                if shouldShowStarPrompt {
                    HStack(spacing: 8) {
                        Text("★ Enjoying Bloodist? Star it on GitHub.")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(TodoPalette.p2)
                        Spacer()
                        Button("★ Star") {
                            starNever = true
                            if let url = URL(string: "https://github.com/repfigit/bloodist") {
                                openURL(url)
                            }
                        }
                        .font(.caption.weight(.semibold))
                        Button("Later") {
                            starLastShown = Date().timeIntervalSince1970
                        }
                        .font(.caption)
                        Button("Don't ask again") {
                            starNever = true
                        }
                        .font(.caption)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(TodoPalette.p2.opacity(0.14))
                }

                if let msg = store.statusMessage {
                    HStack {
                        Image(systemName: "wifi.slash")
                        Text(msg)
                            .font(.caption)
                        Spacer()
                        if store.pendingCount > 0 {
                            Text("\(store.pendingCount) queued")
                                .font(.caption.weight(.semibold))
                        }
                        Button("Settings") { showSettings = true }
                            .font(.caption)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(TodoPalette.overdue.opacity(0.15))
                    .foregroundStyle(TodoPalette.overdue)
                }

                let visible = store.visibleTasks()
                if visible.isEmpty {
                    ContentUnavailableView(
                        "All clear",
                        systemImage: "checkmark.circle",
                        description: Text("Press + to add a task.")
                    )
                } else {
                    List {
                        if store.nav == .today {
                            let overdue = visible.filter { $0.dueDate < store.today }.sorted { $0.dueDate < $1.dueDate }
                            let dueToday = visible.filter { $0.dueDate == store.today }
                            if !dueToday.isEmpty {
                                Section {
                                    ForEach(dueToday) { task in row(task) }
                                } header: {
                                    Text("Today · \(store.today) (\(dueToday.count))")
                                        .foregroundStyle(TodoPalette.okGreen)
                                }
                            }
                            if !overdue.isEmpty {
                                Section {
                                    ForEach(overdue) { task in row(task) }
                                } header: {
                                    HStack {
                                        Text("Overdue (\(overdue.count))")
                                            .foregroundStyle(TodoPalette.overdue)
                                        Spacer()
                                        Button("Reschedule all to Today") {
                                            Task { await store.rescheduleAllOverdueToToday() }
                                        }
                                        .font(.caption)
                                        .buttonStyle(.plain)
                                        .foregroundStyle(TodoPalette.overdue)
                                    }
                                }
                            }
                        } else if store.nav == .upcoming {
                            let grouped = Dictionary(grouping: visible, by: { $0.dueDate })
                            ForEach(grouped.keys.sorted(), id: \.self) { date in
                                let items = grouped[date] ?? []
                                Section(date == store.today ? "Today · \(date) (\(items.count))" : "\(date) (\(items.count))") {
                                    ForEach(items) { task in row(task) }
                                }
                            }
                        } else {
                            ForEach(visible) { task in row(task) }
                                .onMove { from, to in
                                    var ids = visible.map { $0.id }
                                    ids.move(fromOffsets: from, toOffset: to)
                                    Task { await store.reorderVisibleTasks(ids: ids) }
                                }
                        }
                    }
                    .refreshable {
                        await store.syncNow()
                    }
                }
            if let toast = toastText {
                Text(toast)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(TodoPalette.okGreen)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(TodoPalette.okGreen.opacity(0.16))
                    .clipShape(Capsule())
                    .padding(.bottom, 10)
            }
            }
            .navigationTitle(titleText)
            .searchable(text: $store.searchQuery, prompt: "Search tasks…")
            .toolbar {
                ToolbarItemGroup(placement: .primaryAction) {
                    Button {
                        Task { await store.syncNow() }
                    } label: {
                        Image(systemName: store.isSyncing ? "arrow.triangle.2.circlepath.circle.fill" : "arrow.clockwise")
                    }
                    .keyboardShortcut("r", modifiers: .command)
                    .help("Sync now")

                    Button {
                        showSettings = true
                    } label: {
                        Image(systemName: "gearshape")
                    }
                    .help("Settings")

                    Button {
                        showQuickAdd = true
                    } label: {
                        Label("Add Task", systemImage: "plus")
                    }
                    .keyboardShortcut("n", modifiers: .command)
                }
            }
        }
        .sheet(isPresented: $showQuickAdd) {
            QuickAddSheet(store: store) { msg in
                toastText = msg
                Task {
                    try? await Task.sleep(for: .seconds(3))
                    if toastText == msg { toastText = nil }
                }
            }
        }
        .sheet(item: Binding(
            get: { editingTaskId.map { IdentifiableId(id: $0) } },
            set: { editingTaskId = $0?.id }
        )) { wrapped in
            TaskDetailSheet(store: store, taskId: wrapped.id)
        }
        .sheet(isPresented: $showManageProjects) {
            ManageProjectsSheet(store: store)
        }
        .sheet(isPresented: $showManageLabels) {
            ManageLabelsSheet(store: store)
        }
        .sheet(isPresented: $showSettings) {
            SettingsSheet(store: store)
        }
        .alert("New Project", isPresented: $showNewProject) {
            TextField("Project name", text: $newProjectName)
            Button("Create") {
                let n = newProjectName.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !n.isEmpty else { return }
                Task { await store.createProject(name: n) }
            }
            Button("Cancel", role: .cancel) {}
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                Task { await store.syncNow() }
                if !store.isSSELive { store.reconnectSSE() }
            }
        }
    }

    @ViewBuilder
    private func navRow(_ label: String, systemImage: String, count: Int, warn: Bool) -> some View {
        HStack {
            Label(label, systemImage: systemImage)
            Spacer()
            if count > 0 {
                Text("\(count)")
                    .font(.caption)
                    .foregroundStyle(warn ? TodoPalette.overdue : .secondary)
            }
        }
    }

    private func row(_ task: TaskItem) -> some View {
        let subs = store.subtasks(of: task.id)
        let showProj: String? = {
            if case .project = store.nav { return nil }
            return store.projectName(for: task.projectId)
        }()
        return TaskRowView(
            task: task,
            today: store.today,
            projectName: showProj,
            subTotal: subs.count,
            subDone: subs.filter(\.completed).count,
            onToggle: { Task { await store.toggleComplete(task) } },
            onReschedule: { days in Task { await store.rescheduleTask(task, offsetDays: days) } },
            onDelete: { Task { await store.deleteTask(task) } },
            onSelect: { editingTaskId = task.id }
        )
    }
}

private struct IdentifiableId: Identifiable {
    let id: Int64
}
