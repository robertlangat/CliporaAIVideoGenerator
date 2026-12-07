import Foundation
import Observation
import UIKit
import UserNotifications

/// Turns user intents into durable jobs and keeps them moving.
///
/// - Every intent gets one idempotency key, recorded in the Store *before* any network call. All intent
///   handling runs on the main actor with no suspension between "is a job already active?" and "insert",
///   so double taps converge on one job; network retries resend the same key, which the server de-duplicates.
/// - `tick()` submits unsent intents, polls running jobs, downloads outputs and applies them to drafts.
///   It runs every few seconds while the app is open and once more when the app goes to the background.
///   The server keeps generating regardless; on relaunch, state is restored from disk and polling resumes.
@MainActor
@Observable
final class GenerationCoordinator {
    let store: Store
    let settings: AppSettings
    let demo: GenerationBackend
    let api: GenerationBackend

    private(set) var capsCache: [String: ProviderCapabilities] = [:]
    @ObservationIgnored private var inFlight = Set<String>()
    @ObservationIgnored private var nextAttempt: [String: Date] = [:]
    @ObservationIgnored private var attempts: [String: Int] = [:]
    @ObservationIgnored private var loop: Task<Void, Never>?
    @ObservationIgnored var appIsActive = true

    init(store: Store, settings: AppSettings, demo: GenerationBackend = DemoBackend(), api: GenerationBackend? = nil) {
        self.store = store
        self.settings = settings
        self.demo = demo
        self.api = api ?? APIBackend(settings: settings)
    }

    // MARK: backends & capabilities

    /// A project created in Demo mode stays a demo project, so samples never mix into a real video.
    func backend(for project: Project?) -> GenerationBackend {
        if let p = project { return p.isDemo ? demo : api }
        return settings.demoMode ? demo : api
    }

    func backend(for job: LocalJob) -> GenerationBackend { job.isDemo ? demo : api }

    func capabilities(for project: Project?) async -> ProviderCapabilities {
        let b = backend(for: project)
        if let c = capsCache[b.id] { return c }
        if let c = try? await b.capabilities() { capsCache[b.id] = c; return c }
        return b.isDemo ? .demo : .runwayGen45
    }

    func cachedCapabilities(for project: Project?) -> ProviderCapabilities {
        let b = backend(for: project)
        return capsCache[b.id] ?? (b.isDemo ? .demo : .runwayGen45)
    }

    func refreshCapabilities() { capsCache.removeAll() }

    // MARK: request builders

    private func sceneRequest(_ p: Project, sceneID: String, caps: ProviderCapabilities, key: String) -> LocalJobRequest? {
        guard let scene = p.scenes.first(where: { $0.id == sceneID }) else { return nil }
        let cast = store.characters.filter { scene.characterIDs.contains($0.id) }
        let refs = scene.useCharacterKeyframe && caps.supportsCharacterReferenceImages
            ? Array(cast.filter { $0.referenceImagePath != nil }.prefix(3)) : []
        let seed = scene.seed ?? cast.compactMap(\.seed).first
        let wire = JobRequestDTO(
            idempotencyKey: key, kind: JobKind.sceneClip.rawValue, projectId: p.id, projectTitle: p.title, sceneId: scene.id,
            prompt: PromptComposer.scenePrompt(scene, styleID: p.styleID, characters: store.characters, maxChars: caps.maxPromptChars, useTags: !refs.isEmpty),
            durationSec: caps.clampDuration(scene.durationSec), aspectRatio: p.aspectRatio.rawValue,
            seed: caps.supportsSeed ? seed : nil, useKeyframe: !refs.isEmpty, likenessConsent: refs.allSatisfy(\.likenessConsent), styleId: p.styleID)
        return LocalJobRequest(wire: wire, references: refs.map {
            LocalReference(path: $0.referenceImagePath!, tag: $0.referenceTag, containsPerson: $0.likenessConsent, consent: $0.likenessConsent)
        })
    }

