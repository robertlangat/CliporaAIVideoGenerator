import PhotosUI
import SwiftUI

struct PhotoToVideoView: View {
    let projectID: String
    @Binding var path: [Route]
    @Environment(Store.self) private var store
    @Environment(GenerationCoordinator.self) private var generation

    @State private var pick: PhotosPickerItem?
    @State private var prompt = ""
    @State private var loaded = false
    @State private var confirming = false
    @State private var message: String?

    var body: some View {
        if let p = store.project(projectID) { content(p) } else { ContentUnavailableView("Project not found", systemImage: "questionmark.folder") }
    }

    @ViewBuilder
    private func content(_ p: Project) -> some View {
        let caps = generation.cachedCapabilities(for: p)
        let scene = p.scenes.first
        let job = store.jobs(project: projectID, kind: .photoClip).first
        let consentOK = p.photoContainsPerson == false || (p.photoContainsPerson == true && p.likenessConsent)
        let busy = job?.isBusy == true

        Form {
            if p.isDemo { Section { DemoBanner() } }
            if !p.isDemo { OfflineBanner(needsNetwork: true) }

            Section {
                if let photo = p.photoPath, let image = UIImage(contentsOfFile: Media.url(photo).path) {
                    Image(uiImage: image).resizable().scaledToFit().frame(maxHeight: 320).clipShape(RoundedRectangle(cornerRadius: 12))
                        .accessibilityLabel("Selected photo")
                    if caps.supportsImageFirstFrame { Text("Your photo will be used as the opening frame.").font(.caption).foregroundStyle(.secondary) }
                }
                PhotosPicker(selection: $pick, matching: .images) {
                    Label(p.photoPath == nil ? "Choose photo" : "Change photo", systemImage: "photo.badge.plus")
                }
                Text("Any photo from your library, up to 20 MB after conversion.").font(.caption).foregroundStyle(.secondary)
            } header: { Text("1. Photo") }

            if p.photoPath != nil {
                Section {
                    Picker("Does this photo show a real person?", selection: Binding(
                        get: { p.photoContainsPerson },
                        set: { v in store.updateProject(projectID) { $0.photoContainsPerson = v; if v != true { $0.likenessConsent = false } } })) {
                        Text("Choose…").tag(Bool?.none)
                        Text("Yes").tag(Bool?.some(true))
                        Text("No").tag(Bool?.some(false))
                    }
                    if p.photoContainsPerson == true {
                        Toggle("I am this person, or I have their permission to animate their likeness. I won't use it to deceive or harass anyone.",
                               isOn: Binding(get: { p.likenessConsent }, set: { v in store.updateProject(projectID) { $0.likenessConsent = v } }))
                            .font(.subheadline)
                    }
                } header: { Text("2. Who's in it?") }
            }

            Section {
                TextField("She smiles and turns toward the window as the camera slowly pushes in", text: $prompt, axis: .vertical)
                    .lineLimit(2...5)
                    .accessibilityLabel("Describe the motion, expression or camera move")
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(PhotoMotionPresets.all) { preset in
                            let on = p.photoPresetID == preset.id
                            Button(preset.name) { store.updateProject(projectID) { $0.photoPresetID = on ? nil : preset.id } }
                                .buttonStyle(.bordered).tint(on ? Brand.violet : .secondary)
                                .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                }
            } header: { Text("3. Motion") }

            Section {
                RatioPicker(supported: caps.ratios(for: .photo), selected: p.aspectRatio, caps: caps, locked: scene?.clipPath != nil) { r in
                    store.updateProject(projectID) { $0.aspectRatio = r }
                }
                Stepper("Length: \(scene?.durationSec ?? 5) s", value: Binding(
                    get: { scene?.durationSec ?? 5 },
                    set: { v in store.updateProject(projectID) { proj in for i in proj.scenes.indices { proj.scenes[i].durationSec = v } } }),
                        in: caps.minDurationSec...caps.maxDurationSec)
            } header: { Text("4. Format") }

            Section {
                if let job { JobStatusView(job: job) }
                if let clip = scene?.clipPath {
                    if p.isDemo || job?.isSample == true { SampleBadge() }
                    ClipPlayer(paths: [clip], aspect: p.aspectRatio, maxHeight: 420, label: "Animated photo preview")
                }
                if busy, let job {
                    Button("Cancel", role: .destructive) { Task { await generation.cancel(job.id) } }
                } else if let job, job.status == .submitting {
                    Button("Retry sending") { generation.retrySending(job.id) }
                } else {
                    Button(scene?.clipPath == nil ? "Generate" : "Regenerate") {
                        store.updateProject(projectID) { $0.photoMotionPrompt = prompt }
                        confirming = true
                    }
                    .disabled(p.photoPath == nil || !consentOK)
                }
                if scene?.clipPath != nil && !busy {
                    Button("Use this · Finish") {
                        store.updateProject(projectID) { proj in
                            for i in proj.scenes.indices where proj.scenes[i].clipPath != nil { proj.scenes[i].status = .approved }
                        }
                        path.append(.finish(projectID))
                    }
                }
                if p.photoPath != nil && !consentOK {
                    Text("Answer the question about real people above to continue.").font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        .navigationTitle("Photo to Video")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            if !loaded { prompt = p.photoMotionPrompt; loaded = true }
            let c = await generation.capabilities(for: p)
            if let first = c.ratios(for: .photo).first, !c.ratios(for: .photo).contains(p.aspectRatio) {
                store.updateProject(projectID) { $0.aspectRatio = first }
            }
        }
        .onChange(of: prompt) { _, t in store.updateProject(projectID) { $0.photoMotionPrompt = t } }
        .onChange(of: pick) { _, item in
            guard let item else { return }
            Task {
                do {
                    guard let data = try await item.loadTransferable(type: Data.self) else { throw BackendError(code: "bad_image", message: "Couldn't read that image.", retryable: false) }
                    let rel = try Media.importImage(data, folder: projectID + "/source")
                    store.updateProject(projectID) { $0.photoPath = rel; $0.photoContainsPerson = nil; $0.likenessConsent = false }
                } catch {
                    message = (error as? BackendError)?.message ?? "Couldn't read that image. Try another one."
                }
            }
        }
        .sheet(isPresented: $confirming) {
            EstimateSheet(title: "Animate this photo?", isDemo: p.isDemo, load: { try await generation.estimatePhoto(store.project(projectID) ?? p) }) {
                Task {
                    do { try await generation.generatePhoto(projectID) } catch { message = (error as? BackendError)?.message ?? error.localizedDescription }
                }
            }
        }
        .alert("Clipora", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) { Button("OK") {} } message: { Text(message ?? "") }
    }
}
