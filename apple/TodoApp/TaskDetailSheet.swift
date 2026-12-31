import SwiftUI

struct TaskDetailSheet: View {
    @ObservedObject var store: TodoStore
    let taskId: Int64
    @Environment(\.dismiss) private var dismiss

    @State private var content: String = ""
    @State private var descriptionText: String = ""
    @State private var priority: Int = 1
    @State private var projectId: Int64 = 1
    @State private var newProjectName: String = ""
    @State private var hasDueDate: Bool = false
    @State private var duePickerDate: Date = Date()
    @State private var hasDeadline: Bool = false
    @State private var deadlinePickerDate: Date = Date()
    @State private var recurrencePreset: String = ""
    @State private var recurrence: String = ""
    @State private var labelsText: String = ""
    @State private var newSubtask: String = ""
    @State private var newComment: String = ""
    @State private var comments: [CommentItem] = []

    private var liveTask: TaskItem? {
        store.tasks.first(where: { $0.id == taskId })
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Task") {
                    TextField("Title", text: $content)
                    TextField("Description", text: $descriptionText, axis: .vertical)
                        .lineLimit(2...5)
                }

                Section("Schedule & Priority") {
                    Picker("Priority", selection: $priority) {
                        Text("P4").tag(1)
                        Text("P3").tag(2)
                        Text("P2").tag(3)
                        Text("P1").tag(4)
                    }
                    .pickerStyle(.segmented)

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

                    Toggle("Due Date", isOn: $hasDueDate)
                    if hasDueDate {
                        DatePicker("Due Date", selection: $duePickerDate, displayedComponents: .date)
                    }
                    Toggle("Deadline", isOn: $hasDeadline)
                    if hasDeadline {
                        DatePicker("Deadline", selection: $deadlinePickerDate, displayedComponents: .date)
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
                        TextField("Custom rule (e.g. every 1st Mar)", text: $recurrence)
                    }
                }

                Section("Project & Labels") {
                    Picker("Project", selection: $projectId) {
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
                                projectId = newId
                            }
                        }
                        .disabled(newProjectName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                    TextField("Labels (comma separated)", text: $labelsText)
                    if !store.labels.isEmpty {
                        let currentSet = Set(labelsText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty })
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(store.labels) { lbl in
                                    let active = currentSet.contains(lbl.name)
                                    Button {
                                        var next = currentSet
                                        if active { next.remove(lbl.name) } else { next.insert(lbl.name) }
                                        labelsText = next.sorted().joined(separator: ", ")
                                    } label: {
                                        Text("@\(lbl.name)")
                                            .font(.caption.weight(active ? .semibold : .regular))
                                            .padding(.horizontal, 9)
                                            .padding(.vertical, 4)
                                            .background(active ? TodoPalette.accent.opacity(0.25) : Color.secondary.opacity(0.15))
                                            .clipShape(Capsule())
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                }

                Section("Subtasks") {
                    ForEach(store.subtasks(of: taskId)) { sub in
                        HStack {
                            Button {
                                Task { await store.toggleComplete(sub) }
                            } label: {
                                Image(systemName: sub.completed ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(sub.completed ? TodoPalette.okGreen : .secondary)
                            }
                            .buttonStyle(.plain)
                            Text(sub.content)
                                .strikethrough(sub.completed)
                            Spacer()
                            Button(role: .destructive) {
                                Task { await store.deleteTask(sub) }
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    HStack {
                        TextField("Add subtask…", text: $newSubtask)
                        Button("Add") {
                            let text = newSubtask.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !text.isEmpty else { return }
                            newSubtask = ""
                            Task {
                                await store.createTask(
                                    CreateTaskRequest(
                                        content: text,
                                        projectId: projectId,
                                        parentId: taskId,
                                        quickAdd: false
                                    )
                                )
                            }
                        }
                        .disabled(newSubtask.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }

                Section("Comments") {
                    ForEach(comments) { c in
                        HStack {
                            Text(c.content)
                                .font(.callout)
                            Spacer()
                            Button(role: .destructive) {
                                Task {
                                    await store.deleteComment(id: c.id)
                                    comments = await store.fetchComments(taskId: taskId)
                                }
                            } label: {
                                Image(systemName: "trash")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    HStack {
                        TextField("Add comment…", text: $newComment)
                        Button("Post") {
                            let text = newComment.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !text.isEmpty else { return }
                            newComment = ""
                            Task {
                                await store.addComment(taskId: taskId, content: text)
                                comments = await store.fetchComments(taskId: taskId)
                            }
                        }
                        .disabled(newComment.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }

                Section {
                    Button(role: .destructive) {
                        if let t = liveTask {
                            Task { await store.deleteTask(t) }
                        }
                        dismiss()
                    } label: {
                        Label("Delete Task", systemImage: "trash")
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle("Edit Task")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        guard let t = liveTask else { dismiss(); return }
                        let rec = recurrence.trimmingCharacters(in: .whitespacesAndNewlines)
                        let lbls = labelsText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                        let req = UpdateTaskRequest(
                            content: content.trimmingCharacters(in: .whitespacesAndNewlines),
                            description: descriptionText.trimmingCharacters(in: .whitespacesAndNewlines),
                            projectId: projectId,
                            priority: priority,
                            dueDate: hasDueDate ? DateHelper.formatIso(duePickerDate) : "",
                            dueString: rec,
                            isRecurring: !rec.isEmpty,
                            deadline: hasDeadline ? DateHelper.formatIso(deadlinePickerDate) : "",
                            labels: lbls
                        )
                        Task { await store.updateTask(t, req: req) }
                        dismiss()
                    }
                    .disabled(content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .frame(minWidth: 460, minHeight: 560)
        .onAppear {
            if let t = liveTask {
                content = t.content
                descriptionText = t.description
                priority = t.priority
                projectId = t.projectId
                if let d = DateHelper.parseIso(t.dueDate) {
                    hasDueDate = true
                    duePickerDate = d
                } else {
                    hasDueDate = false
                }
                if let dl = DateHelper.parseIso(t.deadline) {
                    hasDeadline = true
                    deadlinePickerDate = dl
                } else {
                    hasDeadline = false
                }
                let r = t.isRecurring ? t.dueString : ""
                recurrence = r
                let known = ["", "every day", "every weekday", "every week", "every 2 weeks", "every month", "every year"]
                recurrencePreset = known.contains(r) ? r : "__custom"
                labelsText = t.labels.joined(separator: ", ")
            }
            Task { comments = await store.fetchComments(taskId: taskId) }
        }
    }
}
