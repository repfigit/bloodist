import SwiftUI

struct QuickAddSheet: View {
    @ObservedObject var store: TodoStore
    var onCreated: ((String) -> Void)? = nil
    @Environment(\.dismiss) private var dismiss

    @State private var content: String = ""
    @State private var descriptionText: String = ""
    @State private var priority: Int = 1
    @State private var hasDueDate: Bool = false
    @State private var duePickerDate: Date = Date()
    @State private var recurrencePreset: String = ""
    @State private var recurrence: String = ""
    @State private var selectedProjectId: Int64 = 1
    @State private var newProjectName: String = ""
    @State private var selectedLabels: Set<String> = []

    var body: some View {
        NavigationStack {
            Form {
                Section("Task") {
                    TextField("e.g. Pay rent tomorrow p1 #Finance @bills every month", text: $content)
                    TextField("Description (optional)", text: $descriptionText, axis: .vertical)
                        .lineLimit(2...4)
                }

                Section("Schedule & Priority") {
                    HStack(spacing: 8) {
                        Button("Today") {
                            hasDueDate = true
                            duePickerDate = DateHelper.parseIso(store.today) ?? Date()
                        }.buttonStyle(.bordered)
                        Button("Tomorrow") {
                            hasDueDate = true
                            duePickerDate = DateHelper.parseIso(DateHelper.addDays(store.today, days: 1)) ?? Date()
                        }.buttonStyle(.bordered)
                        Button("+1w") {
                            hasDueDate = true
                            duePickerDate = DateHelper.parseIso(DateHelper.addDays(store.today, days: 7)) ?? Date()
                        }.buttonStyle(.bordered)
                        if hasDueDate {
                            Button("Clear") { hasDueDate = false }.buttonStyle(.bordered)
                        }
                    }
                    Toggle("Set Due Date", isOn: $hasDueDate)
                    if hasDueDate {
                        DatePicker("Due Date", selection: $duePickerDate, displayedComponents: .date)
                    }

                    Picker("Recurrence", selection: $recurrencePreset) {
                        Text("None (one-time)").tag("")
                        Text("Every day").tag("every day")
                        Text("Every weekday").tag("every weekday")
                        Text("Every week").tag("every week")
                        Text("Every 2 weeks").tag("every 2 weeks")
                        Text("Every month").tag("every month")
                        Text("Every year").tag("every year")
                        Text("Custom…").tag("__custom")
                    }
                    .onChange(of: recurrencePreset) { _, val in
                        if val != "__custom" { recurrence = val }
                    }
                    if recurrencePreset == "__custom" || !recurrence.isEmpty {
                        TextField("Custom rule (e.g. every 1st Mar, every mon)", text: $recurrence)
                    }

                    Picker("Priority", selection: $priority) {
                        Text("P4 Normal").tag(1)
                        Text("P3 Medium").tag(2)
                        Text("P2 High").tag(3)
                        Text("P1 Urgent").tag(4)
                    }
                    .pickerStyle(.segmented)
                }

                Section("Project") {
                    Picker("Project", selection: $selectedProjectId) {
                        ForEach(store.projects) { p in
                            Text(p.name).tag(p.id)
                        }
                    }
                    HStack {
                        TextField("Or create new project…", text: $newProjectName)
                        Button("Create") {
                            let n = newProjectName.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !n.isEmpty else { return }
                            newProjectName = ""
                            Task {
                                let newId = await store.createProject(name: n)
                                selectedProjectId = newId
                            }
                        }
                        .disabled(newProjectName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }

                if !store.labels.isEmpty {
                    Section("Labels") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(store.labels) { lbl in
                                    let active = selectedLabels.contains(lbl.name)
                                    Button {
                                        if active { selectedLabels.remove(lbl.name) }
                                        else { selectedLabels.insert(lbl.name) }
                                    } label: {
                                        Text("@\(lbl.name)")
                                            .font(.caption.weight(active ? .semibold : .regular))
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 5)
                                            .background(active ? TodoPalette.accent.opacity(0.25) : Color.secondary.opacity(0.15))
                                            .clipShape(Capsule())
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle("Add Task")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add") {
                        let dueStr: String? = hasDueDate ? DateHelper.formatIso(duePickerDate) : nil
                        let rec = recurrence.trimmingCharacters(in: .whitespacesAndNewlines)
                        let cleanContent = content.trimmingCharacters(in: .whitespacesAndNewlines)
                        let req = CreateTaskRequest(
                            content: cleanContent,
                            description: descriptionText.trimmingCharacters(in: .whitespacesAndNewlines),
                            projectId: selectedProjectId,
                            priority: priority != 1 ? priority : nil,
                            dueDate: dueStr,
                            dueString: rec.isEmpty ? nil : rec,
                            isRecurring: rec.isEmpty ? nil : true,
                            labels: Array(selectedLabels),
                            quickAdd: true
                        )
                        let pname = store.projectName(for: selectedProjectId) ?? "Inbox"
                        Task { await store.createTask(req) }
                        onCreated?("Added \"\(cleanContent)\" → #\(pname)")
                        dismiss()
                    }
                    .disabled(content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .frame(minWidth: 440, minHeight: 500)
        .onAppear {
            switch store.nav {
            case .project(let pid): selectedProjectId = pid
            case .today:
                selectedProjectId = store.inboxId
                hasDueDate = true
                duePickerDate = DateHelper.parseIso(store.today) ?? Date()
            case .label(let name):
                selectedProjectId = store.inboxId
                selectedLabels = [name]
            default:
                selectedProjectId = store.inboxId
            }
        }
    }
}
