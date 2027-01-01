import SwiftUI

struct TaskRowView: View {
    let task: TaskItem
    let today: String
    let projectName: String?
    let subTotal: Int
    let subDone: Int
    let onToggle: () -> Void
    let onReschedule: (Int) -> Void
    let onDelete: () -> Void
    let onSelect: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 11) {
            Button(action: onToggle) {
                ZStack {
                    Circle()
                        .fill(task.completed ? TodoPalette.okGreen : TodoPalette.priorityColor(task.priority).opacity(0.14))
                        .frame(width: 21, height: 21)
                    Circle()
                        .strokeBorder(task.completed ? TodoPalette.okGreen : TodoPalette.priorityColor(task.priority), lineWidth: 2)
                        .frame(width: 21, height: 21)
                    if task.completed {
                        Image(systemName: "checkmark")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundStyle(.white)
                    }
                }
            }
            .buttonStyle(.plain)
            .padding(.top, 2)

            VStack(alignment: .leading, spacing: 4) {
                Text(task.content)
                    .font(.body.weight(.medium))
                    .strikethrough(task.completed)
                    .foregroundStyle(task.completed ? .secondary : .primary)

                if !task.description.isEmpty {
                    Text(task.description)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }

                HStack(spacing: 8) {
                    if !task.dueDate.isEmpty {
                        let isOverdue = !task.completed && task.dueDate < today
                        let isToday = task.dueDate == today
                        let color: Color = isOverdue ? TodoPalette.overdue : (isToday ? TodoPalette.okGreen : .secondary)
                        HStack(spacing: 3) {
                            if task.isRecurring {
                                Image(systemName: "repeat")
                                    .font(.caption2)
                            }
                            let tm = (task.dueTime ?? "").isEmpty ? "" : " \(task.dueTime!)"
                            let dur = (task.durationMins ?? 0) > 0 ? " · \(task.durationMins!)m" : ""
                            Text((isToday ? "Today" : task.dueDate) + tm + dur)
                                .font(.caption)
                        }
                        .foregroundStyle(color)
                    }

                    if !task.deadline.isEmpty {
                        Text("🎯 \(task.deadline)")
                            .font(.caption)
                            .foregroundStyle(TodoPalette.p2)
                    }

                    if subTotal > 0 {
                        Text("↳ \(subDone)/\(subTotal)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }

                    ForEach(task.labels, id: \.self) { lbl in
                        Text("@\(lbl)")
                            .font(.caption)
                            .foregroundStyle(TodoPalette.labelTint)
                    }

                    if let projectName {
                        Text("# \(projectName)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .onTapGesture(perform: onSelect)

            #if os(macOS)
            if !task.completed {
                HStack(spacing: 4) {
                    Button("Today") { onReschedule(0) }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    Button("+1d") { onReschedule(1) }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    Button("+1w") { onReschedule(7) }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                }
            }
            #endif

            Button(role: .destructive, action: onDelete) {
                Image(systemName: "trash")
                    .font(.system(size: 13))
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
            .help("Delete task")
            .padding(.top, 3)
        }
        .padding(.vertical, 6)
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
            Button(role: .destructive, action: onDelete) {
                Label("Delete", systemImage: "trash")
            }
        }
        .swipeActions(edge: .leading, allowsFullSwipe: true) {
            Button(action: onToggle) {
                Label(task.completed ? "Reopen" : "Complete", systemImage: "checkmark.circle")
            }
            .tint(TodoPalette.okGreen)
        }
    }
}
