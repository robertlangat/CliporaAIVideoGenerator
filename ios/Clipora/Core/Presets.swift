import Foundation

/// Clipora's own visual styles. Prompt fragments describe generic aesthetics, never studios or franchises.
struct StylePreset: Identifiable, Hashable {
    let id: String
    let name: String
    let tagline: String
    let promptFragment: String
    let swatch: [UInt32]
}

enum StylePresets {
    static let cartoon2D = StylePreset(id: "cartoon_2d", name: "Toon Pop", tagline: "Bold 2D cartoon",
        promptFragment: "flat 2D cartoon animation, clean bold outlines, bright saturated colors, expressive simple shapes",
        swatch: [0xFF6B6B, 0xFFD43B, 0x4DABF7])
    static let stylized3D = StylePreset(id: "stylized_3d", name: "Clay Lab", tagline: "Soft stylized 3D",
        promptFragment: "stylized 3D animation, soft rounded forms, subsurface lighting, playful toy-like materials",
        swatch: [0xB197FC, 0x63E6BE, 0xFFA94D])
    static let mangaInspired = StylePreset(id: "manga_ink", name: "Ink Rush", tagline: "Manga-inspired motion",
        promptFragment: "hand-inked manga-inspired animation, dynamic speed lines, cel shading, dramatic angles",
        swatch: [0x212529, 0xF8F9FA, 0xE03131])
    static let explainer = StylePreset(id: "clean_explainer", name: "Clarity", tagline: "Clean animated explainer",
        promptFragment: "clean vector explainer animation, minimal geometric shapes, generous whitespace, smooth motion graphics",
        swatch: [0x1C7ED6, 0xF1F3F5, 0x20C997])
    static let cinematic = StylePreset(id: "cinematic", name: "Silver Screen", tagline: "Cinematic realism",
        promptFragment: "cinematic shot, shallow depth of field, natural film grain, motivated lighting",
        swatch: [0x343A40, 0xE9C46A, 0x2A9D8F])
    static let storybook = StylePreset(id: "storybook", name: "Paper Tale", tagline: "Painted storybook",
        promptFragment: "painted storybook illustration in motion, textured paper, warm watercolor palette",
        swatch: [0xF4A261, 0xE76F51, 0x2A9D8F])

    static let all = [cartoon2D, stylized3D, mangaInspired, explainer, cinematic, storybook]

    static func byID(_ id: String?) -> StylePreset { all.first { $0.id == id } ?? cartoon2D }
}

struct PhotoMotionPreset: Identifiable, Hashable {
    let id: String
    let name: String
    let promptFragment: String
}

enum PhotoMotionPresets {
    static let all = [
        PhotoMotionPreset(id: "subtle_portrait", name: "Subtle portrait", promptFragment: "subtle natural portrait motion, gentle blink and breathing, soft hair movement, camera nearly still"),
        PhotoMotionPreset(id: "cinematic_pan", name: "Cinematic pan", promptFragment: "slow cinematic pan across the scene with gentle parallax depth"),
        PhotoMotionPreset(id: "cartoon", name: "Cartoon", promptFragment: "transform into a lively 2D cartoon animation with bouncy expressive motion"),
        PhotoMotionPreset(id: "anime_inspired", name: "Anime-inspired", promptFragment: "anime-inspired cel-shaded animation with wind-swept motion and sparkling light"),
        PhotoMotionPreset(id: "vintage", name: "Vintage", promptFragment: "vintage film look, warm faded colors, light flicker and grain, gentle motion"),
        PhotoMotionPreset(id: "retro", name: "Retro", promptFragment: "retro 1980s video look, VHS color bleed, neon glow, playful motion"),
    ]

    static func byID(_ id: String?) -> PhotoMotionPreset? { all.first { $0.id == id } }
}

/// What the selected provider/model can do. Decoded from `GET /v1/capabilities` (snake_case keys).
struct ProviderCapabilities: Codable, Equatable {
    var provider: String
    var model: String
    var displayName: String
    var textToVideoRatios: [String]
    var imageToVideoRatios: [String]
    var minDurationSec: Int
    var maxDurationSec: Int
    var supportsSeed: Bool
    var supportsImageFirstFrame: Bool
    var supportsCharacterReferenceImages: Bool
    var supportsCancel: Bool
    var reportsProgress: Bool
    var supportsVideoToVideo: Bool
    var supportsNarration: Bool
    var creditsPerSecond: Int
    var keyframeCredits: Int
    var narrationCreditsPer1000Chars: Double
    var usdPerCredit: Double
    var maxPromptChars: Int
    var resolutions: [String: [Int]]
    var isDemo: Bool

    func ratios(for mode: CreationMode) -> [AspectRatio] {
        let ids = mode == .photo ? imageToVideoRatios : textToVideoRatios
        return ids.compactMap(AspectRatio.init(rawValue:))
    }

    func clampDuration(_ s: Int) -> Int { min(max(s, minDurationSec), maxDurationSec) }

    func resolutionLabel(_ r: AspectRatio) -> String {
        guard let wh = resolutions[r.rawValue], wh.count == 2 else { return "Not supported" }
        return "\(wh[0])×\(wh[1])"
    }

    /// Runway gen4.5 values verified against docs.dev.runwayml.com (Dec 2026).
    static let runwayGen45 = ProviderCapabilities(
        provider: "runway", model: "gen4.5", displayName: "Runway Gen-4.5",
        textToVideoRatios: ["9:16", "16:9"], imageToVideoRatios: ["9:16", "16:9", "1:1"],
        minDurationSec: 2, maxDurationSec: 10, supportsSeed: true, supportsImageFirstFrame: true,
        supportsCharacterReferenceImages: true, supportsCancel: true, reportsProgress: true,
        supportsVideoToVideo: false, supportsNarration: true, creditsPerSecond: 12, keyframeCredits: 5,
        narrationCreditsPer1000Chars: 5, usdPerCredit: 0.01, maxPromptChars: 1000,
        resolutions: ["9:16": [720, 1280], "16:9": [1280, 720], "1:1": [960, 960]], isDemo: false)

    static let demo: ProviderCapabilities = {
        var c = runwayGen45
        c.provider = "demo"; c.model = "demo-sample"; c.displayName = "Demo (sample clips)"; c.isDemo = true
        return c
    }()
}
