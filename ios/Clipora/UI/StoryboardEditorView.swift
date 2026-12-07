import SwiftUI

struct StoryboardEditorView: View {
    let projectID: String
    @Binding var path: [Route]
    @Environment(Store.self) private var store
    @Environment(GenerationCoordinator.self) private var generation

    @State private var script = ""
    @State private var loaded = false
    @State private var saveTask: Task<Void, Never>?
    @State private var editing: Scene?
    @State private var confirmIDs: [String]?
    @State private var askReplace = false
    @State private var renaming = false
    @State private var newTitle = ""
    @State private var message: String?

    private var project: Project? { store.project(projectID) }

    var body: some View {
        if let p = project {
            content(p)
        } else {
            ContentUnavailableView("Project not found", systemImage: "questionmark.folder")
        }
    }

    @ViewBuilder
    private func content(_ p: Project) -> some View {
        let scenes = p.orderedScenes
        let caps = generation.cachedCapabilities(for: p)
        let drafts = scenes.filter { $0.status == .draft || $0.status == .failed }
        List {
            Section {
                if p.isDemo { DemoBanner() }
                OfflineBanner(needsNetwork: !p.isDemo)
                VStack(alignment: .leading, spacing: 8) {
                    Text("Your idea or full script").font(.headline)
                    TextEditor(text: $script)
                        .frame(minHeight: 140)
                        .overlay(alignment: .topLeading) {
                            if script.isEmpty {
                                Text("A shy robot opens a bakery…\n\nOr paste a script with \"Scene 1:\", \"Narrator:\" and \"Setting:\" lines.")
                                    .foregroundStyle(.tertiary).padding(.top, 8).padding(.leading, 5).allowsHitTesting(false)
                            }
                        }
                        .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.secondary.opacity(0.3)))
                        .accessibilityLabel("Idea or script")
                    HStack {
                        Button(scenes.isEmpty ? "Build storyboard" : "Rebuild storyboard") {
                            if scenes.contains(where: { $0.status == .approved }) { askReplace = true } else { build(replaceApproved: true) }
                        }
                        .buttonStyle(.borderedProminent)
                        Button("Add scene", systemImage: "plus") { addScene(after: scenes.count - 1) }
                    }
                }
            }
            Section("Style") {
                StylePicker(selected: p.styleID) { id in store.updateProject(projectID) { $0.styleID = id } }
            }
            Section("Format") {
                RatioPicker(supported: caps.ratios(for: p.mode), selected: p.aspectRatio, caps: caps,
                            locked: scenes.contains { $0.clipPath != nil }) { r in store.updateProject(projectID) { $0.aspectRatio = r } }
            }
            if !scenes.isEmpty {
                Section("Storyboard · \(scenes.count) scenes · \(p.totalDurationSec)s") {
                    ForEach(Array(scenes.enumerated()), id: \.element.id) { index, scene in
                        SceneCard(index: index, count: scenes.count, scene: scene,
                                  job: store.jobs(project: projectID, scene: scene.id).first,
                                  characters: store.characters, isDemo: p.isDemo, aspect: p.aspectRatio,
                                  onEdit: { editing = scene },
                                  onGenerate: { confirmIDs = [scene.id] },
                                  onApprove: { approved in setApproved(scene, approved) },
                                  onMove: { delta in move(index, index + delta) },
                                  onAddAfter: { addScene(after: index) },
                                  onDelete: { store.updateProject(projectID) { $0.scenes = StoryboardOps.remove($0.scenes, id: scene.id); $0.captionCues = nil } },
                                  onCancel: { job in Task { await generation.cancel(job.id) } },
                                  onRetry: { job in if job.remoteID == nil { generation.retrySending(job.id) } else { confirmIDs = [scene.id] } },
                                  onLockSeed: { lock in store.updateScene(projectID, scene.id) { $0.seed = lock ? ($0.seed ?? Int64.random(in: 0...4_294_967_295)) : nil } })
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(p.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button("Rename", systemImage: "pencil") { newTitle = p.title; renaming = true }
                    Button("Characters", systemImage: "person.2") { path.append(.characters) }
                } label: { Image(systemName: "ellipsis.circle").accessibilityLabel("More") }
            }
            ToolbarItemGroup(placement: .bottomBar) {
                let approved = scenes.filter { $0.status == .approved }.count
                Text("\(approved)/\(scenes.count) approved").font(.footnote)
                Spacer()
                Button("Generate \(drafts.count)") { confirmIDs = drafts.map(\.id) }.disabled(drafts.isEmpty)
                Button("Finish") { path.append(.finish(projectID)) }.buttonStyle(.borderedProminent).disabled(approved == 0)
            }
        }
        .task {
            if !loaded { script = p.sourceText; loaded = true }
            _ = await generation.capabilities(for: p)
        }
        .onChange(of: script) { _, text in
            saveTask?.cancel()
            saveTask = Task { try? await Task.sleep(for: .milliseconds(400)); if !Task.isCancelled { store.updateProject(projectID) { $0.sourceText = text } } }
        }
        .sheet(item: $editing) { scene in
            SceneEditorSheet(scene: scene, characters: store.characters, caps: caps) { updated in
                store.updateProject(projectID) { $0.scenes = StoryboardOps.edit($0.scenes, id: updated.id) { _ in updated }; $0.captionCues = nil }
            }
        }
        .sheet(isPresented: Binding(get: { confirmIDs != nil }, set: { if !$0 { confirmIDs = nil } })) {
            let ids = confirmIDs ?? []
            EstimateSheet(title: ids.count == 1 ? "Generate this scene?" : "Generate \(ids.count) scenes?", isDemo: p.isDemo,
                          load: { try await generation.estimateScenes(store.project(projectID) ?? p, sceneIDs: ids) }) {
                Task {
                    do { try await generation.generateScenes(projectID, sceneIDs: ids) } catch { message = (error as? BackendError)?.message ?? error.localizedDescription }
                }
            }
        }
        .confirmationDialog("Rebuild storyboard?", isPresented: $askReplace, titleVisibility: .visible) {
            Button("Keep approved scenes") { build(replaceApproved: false) }
            Button("Replace all", role: .destructive) { build(replaceApproved: true) }
        } message: { Text("You have approved scenes. Keep them and add the new scenes after them, or replace everything?") }
        .alert("Rename project", isPresented: $renaming) {
            TextField("Title", text: $newTitle)
            Button("Save") { let t = newTitle.trimmingCharacters(in: .whitespaces); if !t.isEmpty { store.updateProject(projectID) { $0.title = t } } }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Clipora", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            Button("OK") {}
        } message: { Text(message ?? "") }
    }

