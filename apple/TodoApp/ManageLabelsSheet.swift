import SwiftUI

struct ManageLabelsSheet: View {
    @ObservedObject var store: TodoStore
    @Environment(\.dismiss) private var dismiss

    @State private var newName: String = ""
    @State private var newColor: String = "blue"
    @State private var editingId: Int64? = nil
    @State private var editName: String = ""
    @State private var editColor: String = "charcoal"

    var body: some View {
        NavigationStack {
            Form {
                Section("New Label") {
                    HStack {
                        TextField("Label name", text: $newName)
                        Picker("Color", selection: $newColor) {
                            ForEach(TodoPalette.labelColors, id: \.0) { key, title in
                                Text(title).tag(key)
                            }
                        }
                        .labelsHidden()
                        Button("Add") {
                            let name = newName.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !name.isEmpty else { return }
                            newName = ""
                            Task { await store.createLabel(name: name, color: newColor) }
                        }
                        .disabled(newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }

                Section("Existing Labels") {
                    if store.labels.isEmpty {
                        Text("No labels yet.")
                            .foregroundStyle(.secondary)
                    }
                    ForEach(store.labels) { lbl in
                        if editingId == lbl.id {
                            HStack {
                                TextField("Name", text: $editName)
                                Picker("Color", selection: $editColor) {
                                    ForEach(TodoPalette.labelColors, id: \.0) { key, title in
                                        Text(title).tag(key)
                                    }
                                }
                                .labelsHidden()
                                Button("Save") {
                                    let n = editName.trimmingCharacters(in: .whitespacesAndNewlines)
                                    guard !n.isEmpty else { return }
                                    Task { await store.updateLabel(id: lbl.id, name: n, color: editColor) }
                                    editingId = nil
                                }
                                Button("Cancel") { editingId = nil }
                            }
                        } else {
                            HStack {
                                Circle()
                                    .fill(TodoPalette.namedColor(lbl.color))
                                    .frame(width: 10, height: 10)
                                Text("@\(lbl.name)")
                                Spacer()
                                Button {
                                    editingId = lbl.id
                                    editName = lbl.name
                                    editColor = lbl.color
                                } label: {
                                    Image(systemName: "pencil")
                                }
                                .buttonStyle(.plain)
                                Button(role: .destructive) {
                                    Task { await store.deleteLabel(lbl) }
                                } label: {
                                    Image(systemName: "trash")
                                        .foregroundStyle(TodoPalette.overdue)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle("Manage Labels")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .frame(minWidth: 420, minHeight: 380)
    }
}

struct ManageProjectsSheet: View {
    @ObservedObject var store: TodoStore
    @Environment(\.dismiss) private var dismiss

    @State private var newName: String = ""
    @State private var newColor: String = "blue"
    @State private var editingId: Int64? = nil
    @State private var editName: String = ""
    @State private var editColor: String = "blue"

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text("Deleting a project moves its tasks into Inbox (tasks are never deleted).")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    HStack {
                        TextField("New project name", text: $newName)
                        Picker("Color", selection: $newColor) {
                            ForEach(TodoPalette.labelColors, id: \.0) { key, title in
                                Text(title).tag(key)
                            }
                        }
                        .labelsHidden()
                        Button("Add") {
                            let name = newName.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !name.isEmpty else { return }
                            newName = ""
                            Task { await store.createProject(name: name, color: newColor) }
                        }
                        .disabled(newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                } header: {
                    Text("New Project")
                }

                Section("Projects") {
                    let userProjects = store.projects.filter { !$0.isInbox }
                    if userProjects.isEmpty {
                        Text("No custom projects yet.")
                            .foregroundStyle(.secondary)
                    }
                    ForEach(userProjects) { proj in
                        if editingId == proj.id {
                            HStack {
                                TextField("Name", text: $editName)
                                Picker("Color", selection: $editColor) {
                                    ForEach(TodoPalette.labelColors, id: \.0) { key, title in
                                        Text(title).tag(key)
                                    }
                                }
                                .labelsHidden()
                                Button("Save") {
                                    let n = editName.trimmingCharacters(in: .whitespacesAndNewlines)
                                    guard !n.isEmpty else { return }
                                    Task { await store.updateProject(id: proj.id, name: n, color: editColor) }
                                    editingId = nil
                                }
                                Button("Cancel") { editingId = nil }
                            }
                        } else {
                            HStack {
                                Circle()
                                    .fill(TodoPalette.namedColor(proj.color))
                                    .frame(width: 10, height: 10)
                                Text(proj.name)
                                Spacer()
                                Button {
                                    editingId = proj.id
                                    editName = proj.name
                                    editColor = proj.color
                                } label: {
                                    Image(systemName: "pencil")
                                }
                                .buttonStyle(.plain)
                                Button(role: .destructive) {
                                    Task { await store.deleteProject(proj) }
                                } label: {
                                    Image(systemName: "trash")
                                        .foregroundStyle(TodoPalette.overdue)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle("Manage Projects")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .frame(minWidth: 440, minHeight: 420)
    }
}