    private func photoRequest(_ p: Project, caps: ProviderCapabilities, key: String) -> LocalJobRequest {
        let scene = p.scenes.first
        let wire = JobRequestDTO(
            idempotencyKey: key, kind: JobKind.photoClip.rawValue, projectId: p.id, projectTitle: p.title, sceneId: scene?.id,
            prompt: PromptComposer.photoPrompt(p.photoMotionPrompt, presetID: p.photoPresetID, maxChars: caps.maxPromptChars),
            durationSec: caps.clampDuration(scene?.durationSec ?? 5), aspectRatio: p.aspectRatio.rawValue,
            likenessConsent: p.likenessConsent, styleId: p.photoPresetID)
        return LocalJobRequest(wire: wire, imagePath: p.photoPath, imageContainsPerson: p.photoContainsPerson == true)
    }

    func assemblySpec(_ p: Project) -> AssemblySpecDTO {
        let scenes = p.approvedScenes
        let cues = p.captionCues ?? CaptionBuilder.fromScenes(scenes)
        return AssemblySpecDTO(
            clips: scenes.compactMap { s in s.clipJobID.map { AssemblyClipDTO(jobId: $0, sceneId: s.id, durationSec: s.durationSec) } },
            captions: p.captions.enabled ? cues.map { CaptionCueDTO(startMs: $0.startMs, endMs: $0.endMs, text: $0.text) } : [],
            captionPosition: p.captions.position.rawValue,
            narration: p.audio.narrationEnabled ? scenes.filter { !$0.narration.isEmpty }.map { NarrationLineDTO(sceneId: $0.id, text: $0.narration) } : [],
            voiceId: p.audio.narrationEnabled ? p.audio.voiceID : nil, musicTrackId: p.audio.musicTrackID,
            musicVolume: p.audio.musicVolume, narrationVolume: p.audio.narrationVolume, duckMusic: p.audio.duckMusic)
    }

    // MARK: estimates

    func estimateScenes(_ p: Project, sceneIDs: [String]) async throws -> EstimateDTO {
        let caps = await capabilities(for: p)
        let reqs = sceneIDs.compactMap { sceneRequest(p, sceneID: $0, caps: caps, key: "estimate")?.wire }
        return try await backend(for: p).estimate(reqs)
    }

    func estimatePhoto(_ p: Project) async throws -> EstimateDTO {
        let caps = await capabilities(for: p)
        return try await backend(for: p).estimate([photoRequest(p, caps: caps, key: "estimate").wire])
    }

    func estimateAssembly(_ p: Project) async throws -> EstimateDTO {
        let wire = JobRequestDTO(idempotencyKey: "estimate", kind: JobKind.assemble.rawValue, projectId: p.id,
                                 aspectRatio: p.aspectRatio.rawValue, assembly: assemblySpec(p))
        return try await backend(for: p).estimate([wire])
    }

    // MARK: intents

    func generateScenes(_ projectID: String, sceneIDs: [String]) async throws {
        guard let p = store.project(projectID) else { return }
        let caps = await capabilities(for: p)
        for id in sceneIDs { try generateScene(projectID, sceneID: id, caps: caps) }
        kick()
    }

    /// No `await` inside: the active-job check and the insert happen atomically on the main actor.
    private func generateScene(_ projectID: String, sceneID: String, caps: ProviderCapabilities) throws {
        guard let p = store.project(projectID) else { throw BackendError(code: "missing", message: "Project not found", retryable: false) }
        let previous = store.jobs(project: projectID, scene: sceneID)
        if previous.contains(where: { $0.isActive && $0.kind == .sceneClip }) { return }
        let key = IdempotencyKeys.scene(projectID, sceneID, attempt: previous.count + 1)
        guard let request = sceneRequest(p, sceneID: sceneID, caps: caps, key: key) else { return }
        record(p, key: key, kind: .sceneClip, request: request, sceneID: sceneID)
        // Regenerating an approved scene un-approves it; its old clip stays until the new one lands.
        store.updateScene(projectID, sceneID) { $0.status = .generating }
    }

