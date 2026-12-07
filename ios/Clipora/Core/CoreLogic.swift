import Foundation

// MARK: - Captions

/// Timed caption cues from scene narration, distributed by word count inside each scene.
enum CaptionBuilder {
    static let maxCharsPerCue = 42

    static func fromScenes(_ scenes: [Scene]) -> [CaptionCue] {
        var cues: [CaptionCue] = []
        var offset = 0
        for scene in scenes.sorted(by: { $0.order < $1.order }) {
            let duration = scene.durationSec * 1000
            cues += splitTimed(scene.narration, start: offset, duration: duration)
            offset += duration
        }
        return cues
    }

    static func splitTimed(_ text: String, start: Int, duration: Int) -> [CaptionCue] {
        let chunks = chunk(text)
        guard !chunks.isEmpty else { return [] }
        let total = max(1, chunks.reduce(0) { $0 + words($1) })
        var t = start
        return chunks.enumerated().map { i, c in
            let share = duration * words(c) / total
            let end = i == chunks.count - 1 ? start + duration : t + max(share, 400)
            defer { t = end }
            return CaptionCue(startMs: t, endMs: end, text: c)
        }
    }

    static func chunk(_ text: String) -> [String] {
        let ws = text.split(whereSeparator: { $0.isWhitespace }).map(String.init)
        var out: [String] = []
        var current = ""
        for w in ws {
            if !current.isEmpty && current.count + 1 + w.count > maxCharsPerCue { out.append(current); current = "" }
            current += current.isEmpty ? w : " " + w
            if w.hasSuffix(".") || w.hasSuffix("!") || w.hasSuffix("?") { out.append(current); current = "" }
        }
        if !current.isEmpty { out.append(current) }
        return out
    }

    private static func words(_ s: String) -> Int { s.split(separator: " ").count }
}

// MARK: - Cost

struct CostEstimate: Equatable {
    var clipSeconds: Int
    var clipCredits: Int
    var keyframeCredits: Int
    var narrationCredits: Int
    var totalCredits: Int { clipCredits + keyframeCredits + narrationCredits }
    func usd(_ caps: ProviderCapabilities) -> Double { Double(totalCredits) * caps.usdPerCredit }
}

/// Offline preview of cost. The server recomputes authoritatively and enforces the quota.
enum CostEstimator {
    static func forScenes(_ caps: ProviderCapabilities, _ scenes: [Scene], includeNarration: Bool) -> CostEstimate {
        let secs = scenes.reduce(0) { $0 + caps.clampDuration($1.durationSec) }
        let chars = includeNarration ? scenes.reduce(0) { $0 + $1.narration.count } : 0
        return CostEstimate(clipSeconds: secs, clipCredits: secs * caps.creditsPerSecond,
                            keyframeCredits: scenes.filter(\.useCharacterKeyframe).count * caps.keyframeCredits,
                            narrationCredits: narrationCredits(caps, chars: chars))
    }

    static func narrationCredits(_ caps: ProviderCapabilities, chars: Int) -> Int {
        chars <= 0 ? 0 : max(1, Int((Double(chars) / 1000 * caps.narrationCreditsPer1000Chars).rounded(.up)))
    }
}

// MARK: - Prompts

enum PromptComposer {
    static func scenePrompt(_ scene: Scene, styleID: String, characters: [StoryCharacter], maxChars: Int = 1000, useTags: Bool = false) -> String {
        let style = StylePresets.byID(styleID)
        let cast = characters.filter { scene.characterIDs.contains($0.id) }.map { c -> String in
            let who = useTags && c.referenceImagePath != nil ? "@\(c.referenceTag)" : c.name
            return [who, c.description, c.outfit.isEmpty ? nil : "wearing \(c.outfit)"]
                .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ", ")
        }.joined(separator: "; ")
        var parts: [String] = []
        let d = scene.description.trimmingCharacters(in: .whitespaces)
        if !d.isEmpty { parts.append(d) }
        if !cast.isEmpty { parts.append("Characters: \(cast).") }
        let bg = scene.background.trimmingCharacters(in: .whitespaces)
        if !bg.isEmpty { parts.append("Setting: \(bg).") }
        parts.append("Camera: \(scene.camera.promptHint).")
        parts.append("Style: \(style.promptFragment).")
        return fit(parts.joined(separator: " "), maxChars)
    }

    static func photoPrompt(_ userPrompt: String, presetID: String?, maxChars: Int = 1000) -> String {
        let parts = [userPrompt.trimmingCharacters(in: .whitespaces), PhotoMotionPresets.byID(presetID)?.promptFragment ?? ""].filter { !$0.isEmpty }
        let text = parts.joined(separator: ". ")
        return fit(text.isEmpty ? "subtle natural motion" : text, maxChars)
    }

    /// Trims at a word boundary so the prompt never exceeds the provider limit (UTF-16 units).
    static func fit(_ text: String, _ maxChars: Int) -> String {
        guard text.utf16.count > maxChars else { return text }
        var cut = String(text.prefix(maxChars))
        while cut.utf16.count > maxChars { cut.removeLast() }
        if let space = cut.lastIndex(of: " "), cut.distance(from: cut.startIndex, to: space) > maxChars / 2 {
            cut = String(cut[..<space])
        }
        return cut.trimmingCharacters(in: CharacterSet(charactersIn: ",; "))
    }
}

// MARK: - Jobs

enum JobStatus: String, Codable {
    case submitting, queued, generating, assembling, complete, failed, cancelled

    var isTerminal: Bool { self == .complete || self == .failed || self == .cancelled }

    var label: String {
        switch self {
        case .submitting: return "Sending"
        case .queued: return "Queued"
        case .generating: return "Generating"
        case .assembling: return "Assembling"
        case .complete: return "Complete"
        case .failed: return "Failed"
        case .cancelled: return "Cancelled"
        }
    }
}

