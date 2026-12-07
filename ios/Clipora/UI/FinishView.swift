import AVFoundation
import Photos
import SwiftUI

struct VideoInfo: Equatable {
    var width: Int, height: Int, seconds: Double, bytes: Int

    /// Reads the real values from the file, so the UI never shows guessed numbers.
    static func load(_ url: URL) async -> VideoInfo? {
        let asset = AVURLAsset(url: url)
        guard let duration = try? await asset.load(.duration),
              let track = try? await asset.loadTracks(withMediaType: .video).first,
              let size = try? await track.load(.naturalSize),
              let transform = try? await track.load(.preferredTransform) else { return nil }
        let r = size.applying(transform)
        let bytes = (try? FileManager.default.attributesOfItem(atPath: url.path)[.size] as? Int) ?? 0
        return VideoInfo(width: Int(abs(r.width)), height: Int(abs(r.height)), seconds: duration.seconds, bytes: bytes)
    }
}

struct FinishView: View {
    let projectID: String
    @Environment(Store.self) private var store
    @Environment(GenerationCoordinator.self) private var generation

    @State private var confirming = false
    @State private var editingCue: Int?
    @State private var cueText = ""
    @State private var reporting = false
    @State private var reportReason = FinishView.reportReasons[0]
    @State private var reportDetails = ""
    @State private var info: VideoInfo?
    @State private var message: String?
    @State private var musicPlayer: AVAudioPlayer?
    @State private var playingTrack: String?
    @State private var speech = AVSpeechSynthesizer()

    static let voices = ["Maya", "Arjun", "Serene", "Bernard", "Leslie", "Eleanor", "Noah", "Rina", "Frank", "Claudia"]
    static let music = [("calm_pulse", "Calm Pulse", "music_calm_pulse"), ("bright_bounce", "Bright Bounce", "music_bright_bounce")]
    static let reportReasons = ["Sexual or explicit content", "Violence or gore", "Hate or harassment", "Real person without consent", "Misleading or deceptive", "Other"]

    var body: some View {
        if let p = store.project(projectID) { content(p) } else { ContentUnavailableView("Project not found", systemImage: "questionmark.folder") }
    }

    private func cues(_ p: Project) -> [CaptionCue] { p.captionCues ?? CaptionBuilder.fromScenes(p.approvedScenes) }