    func generatePhoto(_ projectID: String) async throws {
        guard let p = store.project(projectID) else { return }
        let caps = await capabilities(for: p)
        guard let p = store.project(projectID) else { return }
        guard p.photoPath != nil else { throw BackendError(code: "no_photo", message: "Choose a photo first.", retryable: false) }
        if p.photoContainsPerson == true && !p.likenessConsent {
            throw BackendError(code: "likeness_consent_required", message: "Confirm you have permission to animate this person.", retryable: false)
        }
        let previous = store.jobs(project: projectID, kind: .photoClip)
        if previous.contains(where: \.isActive) { return }
        let key = IdempotencyKeys.photo(projectID, attempt: previous.count + 1)
        record(p, key: key, kind: .photoClip, request: photoRequest(p, caps: caps, key: key), sceneID: p.scenes.first?.id)
        if let s = p.scenes.first { store.updateScene(projectID, s.id) { $0.status = .generating } }
        kick()
    }

    func assemble(_ projectID: String) throws {
        guard let p = store.project(projectID) else { return }
        let approved = p.approvedScenes
        guard !approved.isEmpty, approved.allSatisfy({ $0.clipJobID != nil }) else {
            throw BackendError(code: "nothing_approved", message: "Approve at least one generated scene first.", retryable: false)
        }
        let previous = store.jobs(project: projectID, kind: .assemble)
        if previous.contains(where: \.isActive) { return }
        let key = IdempotencyKeys.assembly(projectID, attempt: previous.count + 1)
        let wire = JobRequestDTO(idempotencyKey: key, kind: JobKind.assemble.rawValue, projectId: p.id, projectTitle: p.title,
                                 aspectRatio: p.aspectRatio.rawValue, assembly: assemblySpec(p))
        record(p, key: key, kind: .assemble, request: LocalJobRequest(wire: wire))
        kick()
    }

    func generateAvatar(_ character: StoryCharacter, selfiePath: String) throws {
        guard character.likenessConsent else {
            throw BackendError(code: "likeness_consent_required", message: "Confirm this selfie is you or that you have permission.", retryable: false)
        }
        let previous = store.jobs(character: character.id)
        if previous.contains(where: \.isActive) { return }
        let key = IdempotencyKeys.avatar(character.id, attempt: previous.count + 1)
        let style = StylePresets.byID(character.styleID)
        let projectID = "avatar-\(character.id)"
        let wire = JobRequestDTO(idempotencyKey: key, kind: JobKind.avatar.rawValue, projectId: projectID, projectTitle: "Avatar: \(character.name)",
                                 prompt: "@selfie as a reusable character: \(character.description). \(style.promptFragment). Full face, friendly expression, plain background.",
                                 aspectRatio: "1:1", likenessConsent: true, styleId: character.styleID)
        let now = Date()
        store.insertJob(LocalJob(id: key, projectID: projectID, characterID: character.id, kind: .avatar, isDemo: settings.demoMode,
                                 isSample: settings.demoMode, createdAt: now, updatedAt: now,
                                 request: LocalJobRequest(wire: wire, references: [LocalReference(path: selfiePath, tag: "selfie", containsPerson: true, consent: true)])))
        kick()
    }

    private func record(_ p: Project, key: String, kind: JobKind, request: LocalJobRequest, sceneID: String? = nil) {
        let now = Date()
        store.insertJob(LocalJob(id: key, projectID: p.id, sceneID: sceneID, kind: kind, isDemo: p.isDemo, isSample: p.isDemo,
                                 createdAt: now, updatedAt: now, request: request))
    }

    func cancel(_ key: String) async {
        guard let job = store.job(key) else { return }
        var status = JobStatus.cancelled
        if let remote = job.remoteID, let dto = try? await backend(for: job).cancelJob(remote) {
            status = JobStatus(rawValue: dto.status) ?? .cancelled
        }
        store.updateJob(key) { $0.status = status; $0.progress = nil }
        if status == .cancelled, let j = store.job(key) { revertScene(j) }
    }

