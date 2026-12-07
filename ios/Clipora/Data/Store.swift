import Foundation
import Observation
import UIKit

/// Media files live under Application Support/Clipora/media and are referenced by *relative* paths,
/// because the app container's absolute path changes between installs and updates.
enum Media {
    static let root: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Clipora", isDirectory: true)
        try? FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        return base
    }()

    static let mediaDir: URL = {
        let d = root.appendingPathComponent("media", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }()

    static func url(_ relative: String) -> URL { mediaDir.appendingPathComponent(relative) }

    static func exists(_ relative: String?) -> Bool {
        guard let r = relative else { return false }
        return FileManager.default.fileExists(atPath: url(r).path)
    }

    /// Creates `<folder>/<name>` and returns its relative path.
    static func newFile(folder: String, name: String) -> String {
        let dir = mediaDir.appendingPathComponent(folder, isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return folder + "/" + name
    }

    /// Saves picked image data as JPEG (the server accepts JPEG/PNG/WebP; iPhone photos are often HEIC),
    /// downscaled to at most 4096 px. Returns the relative path.
    static func importImage(_ data: Data, folder: String) throws -> String {
        guard let image = UIImage(data: data) else {
            throw BackendError(code: "bad_image", message: "Couldn't read that image. Try another one.", retryable: false)
        }
        let maxSide: CGFloat = 4096
        let scale = min(1, maxSide / max(image.size.width, image.size.height))
        let target = CGSize(width: image.size.width * scale, height: image.size.height * scale)
        let renderer = UIGraphicsImageRenderer(size: target, format: { let f = UIGraphicsImageRendererFormat(); f.scale = 1; return f }())
        let resized = renderer.image { _ in image.draw(in: CGRect(origin: .zero, size: target)) }
        guard let jpeg = resized.jpegData(compressionQuality: 0.9) else {
            throw BackendError(code: "bad_image", message: "Couldn't convert that image.", retryable: false)
        }
        if jpeg.count > 20 * 1024 * 1024 {
            throw BackendError(code: "file_too_large", message: "That image is larger than 20 MB. Pick a smaller one.", retryable: false)
        }
        let rel = newFile(folder: folder, name: "photo_\(Int(Date().timeIntervalSince1970 * 1000)).jpg")
        try jpeg.write(to: url(rel), options: .atomic)
        return rel
    }
}

/// A request frozen when the user tapped Generate, plus local files still to upload.
struct LocalJobRequest: Codable, Equatable {
    var wire: JobRequestDTO
    var imagePath: String? = nil
    var imageContainsPerson = false
    var references: [LocalReference] = []
}

struct LocalReference: Codable, Equatable { var path: String; var tag: String; var containsPerson: Bool; var consent: Bool }

/// Local record of every generation the user asked for; `id` is the idempotency key.
struct LocalJob: Codable, Identifiable, Equatable {
    var id: String
    var remoteID: String? = nil
    var projectID: String
    var sceneID: String? = nil
    var characterID: String? = nil
    var kind: JobKind
    var status: JobStatus = .submitting
    var progress: Double? = nil
    var errorCode: String? = nil
    var errorMessage: String? = nil
    var retryable = false
    var localPath: String? = nil
    var outputWidth: Int? = nil
    var outputHeight: Int? = nil
    var outputDurationSec: Double? = nil
    var isDemo: Bool
    var isSample: Bool
    var createdAt: Date
    var updatedAt: Date
    var request: LocalJobRequest

    /// Still needs work: not yet accepted, running, or finished but not downloaded.
    var isActive: Bool { !status.isTerminal || (status == .complete && localPath == nil) }
    var isBusy: Bool { isActive && status != .complete }
}

/// Drafts, characters and jobs, persisted as JSON on every change (autosave), observed by SwiftUI.
@MainActor
@Observable
final class Store {
    private(set) var projects: [Project] = []
    private(set) var characters: [StoryCharacter] = []
    private(set) var jobs: [LocalJob] = []
    /// Upload cache: "<backend id>|<relative path>" -> upload id, so each file uploads once.
    private var uploads: [String: String] = [:]

    private let fileURL: URL

    init(fileURL: URL = Media.root.appendingPathComponent("store.json")) {
        self.fileURL = fileURL
        load()
    }

    private struct Snapshot: Codable {
        var projects: [Project]; var characters: [StoryCharacter]; var jobs: [LocalJob]; var uploads: [String: String]
    }

    private func load() {
        guard let data = try? Data(contentsOf: fileURL),
              let snap = try? JSONDecoder().decode(Snapshot.self, from: data) else { return }
        projects = snap.projects; characters = snap.characters; jobs = snap.jobs; uploads = snap.uploads
    }

    private func persist() {
        let snap = Snapshot(projects: projects, characters: characters, jobs: jobs, uploads: uploads)
        if let data = try? JSONEncoder().encode(snap) { try? data.write(to: fileURL, options: .atomic) }
    }

    // MARK: projects

    var sortedProjects: [Project] { projects.sorted { $0.updatedAt > $1.updatedAt } }

    func project(_ id: String) -> Project? { projects.first { $0.id == id } }

    @discardableResult
    func createProject(mode: CreationMode, isDemo: Bool, title: String? = nil, styleID: String? = nil) -> Project {
        let now = Date()
        let defaultTitle: String = {
            switch mode {
            case .text: return "Untitled story"
            case .photo: return "Photo animation"
            case .faceless: return "Faceless episode"
            case .explainer: return "Explainer"
            }
        }()
        var p = Project(id: UUID().uuidString, title: title ?? defaultTitle, mode: mode, styleID: styleID ?? StylePresets.cartoon2D.id,
                        isDemo: isDemo, createdAt: now, updatedAt: now)
        if mode == .photo { p.scenes = [Scene(id: "photo-\(p.id)", order: 0, description: "Photo animation", durationSec: 5)] }
        projects.append(p)
        persist()
        return p
    }

    func updateProject(_ id: String, _ transform: (inout Project) -> Void) {
        guard let i = projects.firstIndex(where: { $0.id == id }) else { return }
        transform(&projects[i])
        projects[i].updatedAt = Date()
        persist()
    }

    func updateScene(_ projectID: String, _ sceneID: String, _ transform: (inout Scene) -> Void) {
        updateProject(projectID) { p in
            if let i = p.scenes.firstIndex(where: { $0.id == sceneID }) { transform(&p.scenes[i]) }
        }
    }

    func deleteProject(_ id: String) {
        projects.removeAll { $0.id == id }
        jobs.removeAll { $0.projectID == id }
        try? FileManager.default.removeItem(at: Media.mediaDir.appendingPathComponent(id))
        persist()
    }

    // MARK: characters

    func character(_ id: String) -> StoryCharacter? { characters.first { $0.id == id } }

    func saveCharacter(_ c: StoryCharacter) {
        if let i = characters.firstIndex(where: { $0.id == c.id }) { characters[i] = c } else { characters.append(c) }
        persist()
    }

    func deleteCharacter(_ id: String) { characters.removeAll { $0.id == id }; persist() }

    // MARK: jobs (newest first)

    func job(_ key: String) -> LocalJob? { jobs.first { $0.id == key } }
    func jobs(project: String) -> [LocalJob] { jobs.filter { $0.projectID == project }.sorted { $0.createdAt > $1.createdAt } }
    func jobs(project: String, scene: String) -> [LocalJob] { jobs(project: project).filter { $0.sceneID == scene } }
    func jobs(project: String, kind: JobKind) -> [LocalJob] { jobs(project: project).filter { $0.kind == kind } }
    func jobs(character: String) -> [LocalJob] { jobs.filter { $0.characterID == character }.sorted { $0.createdAt > $1.createdAt } }
    var activeJobs: [LocalJob] { jobs.filter(\.isActive) }

    /// Insert-if-absent: the first record for an idempotency key wins.
    func insertJob(_ job: LocalJob) {
        guard self.job(job.id) == nil else { return }
        jobs.append(job)
        persist()
    }

    func updateJob(_ key: String, _ transform: (inout LocalJob) -> Void) {
        guard let i = jobs.firstIndex(where: { $0.id == key }) else { return }
        transform(&jobs[i])
        jobs[i].updatedAt = Date()
        persist()
    }

    func cachedUpload(backend: String, path: String) -> String? { uploads[backend + "|" + path] }
    func cacheUpload(backend: String, path: String, id: String) { uploads[backend + "|" + path] = id; persist() }
}