    private func build(replaceApproved: Bool) {
        let caps = generation.cachedCapabilities(for: project)
        store.updateProject(projectID) { $0.sourceText = script }
        let built = StoryboardBuilder(minDurationSec: caps.minDurationSec, maxDurationSec: caps.maxDurationSec)
            .build(script, knownCharacters: store.characters)
        guard !built.isEmpty else { message = "Write an idea or paste a script first."; return }
        store.updateProject(projectID) { p in
            let keep = replaceApproved ? [] : p.orderedScenes.filter { $0.status == .approved }
            p.scenes = StoryboardOps.renumber(keep + built)
            p.captionCues = nil
            p.finalVideoPath = nil
        }
    }

    private func addScene(after index: Int) {
        store.updateProject(projectID) {
            $0.scenes = StoryboardOps.insert($0.scenes, after: index, Scene(id: UUID().uuidString, order: 0, description: "New scene: describe what happens"))
            $0.captionCues = nil
        }
    }

    private func move(_ from: Int, _ to: Int) {
        store.updateProject(projectID) { $0.scenes = StoryboardOps.move($0.scenes, from: from, to: to); $0.captionCues = nil }
    }

    private func setApproved(_ scene: Scene, _ approved: Bool) {
        store.updateScene(projectID, scene.id) { s in
            if approved && s.clipPath != nil { s.status = .approved } else if !approved && s.status == .approved { s.status = .ready }
        }
    }
}

