import SwiftUI

@main
struct TodoAppleApp: App {
    @StateObject private var store = TodoStore()
    @State private var menuQuickText: String = ""
    @AppStorage("appTheme") private var appTheme: String = "system"

    private var colorScheme: ColorScheme? {
        switch appTheme {
        case "light": return .light
        case "dark": return .dark
        default: return nil
        }
    }

    var body: some Scene {
        WindowGroup {
            ContentView(store: store)
                .tint(TodoPalette.accent)
                .preferredColorScheme(colorScheme)
        }
        #if os(macOS)
        .defaultSize(width: 980, height: 680)
        #endif

        #if os(macOS)
        MenuBarExtra {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("Today (\(store.todayCount))")
                        .font(.headline)
                    Spacer()
                    if store.overdueCount > 0 {
                        Text("\(store.overdueCount) overdue")
                            .font(.caption)
                            .foregroundStyle(TodoPalette.overdue)
                    }
                }
                HStack {
                    TextField("Quick add…", text: $menuQuickText)
                        .textFieldStyle(.roundedBorder)
                        .onSubmit { submitMenuQuickAdd() }
                    Button("Add") { submitMenuQuickAdd() }
                        .disabled(menuQuickText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                Divider()
                let due = store.visibleTasks(for: .today).prefix(6)
                if due.isEmpty {
                    Text("All caught up!")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(Array(due)) { task in
                        HStack(spacing: 8) {
                            Button {
                                Task { await store.toggleComplete(task) }
                            } label: {
                                Image(systemName: "circle")
                                    .foregroundStyle(TodoPalette.priorityColor(task.priority))
                            }
                            .buttonStyle(.plain)
                            Text(task.content)
                                .lineLimit(1)
                                .font(.callout)
                            Spacer()
                        }
                    }
                }
                Divider()
                HStack {
                    Button("Sync") { Task { await store.syncNow() } }
                    Spacer()
                    Button("Quit") { NSApplication.shared.terminate(nil) }
                }
            }
            .padding(12)
            .frame(width: 320)
        } label: {
            Label("Bloodist (\(store.todayCount))", systemImage: "checkmark.circle.fill")
        }
        .menuBarExtraStyle(.window)
        #endif
    }

    #if os(macOS)
    private func submitMenuQuickAdd() {
        let text = menuQuickText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        menuQuickText = ""
        Task {
            await store.createTask(CreateTaskRequest(content: text, quickAdd: true))
        }
    }
    #endif
}
