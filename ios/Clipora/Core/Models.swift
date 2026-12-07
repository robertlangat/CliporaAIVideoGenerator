import Foundation

// Domain model. Mirrors android/core (com.clipora.core.model) so both apps behave the same.

enum AspectRatio: String, Codable, CaseIterable, Identifiable {
    case portrait = "9:16"
    case landscape = "16:9"
    case square = "1:1"

    var id: String { rawValue }
    static let `default` = AspectRatio.portrait

    var label: String {
        switch self {
        case .portrait: return "9:16 Vertical"
        case .landscape: return "16:9 Landscape"
        case .square: return "1:1 Square"
        }
    }

    /// width / height
    var value: CGFloat {
        switch self {
        case .portrait: return 9.0 / 16.0
        case .landscape: return 16.0 / 9.0
        case .square: return 1
        }
    }
}

enum CreationMode: String, Codable, CaseIterable {
    case text, photo, faceless, explainer

    var title: String {
        switch self {
        case .text: return "Text to Video"
        case .photo: return "Photo to Video"
        case .faceless: return "Faceless Story"
        case .explainer: return "Animated Explainer"
        }
    }
}

enum CameraMove: String, Codable, CaseIterable, Identifiable {
    case staticShot = "static", pushIn = "push_in", pullOut = "pull_out", panLeft = "pan_left", panRight = "pan_right"
    case tiltUp = "tilt_up", orbit, handheld, closeUp = "close_up"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .staticShot: return "Static"
        case .pushIn: return "Slow push-in"
        case .pullOut: return "Pull out"
        case .panLeft: return "Pan left"
        case .panRight: return "Pan right"
        case .tiltUp: return "Tilt up"
        case .orbit: return "Orbit"
        case .handheld: return "Handheld"
        case .closeUp: return "Close-up"
        }
    }

    var promptHint: String {
        switch self {
        case .staticShot: return "locked-off static camera"
        case .pushIn: return "slow dolly push-in"
        case .pullOut: return "slow pull-out revealing the scene"
        case .panLeft: return "smooth pan to the left"
        case .panRight: return "smooth pan to the right"
        case .tiltUp: return "gentle tilt up"
        case .orbit: return "slow orbit around the subject"
        case .handheld: return "subtle handheld movement"
        case .closeUp: return "close-up framing on the subject"
        }
    }
}

enum SceneStatus: String, Codable {
    case draft, generating, ready, approved, failed

    var label: String {
        switch self {
        case .draft: return "Draft"
        case .generating: return "In progress"
        case .ready: return "Ready to review"
        case .approved: return "Approved ✓"
        case .failed: return "Needs retry"
        }
    }
}

struct Scene: Codable, Identifiable, Equatable, Hashable {
    var id: String
    var order: Int
    var description: String
    var background: String = ""
    var characterIDs: [String] = []
    var camera: CameraMove = .staticShot
    var narration: String = ""
    var durationSec: Int = 5
    var seed: Int64? = nil
    var status: SceneStatus = .draft
    /// Path relative to the media directory (the app container path changes between installs).
    var clipPath: String? = nil
    var clipJobID: String? = nil
    var useCharacterKeyframe: Bool = false
}

struct StoryCharacter: Codable, Identifiable, Equatable, Hashable {
    var id: String
    var name: String
    var description: String
    var outfit: String = ""
    var styleID: String = StylePresets.cartoon2D.id
    var referenceImagePath: String? = nil
    var seed: Int64? = nil
    var likenessConsent: Bool = false

    /// Provider reference tag: 3-16 chars, starts with an ASCII letter, [A-Za-z0-9_].
    var referenceTag: String {
        func ascii(_ c: Swift.Character) -> Bool { ("a"..."z").contains(c) || ("A"..."Z").contains(c) }
        var cleaned = String(name.filter { ascii($0) || ("0"..."9").contains($0) || $0 == "_" })
        if cleaned.isEmpty { cleaned = "char" }
        if let first = cleaned.first, !ascii(first) { cleaned = "c" + cleaned }
        while cleaned.count < 3 { cleaned += "x" }
        return String(cleaned.prefix(16))
    }
}

enum CaptionPosition: String, Codable, CaseIterable { case top, middle, bottom }

struct CaptionSettings: Codable, Equatable {
    var enabled = true
    var position: CaptionPosition = .bottom
}

struct AudioSettings: Codable, Equatable {
    var narrationEnabled = true
    var voiceID = "Maya"
    var musicTrackID: String? = "calm_pulse"
    var musicVolume: Double = 0.25
    var narrationVolume: Double = 1.0
    var duckMusic = true
}

struct CaptionCue: Codable, Equatable, Hashable {
    var startMs: Int
    var endMs: Int
    var text: String
}

struct Project: Codable, Identifiable, Equatable {
    var id: String
    var title: String
    var mode: CreationMode
    var aspectRatio: AspectRatio = .default
    var styleID: String = StylePresets.cartoon2D.id
    var sourceText: String = ""
    var scenes: [Scene] = []
    var photoPath: String? = nil
    var photoMotionPrompt: String = ""
    var photoPresetID: String? = nil
    var photoContainsPerson: Bool? = nil
    var likenessConsent = false
    var captions = CaptionSettings()
    var captionCues: [CaptionCue]? = nil
    var audio = AudioSettings()
    var finalVideoPath: String? = nil
    var finalJobID: String? = nil
    var isDemo = false
    var createdAt: Date
    var updatedAt: Date

    var orderedScenes: [Scene] { scenes.sorted { $0.order < $1.order } }
    var approvedScenes: [Scene] { orderedScenes.filter { $0.status == .approved } }
    var totalDurationSec: Int { scenes.reduce(0) { $0 + $1.durationSec } }
}