enum JobKind: String, Codable {
    case sceneClip = "scene_clip", photoClip = "photo_clip", assemble, avatar
}

/// One key per user "Generate" intent, stored before any network call so taps/retries can't duplicate paid jobs.
enum IdempotencyKeys {
    static func scene(_ project: String, _ scene: String, attempt: Int) -> String { "scene:\(project):\(scene):\(attempt)" }
    static func photo(_ project: String, attempt: Int) -> String { "photo:\(project):\(attempt)" }
    static func assembly(_ project: String, attempt: Int) -> String { "assemble:\(project):\(attempt)" }
    static func avatar(_ character: String, attempt: Int) -> String { "avatar:\(character):\(attempt)" }
}

// MARK: - Templates

struct StoryTemplate: Identifiable {
    let id: String
    let name: String
    let summary: String
    let mode: CreationMode
    let styleID: String
    let script: String
}

enum StoryTemplates {
    static let all: [StoryTemplate] = [
        StoryTemplate(id: "short_story", name: "Short story", summary: "Three-beat story with a twist", mode: .faceless, styleID: StylePresets.storybook.id, script: """
        Scene 1: Setup
        Setting: a quiet lighthouse on a stormy cliff
        A small fox keeper climbs the spiral stairs with a lantern.
        Narrator: Every night, Pip the fox kept the lighthouse burning.
        Scene 2: Trouble
        Setting: the lamp room, wind howling
        The great lamp flickers and goes dark. Close-up on Pip's worried face.
        Narrator: But tonight, the light went out.
        Scene 3: Twist
        Setting: the cliff edge at night
        Hundreds of fireflies rise from the grass and circle the tower. Camera pulls out.
        Narrator: So Pip asked the fireflies for help, and they answered.
        """),
        StoryTemplate(id: "comedy_sketch", name: "Comedy sketch", summary: "Setup, escalation, punchline", mode: .faceless, styleID: StylePresets.cartoon2D.id, script: """
        Scene 1: Setup
        Setting: a tiny office cubicle
        A cat in a tie stares at a printer. Static shot.
        Narrator: Office cat Biscuit had one job: print the report.
        Scene 2: Escalation
        Setting: the same cubicle, paper everywhere
        The printer shoots paper like confetti while Biscuit dodges. Handheld camera.
        Narrator: The printer had other plans.
        Scene 3: Punchline
        Setting: the cubicle, calm again
        Biscuit naps in the paper tray, report forgotten. Slow push in.
        Narrator: Biscuit found a better use for it.
        """),
        StoryTemplate(id: "tutorial", name: "Tutorial", summary: "Hook, three steps, recap", mode: .explainer, styleID: StylePresets.explainer.id, script: """
        Scene 1: Hook
        Visual: a messy desk transforms into a tidy one
        Narrator: Here is how to clear your desk in three minutes.
        Scene 2: Step one
        Visual: an animated timer and a box labelled keep
        Narrator: Step one. Set a timer and grab one box.
        Scene 3: Step two
        Visual: items sliding into keep, move and toss piles
        Narrator: Step two. Sort everything into keep, move, or toss.
        Scene 4: Recap
        Visual: a clean desk with a check mark
        Narrator: Box it, sort it, done. Try it today.
        """),
        StoryTemplate(id: "lesson", name: "Mini lesson", summary: "Explain one idea clearly", mode: .explainer, styleID: StylePresets.explainer.id, script: """
        Scene 1: Question
        Visual: a raindrop falling toward a puddle
        Narrator: Where does rain actually come from?
        Scene 2: Evaporation
        Visual: sunlight warming the ocean, vapor rising in soft arrows
        Narrator: The sun warms water, and it rises as invisible vapor.
        Scene 3: Condensation
        Visual: vapor gathering into a fluffy cloud
        Narrator: High up it cools and clumps into clouds.
        Scene 4: Rain
        Visual: the cloud darkens and drops fall back to the ocean, camera pulls out
        Narrator: When drops get heavy, they fall. And the cycle starts again.
        """),
        StoryTemplate(id: "product_explainer", name: "Product explainer", summary: "Problem, solution, call to action", mode: .explainer, styleID: StylePresets.stylized3D.id, script: """
        Scene 1: Problem
        Visual: a frustrated character surrounded by sticky notes
        Narrator: Too many tasks and nowhere to put them?
        Scene 2: Solution
        Visual: the sticky notes fly into a glowing phone app, slow push in
        Narrator: Meet a planner that sorts your day for you.
        Scene 3: Benefit
        Visual: the character relaxing as tasks tick off one by one
        Narrator: Less juggling, more doing.
        Scene 4: Call to action
        Visual: the app icon bouncing with a download arrow
        Narrator: Try it free today.
        """),
        StoryTemplate(id: "faceless_episode", name: "Faceless series episode", summary: "Recurring host, hook and payoff", mode: .faceless, styleID: StylePresets.mangaInspired.id, script: """
        Scene 1: Cold open
        Setting: a neon city rooftop at night
        Our hero looks over the skyline as wind whips her scarf. Slow push in.
        Narrator: Nobody believed the city had a secret. Nobody but Kai.
        Scene 2: Clue
        Setting: an alley lit by flickering signs
        Kai kneels to find a glowing map drawn in chalk. Close-up.
        Narrator: Tonight, the clue was right under her feet.
        Scene 3: Cliffhanger
        Setting: the rooftop again
        The map's lines lift off the ground and point to the moon. Camera tilts up.
        Narrator: And it pointed somewhere impossible. Part two tomorrow.
        """),
    ]
}