    /// Unsent request → resend the same key (no new cost). Failed server job → a new, consciously confirmed attempt.
    func retrySending(_ key: String) {
        store.updateJob(key) { $0.status = .submitting; $0.errorCode = nil; $0.errorMessage = nil }
        nextAttempt[key] = nil
        kick()
    }

    func revertScene(_ job: LocalJob) {
        guard let sceneID = job.sceneID else { return }
        if let newest = store.jobs(project: job.projectID, scene: sceneID).first, newest.id != job.id { return }
        store.updateScene(job.projectID, sceneID) { s in
            guard s.status == .generating else { return }
            s.status = s.clipPath != nil ? .ready : (job.status == .failed ? .failed : .draft)
        }
    }

    // MARK: engine

    func start() {
        appIsActive = true
        guard loop == nil else { return }
        loop = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                await self.tick()
                try? await Task.sleep(for: .seconds(self.store.activeJobs.isEmpty ? 5 : 3))
            }
        }
    }

    /// Called when the app leaves the foreground: stop the loop but finish one last cycle.
    func enterBackground() {
        appIsActive = false
        loop?.cancel(); loop = nil
        var bg = UIBackgroundTaskIdentifier.invalid
        bg = UIApplication.shared.beginBackgroundTask(withName: "clipora-sync") { UIApplication.shared.endBackgroundTask(bg) }
        Task {
            await self.tick()
            UIApplication.shared.endBackgroundTask(bg)
        }
    }

    private func kick() { Task { await self.tick() } }

    func tick() async {
        for job in store.activeJobs where job.status == .submitting && job.remoteID == nil {
            await submit(job.id)
        }
        for job in store.activeJobs where job.remoteID != nil {
            await poll(job.id)
        }
    }

    private func submit(_ key: String) async {
        guard !inFlight.contains(key), (nextAttempt[key] ?? .distantPast) <= Date(), let job = store.job(key) else { return }
        inFlight.insert(key); defer { inFlight.remove(key) }
        let b = backend(for: job)
        do {
            var wire = job.request.wire
            if let path = job.request.imagePath {
                wire.imageUploadId = try await uploadOnce(b, path: path, containsPerson: job.request.imageContainsPerson, consent: wire.likenessConsent)
            }
            if !job.request.references.isEmpty {
                var refs: [ReferenceImageDTO] = []
                for r in job.request.references {
                    refs.append(ReferenceImageDTO(uploadId: try await uploadOnce(b, path: r.path, containsPerson: r.containsPerson, consent: r.consent), tag: r.tag))
                }
                wire.referenceImages = refs
            }
            let dto = try await b.createJob(wire)
            attempts[key] = nil
            store.updateJob(key) { j in
                j.remoteID = dto.id; j.status = JobStatus(rawValue: dto.status) ?? .queued; j.progress = dto.progress
                j.errorCode = nil; j.errorMessage = nil
            }
        } catch {
            let e = error as? BackendError ?? BackendError(code: "error", message: error.localizedDescription, retryable: true)
            let n = (attempts[key] ?? 0) + 1
            attempts[key] = n
            if e.retryable && n < 8 {
                nextAttempt[key] = Date().addingTimeInterval(min(300, pow(2, Double(n)) * 5))
                store.updateJob(key) { $0.errorCode = e.code; $0.errorMessage = "Waiting to retry: \(e.message)"; $0.retryable = true }
            } else {
                store.updateJob(key) { $0.status = .failed; $0.errorCode = e.code; $0.errorMessage = e.message; $0.retryable = e.retryable }
                if let j = store.job(key) { revertScene(j); notify(j, success: false) }
            }
        }
    }

    private func uploadOnce(_ b: GenerationBackend, path: String, containsPerson: Bool, consent: Bool) async throws -> String {
        if let cached = store.cachedUpload(backend: b.id, path: path) { return cached }
        guard Media.exists(path) else {
            throw BackendError(code: "missing_file", message: "The original image is no longer on this device. Pick it again.", retryable: false)
        }
        let up = try await b.uploadImage(Media.url(path), containsRealPerson: containsPerson, likenessConsent: consent)
        store.cacheUpload(backend: b.id, path: path, id: up.id)
        return up.id
    }

    private func poll(_ key: String) async {
        guard !inFlight.contains(key), let job = store.job(key), let remote = job.remoteID else { return }
        inFlight.insert(key); defer { inFlight.remove(key) }
        let b = backend(for: job)
        let dto: JobDTO
        do { dto = try await b.getJob(remote) } catch {
            if let e = error as? BackendError, e.httpStatus == 404 {
                store.updateJob(key) { $0.status = .failed; $0.errorCode = "not_found"; $0.errorMessage = "This job no longer exists on the server." }
                if let j = store.job(key) { revertScene(j) }
            }
            return
        }
        let status = JobStatus(rawValue: dto.status) ?? .queued
        store.updateJob(key) { j in
            j.status = status; j.progress = dto.progress; j.errorCode = dto.errorCode; j.errorMessage = dto.errorMessage
            j.retryable = dto.retryable; j.outputWidth = dto.outputWidth; j.outputHeight = dto.outputHeight
            j.outputDurationSec = dto.outputDurationSec; j.isSample = dto.isSample || j.isDemo
        }
        switch status {
        case .complete where job.localPath == nil:
            let ext = job.kind == .avatar ? "png" : "mp4"
            let folder = job.projectID + "/" + (job.kind == .assemble ? "exports" : "clips")
            let rel = Media.newFile(folder: folder, name: "\(job.kind.rawValue)_\(UUID().uuidString.prefix(8)).\(ext)")
            do {
                try await b.download(dto, to: Media.url(rel))
            } catch {
                store.updateJob(key) { $0.errorMessage = "Downloading… \((error as? BackendError)?.message ?? "")" }
                return
            }
            store.updateJob(key) { $0.localPath = rel; $0.errorMessage = nil }
            if let j = store.job(key) { apply(j); notify(j, success: true) }
        case .failed, .cancelled:
            if let j = store.job(key) {
                revertScene(j)
                if status == .failed { notify(j, success: false) }
            }
        default:
            break
        }
    }

    /// Only the newest job for a scene/project may change the draft.
    private func apply(_ job: LocalJob) {
        guard let path = job.localPath else { return }
        switch job.kind {
        case .sceneClip, .photoClip:
            guard let sceneID = job.sceneID, store.jobs(project: job.projectID, scene: sceneID).first?.id == job.id else { return }
            store.updateScene(job.projectID, sceneID) { $0.status = .ready; $0.clipPath = path; $0.clipJobID = job.remoteID }
        case .assemble:
            guard store.jobs(project: job.projectID, kind: .assemble).first?.id == job.id else { return }
            store.updateProject(job.projectID) { $0.finalVideoPath = path; $0.finalJobID = job.remoteID }
        case .avatar:
            guard let cid = job.characterID, var c = store.character(cid) else { return }
            c.referenceImagePath = path
            store.saveCharacter(c)
        }
    }

    // MARK: notifications

    func requestNotificationPermission() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
    }

    private func notify(_ job: LocalJob, success: Bool) {
        guard settings.notificationsEnabled, !appIsActive else { return }
        let what: String = {
            switch job.kind {
            case .sceneClip: return "Scene clip"
            case .photoClip: return "Photo animation"
            case .assemble: return "Your video"
            case .avatar: return "Your cartoon avatar"
            }
        }()
        let content = UNMutableNotificationContent()
        content.title = success ? "\(what) is ready" : "\(what) couldn't be generated"
        content.body = success ? (job.isSample ? "Demo sample output · tap to preview" : "Open Clipora to preview and export")
            : (job.errorMessage ?? "Your draft is saved. Open Clipora to retry.")
        content.userInfo = ["project_id": job.projectID]
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: job.id, content: content, trigger: nil))
    }
}
