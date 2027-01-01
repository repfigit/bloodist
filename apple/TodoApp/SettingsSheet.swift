import SwiftUI

struct SettingsSheet: View {
    @ObservedObject var store: TodoStore
    @Environment(\.dismiss) private var dismiss
    @AppStorage("appTheme") private var appTheme: String = "system"

    @State private var urlInput: String = ""
    @State private var keyInput: String = ""
    @State private var feedback: String = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("Server Connection") {
                    TextField("Server URL", text: $urlInput)
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                        #endif
                        .autocorrectionDisabled()
                    SecureField("API Key (optional)", text: $keyInput)
                    Button("Save & Test Connection") {
                        store.serverURL = urlInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        store.apiKey = keyInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        feedback = "Testing…"
                        Task { feedback = await store.testConnection() }
                    }
                }

                Section("Appearance") {
                    Picker("Theme", selection: $appTheme) {
                        Text("System").tag("system")
                        Text("Light").tag("light")
                        Text("Dark").tag("dark")
                    }
                    .pickerStyle(.segmented)
                }

                Section("Sync & Notifications") {
                    HStack {
                        Text("Live SSE")
                        Spacer()
                        Text(store.isSSELive ? "Connected" : "Reconnecting")
                            .foregroundStyle(store.isSSELive ? TodoPalette.okGreen : .secondary)
                    }
                    HStack {
                        Text("Offline Queue")
                        Spacer()
                        Text("\(store.pendingCount) pending")
                            .foregroundStyle(.secondary)
                    }
                    Button("Undo Last Change") {
                        Task {
                            do {
                                _ = try await store.undoLast()
                                feedback = "Undid last change"
                            } catch {
                                feedback = "Undo: \(error.localizedDescription)"
                            }
                        }
                    }
                    Button("Copy Calendar .ics URL") {
                        Task {
                            do {
                                let url = try await store.fetchCalendarUrl()
                                #if os(macOS)
                                NSPasteboard.general.clearContents()
                                NSPasteboard.general.setString(url, forType: .string)
                                #elseif os(iOS)
                                UIPasteboard.general.string = url
                                #endif
                                feedback = "Copied: \(url)"
                            } catch {
                                feedback = "Calendar feed error: \(error.localizedDescription)"
                            }
                        }
                    }
                    Button("Sync Now") {
                        Task {
                            await store.syncNow()
                            feedback = store.statusMessage ?? "Synced!"
                        }
                    }
                    Button("Send Test Reminder") {
                        Task { feedback = await store.sendTestReminder() }
                    }
                }

                if !feedback.isEmpty {
                    Section {
                        Text(feedback)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle("Settings")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .frame(minWidth: 420, minHeight: 400)
        .onAppear {
            urlInput = store.serverURL
            keyInput = store.apiKey
        }
    }
}
