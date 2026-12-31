import Foundation

enum ApiError: LocalizedError {
    case invalidURL(String)
    case httpStatus(Int, String)

    var errorDescription: String? {
        switch self {
        case .invalidURL(let u): return "Invalid URL: \(u)"
        case .httpStatus(let code, let msg): return "HTTP \(code)\(msg.isEmpty ? "" : ": \(msg)")"
        }
    }
}

final class ApiClient: @unchecked Sendable {
    var baseURL: String
    var apiKey: String

    private let session: URLSession
    private let sseSession: URLSession

    init(baseURL: String, apiKey: String) {
        self.baseURL = baseURL
        self.apiKey = apiKey

        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 10
        cfg.timeoutIntervalForResource = 20
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        cfg.urlCache = nil
        self.session = URLSession(configuration: cfg)

        let sseCfg = URLSessionConfiguration.default
        sseCfg.timeoutIntervalForRequest = TimeInterval.infinity
        sseCfg.timeoutIntervalForResource = TimeInterval.infinity
        sseCfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        sseCfg.urlCache = nil
        self.sseSession = URLSession(configuration: sseCfg)
    }

    private func makeRequest(method: String, path: String, body: Data? = nil) throws -> URLRequest {
        let trimmed = baseURL.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let url = URL(string: trimmed + path) else {
            throw ApiError.invalidURL(trimmed + path)
        }
        var req = URLRequest(url: url)
        req.httpMethod = method
        if let body {
            req.httpBody = body
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if !key.isEmpty {
            req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        }
        return req
    }

    func executeRaw(method: String, path: String, bodyJson: String) async throws -> Data {
        let bodyData = bodyJson.isEmpty ? nil : Data(bodyJson.utf8)
        let req = try makeRequest(method: method, path: path, body: bodyData)
        let (data, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse else {
            throw ApiError.httpStatus(0, "Non-HTTP response")
        }
        guard (200..<300).contains(http.statusCode) else {
            let text = String(data: data, encoding: .utf8) ?? ""
            throw ApiError.httpStatus(http.statusCode, text)
        }
        return data
    }

    func health() async throws -> HealthResponse {
        let data = try await executeRaw(method: "GET", path: "/health", bodyJson: "")
        return try JSONDecoder().decode(HealthResponse.self, from: data)
    }

    func fetchSync() async throws -> SyncSnapshot {
        let data = try await executeRaw(method: "GET", path: "/api/sync", bodyJson: "")
        return try JSONDecoder().decode(SyncSnapshot.self, from: data)
    }

    func fetchComments(taskId: Int64) async throws -> [CommentItem] {
        let data = try await executeRaw(method: "GET", path: "/api/tasks/\(taskId)/comments", bodyJson: "")
        return try JSONDecoder().decode([CommentItem].self, from: data)
    }

    func postComment(taskId: Int64, content: String) async throws -> CommentItem {
        let body = String(data: try JSONEncoder().encode(CreateCommentRequest(content: content)), encoding: .utf8) ?? "{}"
        let data = try await executeRaw(method: "POST", path: "/api/tasks/\(taskId)/comments", bodyJson: body)
        return try JSONDecoder().decode(CommentItem.self, from: data)
    }

    func deleteComment(id: Int64) async throws {
        _ = try await executeRaw(method: "DELETE", path: "/api/comments/\(id)", bodyJson: "")
    }

    func streamSSE(
        onStatus: @escaping @Sendable (Bool) -> Void,
        onSyncEvent: @escaping @Sendable () -> Void
    ) -> Task<Void, Never> {
        Task {
            while !Task.isCancelled {
                do {
                    let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
                    let path = key.isEmpty ? "/api/events" : "/api/events?token=\(key)"
                    let req = try makeRequest(method: "GET", path: path)
                    let (bytes, resp) = try await sseSession.bytes(for: req)
                    guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                        onStatus(false)
                        try? await Task.sleep(for: .seconds(4))
                        continue
                    }
                    onStatus(true)
                    var currentEvent = ""
                    for try await line in bytes.lines {
                        if Task.isCancelled { break }
                        if line.hasPrefix("event:") {
                            currentEvent = line.dropFirst(6).trimmingCharacters(in: .whitespaces)
                        } else if line.hasPrefix("data:") {
                            if currentEvent == "sync" {
                                onSyncEvent()
                            }
                        } else if line.isEmpty {
                            currentEvent = ""
                        }
                    }
                    onStatus(false)
                } catch {
                    onStatus(false)
                }
                if !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(4))
                }
            }
        }
    }
}