private struct SceneCard: View {
    let index: Int, count: Int
    let scene: Scene
    let job: LocalJob?
    let characters: [StoryCharacter]
    let isDemo: Bool
    let aspect: AspectRatio
    let onEdit: () -> Void, onGenerate: () -> Void
    let onApprove: (Bool) -> Void
    let onMove: (Int) -> Void
    let onAddAfter: () -> Void, onDelete: () -> Void
    let onCancel: (LocalJob) -> Void, onRetry: (LocalJob) -> Void
    let onLockSeed: (Bool) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Scene \(index + 1)").font(.headline)
                Spacer()
                Text(scene.status.label).font(.caption.weight(.semibold))
                    .foregroundStyle(scene.status == .approved ? Brand.violet : .secondary)
            }
            Text(scene.description).font(.subheadline).lineLimit(4)
            Text(meta).font(.caption).foregroundStyle(.secondary)
            if !scene.narration.isEmpty { Text("🎙 \(scene.narration)").font(.subheadline).lineLimit(2) }
            if let job, job.isActive || job.status == .failed { JobStatusView(job: job) }
            if let clip = scene.clipPath {
                if isDemo || job?.isSample == true { SampleBadge() }
                ClipPlayer(paths: [clip], aspect: aspect, maxHeight: 320, label: "Scene \(index + 1) clip")
            }
            HStack(spacing: 18) {
                Button { onEdit() } label: { Image(systemName: "pencil") }.accessibilityLabel("Edit scene \(index + 1)")
                Button { onMove(-1) } label: { Image(systemName: "arrow.up") }.disabled(index == 0).accessibilityLabel("Move scene \(index + 1) up")
                Button { onMove(1) } label: { Image(systemName: "arrow.down") }.disabled(index == count - 1).accessibilityLabel("Move scene \(index + 1) down")
                Button { onAddAfter() } label: { Image(systemName: "plus") }.accessibilityLabel("Add scene after scene \(index + 1)")
                Button(role: .destructive) { onDelete() } label: { Image(systemName: "trash") }.accessibilityLabel("Delete scene \(index + 1)")
            }
            .buttonStyle(.borderless)
            HStack {
                let busy = job?.isBusy == true
                if busy, let job {
                    Button("Cancel") { onCancel(job) }.buttonStyle(.bordered)
                } else if let job, job.status == .failed {
                    Button("Retry") { onRetry(job) }.buttonStyle(.borderedProminent)
                } else if scene.clipPath == nil {
                    Button("Generate") { onGenerate() }.buttonStyle(.borderedProminent)
                } else {
                    Button("Regenerate") { onGenerate() }.buttonStyle(.bordered)
                }
                if scene.clipPath != nil && !busy {
                    Toggle(scene.status == .approved ? "Approved" : "Approve", isOn: Binding(get: { scene.status == .approved }, set: onApprove))
                        .toggleStyle(.button)
                }
                Toggle("Lock look", isOn: Binding(get: { scene.seed != nil }, set: onLockSeed)).toggleStyle(.button)
            }
            .buttonStyle(.borderless)
        }
        .padding(.vertical, 6)
    }

    private var meta: String {
        let cast = characters.filter { scene.characterIDs.contains($0.id) }.map(\.name).joined(separator: ", ")
        return ["\(scene.durationSec)s", scene.camera.label, scene.background.isEmpty ? nil : scene.background,
                cast.isEmpty ? nil : "with \(cast)", scene.seed == nil ? nil : "seed locked"].compactMap { $0 }.joined(separator: " · ")
    }
}

private struct SceneEditorSheet: View {
    @State var scene: Scene
    let characters: [StoryCharacter]
    let caps: ProviderCapabilities
    let onSave: (Scene) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("What happens (visuals)") { TextField("Describe the scene", text: $scene.description, axis: .vertical).lineLimit(3...8) }
                Section("Background / setting") { TextField("Where it takes place", text: $scene.background) }
                Section("Narration") { TextField("What the narrator says", text: $scene.narration, axis: .vertical).lineLimit(2...6) }
                Section("Camera & timing") {
                    Picker("Camera movement", selection: $scene.camera) {
                        ForEach(CameraMove.allCases) { Text($0.label).tag($0) }
                    }
                    Stepper("Duration: \(scene.durationSec) s", value: $scene.durationSec, in: caps.minDurationSec...caps.maxDurationSec)
                }
                if !characters.isEmpty {
                    Section("Characters in this scene") {
                        ForEach(characters) { c in
                            Toggle(c.name, isOn: Binding(
                                get: { scene.characterIDs.contains(c.id) },
                                set: { on in if on { scene.characterIDs.append(c.id) } else { scene.characterIDs.removeAll { $0 == c.id } } }))
                        }
                        if caps.supportsCharacterReferenceImages && characters.contains(where: { scene.characterIDs.contains($0.id) && $0.referenceImagePath != nil }) {
                            Toggle("Match reference images (consistent keyframe first; +\(caps.keyframeCredits) credits)", isOn: $scene.useCharacterKeyframe)
                        }
                    }
                }
            }
            .navigationTitle("Edit scene")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        var s = scene
                        s.description = s.description.trimmingCharacters(in: .whitespacesAndNewlines)
                        s.narration = s.narration.trimmingCharacters(in: .whitespacesAndNewlines)
                        onSave(s); dismiss()
                    }
                }
            }
        }
    }
}