    @ViewBuilder
    private func content(_ p: Project) -> some View {
        let approved = p.approvedScenes
        let job = store.jobs(project: projectID, kind: .assemble).first
        let busy = job?.isBusy == true
        let audio = p.audio

        Form {
            if p.isDemo { Section { DemoBanner() } }
            if !p.isDemo { OfflineBanner(needsNetwork: true) }

            Section {
                if approved.isEmpty {
                    Text("Approve at least one generated scene in the storyboard first.")
                } else {
                    Text("Rough preview: approved clips back-to-back, without captions or audio.").font(.caption).foregroundStyle(.secondary)
                    ClipPlayer(paths: approved.compactMap(\.clipPath), aspect: p.aspectRatio, maxHeight: 340, label: "Approved scenes preview")
                }
            } header: { Text("Approved scenes (\(approved.count))") }

            Section("Captions") {
                Toggle("Burn captions into the video", isOn: Binding(get: { p.captions.enabled }, set: { v in store.updateProject(projectID) { $0.captions.enabled = v } }))
                if p.captions.enabled {
                    Picker("Position", selection: Binding(get: { p.captions.position }, set: { v in store.updateProject(projectID) { $0.captions.position = v } })) {
                        ForEach(CaptionPosition.allCases, id: \.self) { Text($0.rawValue.capitalized).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    let list = cues(p)
                    if list.isEmpty { Text("No narration yet, so there are no captions.").font(.subheadline).foregroundStyle(.secondary) }
                    ForEach(Array(list.enumerated()), id: \.offset) { i, cue in
                        Button {
                            cueText = cue.text; editingCue = i
                        } label: {
                            VStack(alignment: .leading) {
                                Text(cue.text).foregroundStyle(.primary)
                                Text(String(format: "%.1fs – %.1fs", Double(cue.startMs) / 1000, Double(cue.endMs) / 1000)).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        .accessibilityHint("Edit caption")
                    }
                    if p.captionCues != nil { Button("Reset captions from narration") { store.updateProject(projectID) { $0.captionCues = nil } } }
                }
            }

            Section("Narration") {
                Toggle("Generate voice narration", isOn: Binding(get: { audio.narrationEnabled }, set: { v in store.updateProject(projectID) { $0.audio.narrationEnabled = v } }))
                if audio.narrationEnabled {
                    Picker("Voice", selection: Binding(get: { audio.voiceID }, set: { v in store.updateProject(projectID) { $0.audio.voiceID = v } })) {
                        ForEach(Self.voices, id: \.self) { Text($0).tag($0) }
                    }
                    Button("Preview narration text", systemImage: "play.fill") {
                        if let line = approved.first(where: { !$0.narration.isEmpty })?.narration {
                            speech.stopSpeaking(at: .immediate)
                            speech.speak(AVSpeechUtterance(string: line))
                        }
                    }
                    .disabled(!approved.contains { !$0.narration.isEmpty })
                    Text("Preview uses your phone's voice. The exported video uses the \"\(audio.voiceID)\" voice.").font(.caption).foregroundStyle(.secondary)
                    VStack(alignment: .leading) {
                        Text("Narration volume")
                        Slider(value: Binding(get: { audio.narrationVolume }, set: { v in store.updateProject(projectID) { $0.audio.narrationVolume = v } }), in: 0...1)
                            .accessibilityLabel("Narration volume")
                    }
                }
            }

            Section("Background music") {
                Picker("Track", selection: Binding(get: { audio.musicTrackID }, set: { v in store.updateProject(projectID) { $0.audio.musicTrackID = v } })) {
                    Text("No music").tag(String?.none)
                    ForEach(Self.music, id: \.0) { Text($0.1).tag(String?.some($0.0)) }
                }
                ForEach(Self.music, id: \.0) { track in
                    Button(playingTrack == track.0 ? "Stop \(track.1)" : "Preview \(track.1)", systemImage: playingTrack == track.0 ? "stop.fill" : "play.fill") {
                        toggleMusic(track.0, resource: track.2, volume: audio.musicVolume)
                    }
                }
                if audio.musicTrackID != nil {
                    VStack(alignment: .leading) {
                        Text("Music volume")
                        Slider(value: Binding(get: { audio.musicVolume }, set: { v in musicPlayer?.volume = Float(v); store.updateProject(projectID) { $0.audio.musicVolume = v } }), in: 0...1)
                            .accessibilityLabel("Music volume")
                    }
                    Toggle("Lower music during narration", isOn: Binding(get: { audio.duckMusic }, set: { v in store.updateProject(projectID) { $0.audio.duckMusic = v } }))
                }
            }

            Section("Final video") {
                if let job { JobStatusView(job: job) }
                if busy, let job {
                    Button("Cancel", role: .destructive) { Task { await generation.cancel(job.id) } }
                } else if let job, job.status == .submitting {
                    Button("Retry sending") { generation.retrySending(job.id) }
                } else {
                    Button(p.finalVideoPath == nil ? "Assemble video" : "Re-assemble with changes") { confirming = true }
                        .disabled(approved.isEmpty)
                }
                if let final = p.finalVideoPath, Media.exists(final) {
                    if p.isDemo || job?.isSample == true { SampleBadge(text: "DEMO · sample output, not your generated video") }
                    ClipPlayer(paths: [final], aspect: p.aspectRatio, maxHeight: 460, label: "Final video preview with audio")
                    if let info {
                        Text("MP4 · \(info.width)×\(info.height) · \(Int(info.seconds.rounded())) s · \(info.bytes / 1024) KB").font(.subheadline.weight(.semibold))
                    }
                    Button("Save to Photos", systemImage: "square.and.arrow.down") { save(final, title: p.title) }
                    ShareLink(item: Media.url(final), preview: SharePreview(p.title)) { Label("Share", systemImage: "square.and.arrow.up") }
                    Button("Report this video", systemImage: "flag") { reporting = true }.foregroundStyle(.red)
                }
            }
        }
        .navigationTitle("Finish & export")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: p.finalVideoPath) {
            info = nil
            if let f = p.finalVideoPath { info = await VideoInfo.load(Media.url(f)) }
        }
        .onDisappear { musicPlayer?.stop(); speech.stopSpeaking(at: .immediate) }
        .sheet(isPresented: $confirming) {
            EstimateSheet(title: "Assemble final video?", isDemo: p.isDemo, load: { try await generation.estimateAssembly(store.project(projectID) ?? p) }) {
                do { try generation.assemble(projectID) } catch { message = (error as? BackendError)?.message ?? error.localizedDescription }
            }
        }
        .alert("Edit caption", isPresented: Binding(get: { editingCue != nil }, set: { if !$0 { editingCue = nil } })) {
            TextField("Caption (leave empty to remove)", text: $cueText)
            Button("Save") {
                guard let i = editingCue else { return }
                let text = String(cueText.prefix(200)).trimmingCharacters(in: .whitespaces)
                store.updateProject(projectID) { proj in
                    var list = cues(proj)
                    guard list.indices.contains(i) else { return }
                    if text.isEmpty { list.remove(at: i) } else { list[i].text = text }
                    proj.captionCues = list
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .sheet(isPresented: $reporting) {
            NavigationStack {
                Form {
                    Picker("Reason", selection: $reportReason) { ForEach(Self.reportReasons, id: \.self) { Text($0).tag($0) } }
                        .pickerStyle(.inline)
                    TextField("Details (optional)", text: $reportDetails, axis: .vertical)
                }
                .navigationTitle("Report this video")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { reporting = false } }
                    ToolbarItem(placement: .confirmationAction) { Button("Send") { reporting = false; report(p) } }
                }
            }
        }
        .alert("Clipora", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) { Button("OK") {} } message: { Text(message ?? "") }
    }

    private func toggleMusic(_ id: String, resource: String, volume: Double) {
        if playingTrack == id { musicPlayer?.stop(); playingTrack = nil; return }
        guard let url = Bundle.main.url(forResource: resource, withExtension: "m4a"), let player = try? AVAudioPlayer(contentsOf: url) else { return }
        player.volume = Float(max(volume, 0.1))
        player.play()
        musicPlayer = player
        playingTrack = id
    }

    private func save(_ relative: String, title: String) {
        Task {
            let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
            guard status == .authorized || status == .limited else {
                message = "Allow Clipora to add to Photos in Settings → Privacy → Photos."
                return
            }
            do {
                try await PHPhotoLibrary.shared().performChanges {
                    PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: Media.url(relative))
                }
                message = "Saved to Photos."
            } catch {
                message = "Couldn't save: \(error.localizedDescription)"
            }
        }
    }

    private func report(_ p: Project) {
        Task {
            do {
                try await generation.backend(for: p).report(ReportRequestDTO(jobId: p.finalJobID, projectId: p.id, reason: reportReason, details: reportDetails))
                message = p.isDemo ? "Thanks. (Demo mode: reports are only sent for server-generated videos.)" : "Thanks — our team will review this video."
            } catch {
                message = "Couldn't send the report: \((error as? BackendError)?.message ?? error.localizedDescription)"
            }
        }
    }
}
