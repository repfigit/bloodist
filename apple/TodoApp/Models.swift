import Foundation

// MARK: - API Models (matching Blood server JSON)

struct ProjectItem: Codable, Identifiable, Equatable, Hashable {
    let id: Int64
    var name: String
    var color: String
    var isInbox: Bool
    var isFavorite: Bool
    var sortOrder: Int64
    var openCount: Int64

    enum CodingKeys: String, CodingKey {
        case id, name, color
        case isInbox = "is_inbox"
        case isFavorite = "is_favorite"
        case sortOrder = "sort_order"
        case openCount = "open_count"
    }
}

struct LabelItem: Codable, Identifiable, Equatable, Hashable {
    let id: Int64
    var name: String
    var color: String
    var isFavorite: Int64

    enum CodingKeys: String, CodingKey {
        case id, name, color
        case isFavorite = "is_favorite"
    }
}

struct TaskItem: Codable, Identifiable, Equatable, Hashable {
    let id: Int64
    var projectId: Int64
    var sectionId: Int64
    var parentId: Int64
    var content: String
    var description: String
    var priority: Int
    var priorityCode: String
    var dueDate: String
    var dueTime: String?
    var durationMins: Int?
    var dueString: String
    var isRecurring: Bool
    var deadline: String
    var completed: Bool
    var completedAt: Int64
    var sortOrder: Int64
    var labels: [String]
    var createdAt: Int64
    var updatedAt: Int64

    enum CodingKeys: String, CodingKey {
        case id, content, description, priority, deadline, completed, labels
        case projectId = "project_id"
        case sectionId = "section_id"
        case parentId = "parent_id"
        case priorityCode = "priority_code"
        case dueDate = "due_date"
        case dueTime = "due_time"
        case durationMins = "duration_mins"
        case dueString = "due_string"
        case isRecurring = "is_recurring"
        case completedAt = "completed_at"
        case sortOrder = "sort_order"
        case createdAt = "created_at"
        case updatedAt = "updated_at"
    }
}

struct CommentItem: Codable, Identifiable, Equatable {
    let id: Int64
    let taskId: Int64
    let content: String
    let createdAt: Int64

    enum CodingKeys: String, CodingKey {
        case id, content
        case taskId = "task_id"
        case createdAt = "created_at"
    }
}

struct ViewCounts: Codable, Equatable {
    var inbox: Int64 = 0
    var today: Int64 = 0
    var overdue: Int64 = 0
    var upcoming: Int64 = 0
    var completed: Int64 = 0
    var totalOpen: Int64 = 0

    enum CodingKeys: String, CodingKey {
        case inbox, today, overdue, upcoming, completed
        case totalOpen = "total_open"
    }
}

struct SyncSnapshot: Codable {
    var today: String
    var serverTimeMs: Int64
    var counts: ViewCounts
    var projects: [ProjectItem]
    var labels: [LabelItem]
    var tasks: [TaskItem]

    enum CodingKeys: String, CodingKey {
        case today, counts, projects, labels, tasks
        case serverTimeMs = "server_time_ms"
    }
}

struct HealthResponse: Codable {
    let ok: Bool
    let app: String
    let db: String
    let sse: Bool
}

// MARK: - Requests

struct CreateTaskRequest: Codable {
    var content: String
    var description: String = ""
    var projectId: Int64? = nil
    var parentId: Int64 = 0
    var priority: Int? = nil
    var dueDate: String? = nil
    var dueString: String? = nil
    var isRecurring: Bool? = nil
    var deadline: String = ""
    var labels: [String] = []
    var quickAdd: Bool = true

    enum CodingKeys: String, CodingKey {
        case content, description, priority, deadline, labels
        case projectId = "project_id"
        case parentId = "parent_id"
        case dueDate = "due_date"
        case dueString = "due_string"
        case isRecurring = "is_recurring"
        case quickAdd = "quick_add"
    }
}

struct UpdateTaskRequest: Codable {
    var content: String? = nil
    var description: String? = nil
    var projectId: Int64? = nil
    var priority: Int? = nil
    var dueDate: String? = nil
    var dueString: String? = nil
    var isRecurring: Bool? = nil
    var deadline: String? = nil
    var labels: [String]? = nil

    enum CodingKeys: String, CodingKey {
        case content, description, priority, deadline, labels
        case projectId = "project_id"
        case dueDate = "due_date"
        case dueString = "due_string"
        case isRecurring = "is_recurring"
    }
}

struct CreateProjectRequest: Codable {
    let name: String
    let color: String
}

struct UpdateProjectRequest: Codable {
    let name: String?
    let color: String?
}

struct CreateLabelRequest: Codable {
    let name: String
    let color: String
}

struct UpdateLabelRequest: Codable {
    let name: String?
    let color: String?
}

struct CreateCommentRequest: Codable {
    let content: String
}

struct ReorderTasksRequest: Codable {
    let ids: [Int64]
}

// MARK: - Offline Outbox & Local Cache

struct PendingOp: Codable, Identifiable {
    let id: UUID
    let method: String
    let path: String
    var bodyJson: String
    let localTaskId: Int64
    let createdAt: Int64
    var origin: String? = nil
}

struct LocalCache: Codable {
    var today: String
    var projects: [ProjectItem]
    var labels: [LabelItem]
    var tasks: [TaskItem]
    var pendingOps: [PendingOp]
}

enum NavTarget: Hashable, Identifiable {
    case inbox
    case today
    case upcoming
    case allOpen
    case completed
    case project(Int64)
    case label(String)

    var id: String {
        switch self {
        case .inbox: return "inbox"
        case .today: return "today"
        case .upcoming: return "upcoming"
        case .allOpen: return "allOpen"
        case .completed: return "completed"
        case .project(let id): return "project_\(id)"
        case .label(let name): return "label_\(name)"
        }
    }
}

enum DateHelper {
    private static let formatter: DateFormatter = {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    static func todayIso() -> String {
        formatter.string(from: Date())
    }

    static func parseIso(_ raw: String) -> Date? {
        formatter.date(from: String(raw.prefix(10)))
    }

    static func formatIso(_ date: Date) -> String {
        formatter.string(from: date)
    }

    static func addDays(_ baseIso: String, days: Int) -> String {
        let base = formatter.date(from: baseIso) ?? Date()
        let next = Calendar(identifier: .gregorian).date(byAdding: .day, value: days, to: base) ?? base
        return formatter.string(from: next)
    }

    static func priorityCode(_ p: Int) -> String {
        switch p {
        case 4: return "P1"
        case 3: return "P2"
        case 2: return "P3"
        default: return "P4"
        }
    }
}
