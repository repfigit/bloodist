import Foundation
import Network
import SwiftUI
import UserNotifications

@MainActor
final class TodoStore: ObservableObject {
    @Published var projects: [ProjectItem] = []
    @Published var labels: [LabelItem] = []
    @Published var tasks: [TaskItem] = []
    @Published var today: String = DateHelper.todayIso()
    @Published var nav: NavTarget = .today
    @Published var searchQuery: String = ""
    @Published var isSyncing: Bool = false
    @Published var isSSELive: Bool = false
    @Published var pendingCount: Int = 0
    @Published var statusMessage: String? = nil

    @Published var serverURL: String {
        didSet {
            UserDefaults.standard.set(serverURL, forKey: "todo_server_url")
            api.baseURL = serverURL
            if oldValue != serverURL {
                clearOfflineStateForIdentityChange()
            }
        }
    }
    @Published var apiKey: String {
        didSet {
            UserDefaults.standard.set(apiKey, forKey: "todo_api_key")
            api.apiKey = apiKey
            // Preserve offline work when rotating apiKey on the same serverURL
        }
    }

    private func clearOfflineStateForIdentityChange() {
        syncGen += 1
        // Keep other servers' pendingOps quarantined by origin; only clear active display snapshot
        projects = []
        labels = []
        tasks = []
        persistCache()
    }

    private let offlineStore = OfflineStore()
    private var pendingOps: [PendingOp] = []
    private let api: ApiClient
    private var sseTask: Task<Void, Never>?
    private let pathMonitor = NWPathMonitor()
    private let monitorQueue = DispatchQueue(label: "todo.network.monitor")
    private var syncInFlight = false
    private var needsResync = false
    private var syncGen = 0

    init() {
        let defaultURL = "http://127.0.0.1:8095"
        let savedURL = UserDefaults.standard.string(forKey: "todo_server_url") ?? defaultURL
        let savedKey = UserDefaults.standard.string(forKey: "todo_api_key") ?? ""
        self.serverURL = savedURL
        self.apiKey = savedKey
        self.api = ApiClient(baseURL: savedURL, apiKey: savedKey)

        if let cached = offlineStore.load() {
            self.today = cached.today
            self.projects = cached.projects
            self.labels = cached.labels
            self.tasks = cached.tasks
            self.pendingOps = cached.pendingOps
            self.pendingCount = cached.pendingOps.count
        }

        startNetworkMonitor()
        reconnectSSE()
        Task { await syncNow() }
    }

    deinit {
        sseTask?.cancel()
        pathMonitor.cancel()
    }

    var inboxId: Int64 {
        projects.first(where: { $0.isInbox })?.id ?? projects.first?.id ?? 1
    }

    var openTopLevelTasks: [TaskItem] {
        tasks.filter { !$0.completed && $0.parentId == 0 }
    }

    var inboxCount: Int { openTopLevelTasks.filter { $0.projectId == inboxId }.count }
    var overdueCount: Int { openTopLevelTasks.filter { !$0.dueDate.isEmpty && $0.dueDate < today }.count }
    var todayCount: Int { openTopLevelTasks.filter { !$0.dueDate.isEmpty && $0.dueDate <= today }.count }
    var upcomingCount: Int { openTopLevelTasks.filter { !$0.dueDate.isEmpty && $0.dueDate >= today }.count }
    var completedCount: Int { tasks.filter { $0.completed && $0.parentId == 0 }.count }

    func visibleTasks(for target: NavTarget? = nil) -> [TaskItem] {
        let cur = target ?? nav
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return tasks.filter { t in
            if t.parentId != 0 { return false }
            if !q.isEmpty {
                let hay = "\(t.content) \(t.description) \(t.labels.joined(separator: " "))".lowercased()
                if !hay.contains(q) { return false }
            }
            switch cur {
            case .completed: return t.completed
            case .inbox: return !t.completed && t.projectId == inboxId
            case .today: return !t.completed && !t.dueDate.isEmpty && t.dueDate <= today
            case .upcoming: return !t.completed && !t.dueDate.isEmpty && t.dueDate >= today
            case .allOpen: return !t.completed
            case .project(let pid): return !t.completed && t.projectId == pid
            case .label(let name): return !t.completed && t.labels.contains(where: { $0.caseInsensitiveCompare(name) == .orderedSame })
            }
        }
    }

    func subtasks(of taskId: Int64) -> [TaskItem] {
        tasks.filter { $0.parentId == taskId }
    }

