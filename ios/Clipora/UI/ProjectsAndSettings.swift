import SwiftUI

struct ProjectsView: View {
    @Binding var path: [Route]
    @Environment(Store.self) private var store
    @Environment(GenerationCoordinator.self) private var generation
    @State private var deleting: Project?
    @State private var message: String?

    var body: some View {
        Group {
            if store.projects.isEmpty {
                ContentUnavailableView("No projects yet", systemImage: "film", description: Text("Start one from Create — drafts save automatically."))
            } else {
                List {
                    ForEach(store.sortedProjects) { p in
                        Button { path.append(p.finalVideoPath != nil ? .finish(p.id) : Route.open(p)) } label: { row(p) }
                            .foregroundStyle(.primary)
                            .swipeActions { Button("Delete", role: .destructive) { deleting = p } }
                    }
                }
            }
        }
        .navigationTitle("Projects")
        .confirmationDialog(deleting.map { "Delete “\($0.title)”?" } ?? "", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), titleVisibility: .visible) {
            Button("Delete", role: .destructive) { if let p = deleting { delete(p) } }
        } message: {
            Text("Removes the draft, its clips and exports from this device and asks the server to delete its uploads and generated videos. Videos already saved to Photos stay.")
        }
        .alert("Clipora", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) { Button("OK") {} } message: { Text(message ?? "") }
    }

    private func row(_ p: Project) -> some View {
        let active = store.jobs(project: p.id).filter(\.isActive)
        let status: String = {
            if active.contains(where: { $0.kind == .assemble }) { return "Assembling…" }
            if !active.isEmpty { return "\(active.count) generating" }
            if p.finalVideoPath != nil { return "Video ready" }
            if p.scenes.isEmpty || p.mode == .photo && p.scenes.allSatisfy({ $0.clipPath == nil }) { return "Draft" }
            return "\(p.scenes.filter { $0.status == .approved }.count)/\(p.scenes.count) scenes approved"
        }()
        return VStack(alignment: .leading, spacing: 3) {
            Text(p.title).font(.headline)
            Text("\(p.mode.title) · \(p.aspectRatio.rawValue) · \(p.updatedAt.formatted(.relative(presentation: .named)))").font(.subheadline).foregroundStyle(.secondary)
            Text(status).font(.subheadline.weight(.semibold)).foregroundStyle(Brand.violet)
            if p.isDemo { SampleBadge(text: "Demo project") }
        }
    }

    private func delete(_ p: Project) {
        Task {
            let serverOK = (try? await generation.backend(for: p).deleteProject(p.id)) != nil
            store.deleteProject(p.id)
            if !serverOK && !p.isDemo { message = "Deleted on this device. Server copies will be removed by the retention policy." }
        }
    }
}

struct SettingsView: View {
    @Binding var path: [Route]
    @Environment(AppSettings.self) private var settings
    @Environment(GenerationCoordinator.self) private var generation
    @State private var url = ""
    @State private var status: String?
    @State private var usage: UsageDTO?

    var body: some View {
        Form {
            Section {
                Toggle("Demo mode", isOn: Binding(get: { settings.demoMode }, set: { settings.setDemoMode($0) }))
                Text("Simulated jobs with bundled, clearly labelled sample clips. No server or credits needed. Existing projects keep the mode they were created in.")
                    .font(.caption).foregroundStyle(.secondary)
                if !settings.demoMode {
                    TextField("Clipora server URL", text: $url)
                        .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                    Text("Simulator: http://localhost:8000 · iPhone: http://<your Mac's Wi-Fi IP>:8000").font(.caption).foregroundStyle(.secondary)
                    HStack {
                        Button("Save URL") { settings.setAPIBaseURL(url); generation.refreshCapabilities(); Task { await loadUsage() } }
                        Spacer()
                        Button("Test connection") { Task { await test() } }
                    }
                    .buttonStyle(.borderless)
                    if let u = usage {
                        Text("Credits this period: \(u.creditsUsed) used, \(u.creditsReserved) reserved of \(u.creditsLimit)")
                        Text("Server keeps uploads \(u.retentionDaysUploads) days and generated videos \(u.retentionDaysOutputs) days.").font(.caption).foregroundStyle(.secondary)
                    }
                }
                if let status { Text(status).font(.footnote).foregroundStyle(Brand.coral) }
            } header: { Text("Generation") }

            Section {
                Toggle("Tell me when a video is ready", isOn: Binding(get: { settings.notificationsEnabled }, set: { on in
                    Task {
                        if on {
                            let granted = await generation.requestNotificationPermission()
                            settings.setNotificationsEnabled(granted)
                            if !granted { status = "Notifications are off. Allow them in iOS Settings → Clipora." }
                        } else { settings.setNotificationsEnabled(false) }
                    }
                }))
                Text("Sent when a job finishes while Clipora is in the background. iOS limits background time, so long jobs update when you reopen the app.")
                    .font(.caption).foregroundStyle(.secondary)
            } header: { Text("Notifications") }

            Section("Library") { Button("Manage characters") { path.append(.characters) } }

            Section("Privacy & content") {
                Text("• Drafts live on this device until you delete them.\n• Uploaded photos and generated videos are stored on the Clipora server for a limited time and deleted with the project.\n• Prompts and uploads are checked against our content policy. Animating a real person requires their permission.\n• Use Report on any finished video to flag a problem.")
                    .font(.subheadline)
                Text("Clipora \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")").font(.caption).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Settings")
        .onAppear { url = settings.apiBaseURL }
        .task(id: settings.demoMode) { await loadUsage() }
    }

    private func loadUsage() async {
        usage = nil
        guard !settings.demoMode else { return }
        do { usage = try await generation.api.usage(); status = nil } catch { status = "Server: \((error as? BackendError)?.message ?? error.localizedDescription)" }
    }

    private func test() async {
        do {
            let c = try await generation.api.capabilities()
            status = "Connected: \(c.displayName)" + (c.isDemo ? " (server demo provider)" : "")
        } catch {
            status = "Couldn't connect: \((error as? BackendError)?.message ?? error.localizedDescription)"
        }
    }
}