    func projectName(for id: Int64) -> String? {
        projects.first(where: { $0.id == id })?.name
    }

    private func persistCache() {
        pendingCount = pendingOps.count
        offlineStore.save(
            LocalCache(
                today: today,
                projects: projects,
                labels: labels,
                tasks: tasks,
                pendingOps: pendingOps
            )
        )
    }

    private func startNetworkMonitor() {
        pathMonitor.pathUpdateHandler = { [weak self] path in
            if path.status == .satisfied {
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    await self.syncNow()
                    if !self.isSSELive {
                        self.reconnectSSE()
                    }
                }
            }
        }
        pathMonitor.start(queue: monitorQueue)
    }

    func reconnectSSE() {
        sseTask?.cancel()
        sseTask = api.streamSSE(
            onStatus: { [weak self] live in
                Task { @MainActor [weak self] in
                    self?.isSSELive = live
                }
            },
            onSyncEvent: { [weak self] in
                Task { @MainActor [weak self] in
                    await self?.syncNow()
                }
            }
        )
    }

    func syncNow() async {
        if syncInFlight {
            needsResync = true
            return
        }
        syncInFlight = true
        isSyncing = true
        defer {
            syncInFlight = false
            isSyncing = false
        }

        repeat {
            needsResync = false
            let myGen = syncGen
            let curOrigin = serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
            do {
                // 1. Flush queued offline mutations strictly matching the active server origin (quarantine unknown/empty origins)
                let matching = pendingOps.filter { !($0.origin ?? "").isEmpty && $0.origin == curOrigin }
                for op in matching {
                    if myGen != syncGen { break }
                    do {
                        _ = try await api.executeRaw(method: op.method, path: op.path, bodyJson: op.bodyJson)
                        pendingOps.removeAll { $0.id == op.id }
                        persistCache()
                    } catch ApiError.httpStatus(404, _) {
                        pendingOps.removeAll { $0.id == op.id }
                        persistCache()
                    } catch ApiError.httpStatus(let code, _) where op.method == "DELETE" && (code == 401 || code == 403) {
                        if let idx = pendingOps.firstIndex(where: { $0.id == op.id }) {
                            pendingOps[idx].origin = "quarantined:403"
                            persistCache()
                        }
                    }
                }
                if myGen != syncGen { continue }
                // 2. Pull authoritative server snapshot
                let snap = try await api.fetchSync()
                if myGen != syncGen { continue }
                self.today = snap.today
                self.projects = snap.projects
                self.labels = snap.labels
                self.tasks = snap.tasks
                self.statusMessage = nil
                persistCache()
            } catch {
                self.statusMessage = "Offline (\(error.localizedDescription))"
                break
            }
        } while needsResync
    }

    func undoLast() async throws {
        _ = try await api.executeRaw(method: "POST", path: "/api/undo", bodyJson: "{}")
        await syncNow()
    }

    func fetchCalendarUrl() async throws -> String {
        let data = try await api.executeRaw(method: "GET", path: "/api/calendar/token", bodyJson: "")
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let path = obj["url"] as? String else {
            throw ApiError.invalidURL("Invalid calendar feed response")
        }
        let base = serverURL.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        return base + path
    }

    func testConnection() async -> String {
        do {
            let h = try await api.health()
            reconnectSSE()
            await syncNow()
            return "Connected (\(h.app) · \(h.db))"
        } catch {
            return "Unreachable: \(error.localizedDescription)"
        }
    }

    private func encodeJSON<T: Encodable>(_ value: T) -> String {
        guard let data = try? JSONEncoder().encode(value) else { return "{}" }
        return String(data: data, encoding: .utf8) ?? "{}"
    }

    // MARK: - Task Mutations (Offline-First)

    func createTask(_ req: CreateTaskRequest) async {
        let body = encodeJSON(req)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let tempId = -nowMs
        let optimistic = TaskItem(
            id: tempId,
            projectId: req.projectId ?? inboxId,
            sectionId: 0,
            parentId: req.parentId,
            content: req.content,
            description: req.description,
            priority: req.priority ?? 1,
            priorityCode: DateHelper.priorityCode(req.priority ?? 1),
            dueDate: req.dueDate ?? "",
            dueString: req.dueString ?? "",
            isRecurring: req.isRecurring ?? false,
            deadline: req.deadline,
            completed: false,
            completedAt: 0,
            sortOrder: -nowMs,
            labels: req.labels,
            createdAt: nowMs,
            updatedAt: nowMs
        )
        tasks.insert(optimistic, at: 0)
        persistCache()

        do {
            _ = try await api.executeRaw(method: "POST", path: "/api/tasks", bodyJson: body)
            await syncNow()
        } catch {
            pendingOps.append(
                PendingOp(
                    id: UUID(),
                    method: "POST",
                    path: "/api/tasks",
                    bodyJson: body,
                    localTaskId: tempId,
                    createdAt: nowMs,
                    origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
                )
            )
            persistCache()
        }
    }

    func updateTask(_ task: TaskItem, req: UpdateTaskRequest) async {
        let nextPrio = req.priority ?? task.priority
        if let idx = tasks.firstIndex(where: { $0.id == task.id }) {
            var updated = tasks[idx]
            if let c = req.content { updated.content = c }
            if let d = req.description { updated.description = d }
            if let pid = req.projectId { updated.projectId = pid }
            updated.priority = nextPrio
            updated.priorityCode = DateHelper.priorityCode(nextPrio)
            if let dd = req.dueDate { updated.dueDate = dd }
            if let ds = req.dueString { updated.dueString = ds }
            if let rec = req.isRecurring { updated.isRecurring = rec }
            if let dl = req.deadline { updated.deadline = dl }
            if let lbls = req.labels { updated.labels = lbls }
            updated.updatedAt = Int64(Date().timeIntervalSince1970 * 1000)
            tasks[idx] = updated
            persistCache()

            if task.id < 0 {
                let createReq = CreateTaskRequest(
                    content: updated.content,
                    description: updated.description,
                    projectId: updated.projectId,
                    parentId: updated.parentId,
                    priority: updated.priority,
                    dueDate: updated.dueDate.isEmpty ? nil : updated.dueDate,
                    dueString: updated.dueString.isEmpty ? nil : updated.dueString,
                    isRecurring: updated.isRecurring,
                    deadline: updated.deadline,
                    labels: updated.labels,
                    quickAdd: false
                )
                if let opIdx = pendingOps.firstIndex(where: { $0.localTaskId == task.id && $0.method == "POST" }) {
                    pendingOps[opIdx].bodyJson = encodeJSON(createReq)
                    persistCache()
                }
                return
            }
        }

        let body = encodeJSON(req)
        do {
            _ = try await api.executeRaw(method: "PATCH", path: "/api/tasks/\(task.id)", bodyJson: body)
            await syncNow()
        } catch {
            pendingOps.append(
                PendingOp(
                    id: UUID(),
                    method: "PATCH",
                    path: "/api/tasks/\(task.id)",
                    bodyJson: body,
                    localTaskId: 0,
                    createdAt: Int64(Date().timeIntervalSince1970 * 1000),
                    origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
                )
            )
            persistCache()
        }
    }

    func toggleComplete(_ task: TaskItem) async {
        let action = task.completed ? "reopen" : "complete"
        if let idx = tasks.firstIndex(where: { $0.id == task.id }) {
            if !task.isRecurring {
                tasks[idx].completed.toggle()
            }
            persistCache()
        }
        if task.id < 0 {
            // Preserve offline-created task and patch its queued POST /api/tasks payload with completed state
            let nextCompleted = !task.completed
            if let idx = pendingOps.firstIndex(where: { $0.localTaskId == task.id && $0.method == "POST" && $0.path == "/api/tasks" }),
               let data = pendingOps[idx].bodyJson.data(using: .utf8),
               var obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
                obj["completed"] = nextCompleted
                if let patched = try? JSONSerialization.data(withJSONObject: obj),
                   let str = String(data: patched, encoding: .utf8) {
                    pendingOps[idx].bodyJson = str
                }
                persistCache()
            }
            return
        }
        do {
            _ = try await api.executeRaw(method: "POST", path: "/api/tasks/\(task.id)/\(action)", bodyJson: "{}")
            await syncNow()
        } catch {
            pendingOps.append(
                PendingOp(
                    id: UUID(),
                    method: "POST",
                    path: "/api/tasks/\(task.id)/\(action)",
                    bodyJson: "{}",
                    localTaskId: 0,
                    createdAt: Int64(Date().timeIntervalSince1970 * 1000),
                    origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
                )
            )
            persistCache()
        }
    }

    func deleteTask(_ task: TaskItem) async {
        tasks.removeAll { $0.id == task.id }
        if task.id < 0 {
            pendingOps.removeAll { $0.localTaskId == task.id }
            persistCache()
            return
        }
        persistCache()
        let reqOrigin = serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            _ = try await api.executeRaw(method: "DELETE", path: "/api/tasks/\(task.id)", bodyJson: "")
            await syncNow()
        } catch ApiError.httpStatus(let code, _) where code == 401 || code == 403 {
            statusMessage = "Delete denied (HTTP \(code))"
            await syncNow()
        } catch {
            pendingOps.append(
                PendingOp(
                    id: UUID(),
                    method: "DELETE",
                    path: "/api/tasks/\(task.id)",
                    bodyJson: "",
                    localTaskId: 0,
                    createdAt: Int64(Date().timeIntervalSince1970 * 1000),
                    origin: reqOrigin
                )
            )
            persistCache()
        }
    }

    func rescheduleTask(_ task: TaskItem, offsetDays: Int) async {
        let targetDate = DateHelper.addDays(today, days: offsetDays)
        await updateTask(task, req: UpdateTaskRequest(dueDate: targetDate))
    }

    func rescheduleAllOverdueToToday() async {
        let overdue = openTopLevelTasks.filter { !$0.dueDate.isEmpty && $0.dueDate < today }
        for t in overdue {
            await updateTask(t, req: UpdateTaskRequest(dueDate: today))
        }
    }

    func reorderVisibleTasks(ids: [Int64]) async {
        let body = encodeJSON(ReorderTasksRequest(ids: ids))
        do {
            _ = try await api.executeRaw(method: "POST", path: "/api/tasks/reorder", bodyJson: body)
            await syncNow()
        } catch {
            pendingOps.append(
                PendingOp(
                    id: UUID(),
                    method: "POST",
                    path: "/api/tasks/reorder",
                    bodyJson: body,
                    localTaskId: 0,
                    createdAt: Int64(Date().timeIntervalSince1970 * 1000),
                    origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
                )
            )
            persistCache()
        }
    }

    // MARK: - Projects, Labels & Comments

    @discardableResult
    func createProject(name: String, color: String = "blue") async -> Int64 {
        let req = CreateProjectRequest(name: name, color: color)
        let body = encodeJSON(req)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let tempId = -nowMs
        projects.append(ProjectItem(id: tempId, name: name, color: color, isInbox: false, isFavorite: false, sortOrder: nowMs, openCount: 0))
        persistCache()
        do {
            let data = try await api.executeRaw(method: "POST", path: "/api/projects", bodyJson: body)
            let created = try? JSONDecoder().decode(ProjectItem.self, from: data)
            await syncNow()
            return created?.id ?? tempId
        } catch {
            pendingOps.append(PendingOp(id: UUID(), method: "POST", path: "/api/projects", bodyJson: body, localTaskId: 0, createdAt: nowMs, origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)))
            persistCache()
            return tempId
        }
    }

    func updateProject(id: Int64, name: String, color: String) async {
        if let idx = projects.firstIndex(where: { $0.id == id }) {
            projects[idx].name = name
            projects[idx].color = color
            persistCache()
        }
        if id < 0 { return }
        let body = encodeJSON(UpdateProjectRequest(name: name, color: color))
        do {
            _ = try await api.executeRaw(method: "PATCH", path: "/api/projects/\(id)", bodyJson: body)
            await syncNow()
        } catch {
            pendingOps.append(PendingOp(id: UUID(), method: "PATCH", path: "/api/projects/\(id)", bodyJson: body, localTaskId: 0, createdAt: Int64(Date().timeIntervalSince1970 * 1000), origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)))
            persistCache()
        }
    }

    func deleteProject(_ project: ProjectItem) async {
        guard !project.isInbox else { return }
        let fallbackInbox = inboxId
        projects.removeAll { $0.id == project.id }
        for i in tasks.indices where tasks[i].projectId == project.id {
            tasks[i].projectId = fallbackInbox
        }
        if case .project(let pid) = nav, pid == project.id {
            nav = .inbox
        }
        persistCache()
        if project.id < 0 { return }
        do {
            _ = try await api.executeRaw(method: "DELETE", path: "/api/projects/\(project.id)", bodyJson: "")
            await syncNow()
        } catch ApiError.httpStatus(let code, _) where code == 401 || code == 403 {
            statusMessage = "Delete denied (HTTP \(code))"
            await syncNow()
        } catch {
            pendingOps.append(PendingOp(id: UUID(), method: "DELETE", path: "/api/projects/\(project.id)", bodyJson: "", localTaskId: 0, createdAt: Int64(Date().timeIntervalSince1970 * 1000), origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)))
            persistCache()
        }
    }

    func createLabel(name: String, color: String = "charcoal") async {
        let req = CreateLabelRequest(name: name, color: color)
        let body = encodeJSON(req)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        labels.append(LabelItem(id: -nowMs, name: name, color: color, isFavorite: 0))
        persistCache()
        do {
            _ = try await api.executeRaw(method: "POST", path: "/api/labels", bodyJson: body)
            await syncNow()
        } catch {
            pendingOps.append(PendingOp(id: UUID(), method: "POST", path: "/api/labels", bodyJson: body, localTaskId: 0, createdAt: nowMs, origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)))
            persistCache()
        }
    }

    func updateLabel(id: Int64, name: String, color: String) async {
        let oldName = labels.first(where: { $0.id == id })?.name
        if let idx = labels.firstIndex(where: { $0.id == id }) {
            labels[idx].name = name
            labels[idx].color = color
        }
        if let oldName, oldName != name {
            for i in tasks.indices {
                tasks[i].labels = tasks[i].labels.map { $0 == oldName ? name : $0 }
            }
        }
        persistCache()
        if id < 0 { return }
        let body = encodeJSON(UpdateLabelRequest(name: name, color: color))
        do {
            _ = try await api.executeRaw(method: "PATCH", path: "/api/labels/\(id)", bodyJson: body)
            await syncNow()
        } catch {
            pendingOps.append(PendingOp(id: UUID(), method: "PATCH", path: "/api/labels/\(id)", bodyJson: body, localTaskId: 0, createdAt: Int64(Date().timeIntervalSince1970 * 1000), origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)))
            persistCache()
        }
    }

    func deleteLabel(_ label: LabelItem) async {
        labels.removeAll { $0.id == label.id }
        for i in tasks.indices {
            tasks[i].labels.removeAll { $0 == label.name }
        }
        if case .label(let activeName) = nav, activeName == label.name {
            nav = .today
        }
        persistCache()
        if label.id < 0 { return }
        do {
            _ = try await api.executeRaw(method: "DELETE", path: "/api/labels/\(label.id)", bodyJson: "")
            await syncNow()
        } catch ApiError.httpStatus(let code, _) where code == 401 || code == 403 {
            statusMessage = "Delete denied (HTTP \(code))"
            await syncNow()
        } catch {
            pendingOps.append(PendingOp(id: UUID(), method: "DELETE", path: "/api/labels/\(label.id)", bodyJson: "", localTaskId: 0, createdAt: Int64(Date().timeIntervalSince1970 * 1000), origin: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)))
            persistCache()
        }
    }

    func fetchComments(taskId: Int64) async -> [CommentItem] {
        guard taskId > 0 else { return [] }
        return (try? await api.fetchComments(taskId: taskId)) ?? []
    }

    func addComment(taskId: Int64, content: String) async {
        guard taskId > 0 else { return }
        _ = try? await api.postComment(taskId: taskId, content: content)
    }

    func deleteComment(id: Int64) async {
        try? await api.deleteComment(id: id)
    }

    // MARK: - Local Reminders

    func sendTestReminder() async -> String {
        let center = UNUserNotificationCenter.current()
        do {
            let granted = try await center.requestAuthorization(options: [.alert, .sound, .badge])
            guard granted else { return "Notifications permission denied in System Settings" }
            let due = openTopLevelTasks.filter { !$0.dueDate.isEmpty && $0.dueDate <= today }
            let ov = due.filter { $0.dueDate < today }.count
            let td = due.filter { $0.dueDate == today }.count

            let content = UNMutableNotificationContent()
            if due.isEmpty {
                content.title = "Todo: All caught up!"
                content.body = "No overdue or due-today tasks."
            } else {
                content.title = ov > 0 ? "\(td) due today · \(ov) overdue" : "\(td) tasks due today"
                content.body = due.prefix(4).map { "• \($0.content)" }.joined(separator: "\n")
            }
            content.sound = .default

            let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 1, repeats: false)
            let req = UNNotificationRequest(identifier: "todo_due_summary", content: content, trigger: trigger)
            try await center.add(req)
            return "Reminder scheduled!"
        } catch {
            return "Reminder failed: \(error.localizedDescription)"
        }
    }
}
