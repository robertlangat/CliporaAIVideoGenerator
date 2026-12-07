import Foundation

/// Small NSRegularExpression helpers (case-insensitive by default where noted).
enum Rx {
    static func compile(_ pattern: String, _ options: NSRegularExpression.Options = []) -> NSRegularExpression {
        // Patterns are constants; a failure here is a programming error.
        try! NSRegularExpression(pattern: pattern, options: options)
    }

    static func matches(_ re: NSRegularExpression, _ s: String) -> Bool {
        re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
    }

    static func wholeMatchGroups(_ re: NSRegularExpression, _ s: String) -> [String]? {
        let range = NSRange(s.startIndex..., in: s)
        guard let m = re.firstMatch(in: s, range: range), m.range == range else { return nil }
        return (0..<m.numberOfRanges).map { i in
            Range(m.range(at: i), in: s).map { String(s[$0]) } ?? ""
        }
    }

    static func firstGroups(_ re: NSRegularExpression, _ s: String) -> [String]? {
        guard let m = re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) else { return nil }
        return (0..<m.numberOfRanges).map { i in Range(m.range(at: i), in: s).map { String(s[$0]) } ?? "" }
    }
}

/// Turns a short idea or a full script into an editable storyboard, on-device.
/// Same rules as the Android StoryboardBuilder: scene headings → blank-line paragraphs → grouped sentences.
struct StoryboardBuilder {
    var idFactory: () -> String = { UUID().uuidString }
    var minDurationSec = 2
    var maxDurationSec = 10
    var wordsPerSecond = 2.5
    var targetWordsPerScene = 18
    var maxScenes = 24

    struct Block { var heading: String?; var lines: [String] }

    private static let heading = Rx.compile(#"^(scene\s*\d+\b.*|(INT|EXT|INT/EXT)\.\s+.+)$"#, [.caseInsensitive])
    private static let intExt = Rx.compile(#"^(INT|EXT|INT/EXT)\.\s+(.+?)(\s+-\s+.*)?$"#, [.caseInsensitive])
    private static let labeled = Rx.compile(#"^([A-Za-z][A-Za-z .'-]{0,24}):\s*(.+)$"#)

    static func wordCount(_ s: String) -> Int {
        s.split(whereSeparator: { $0.isWhitespace }).filter { $0.contains(where: { $0.isLetter || $0.isNumber }) }.count
    }

    func build(_ script: String, knownCharacters: [StoryCharacter] = []) -> [Scene] {
        let text = script.replacingOccurrences(of: "\r\n", with: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return [] }
        return splitBlocks(text).prefix(maxScenes).enumerated().map { toScene($0.offset, $0.element, knownCharacters) }
    }

    func splitBlocks(_ text: String) -> [Block] {
        let lines = text.components(separatedBy: "\n")
        if lines.contains(where: { Rx.matches(Self.heading, $0.trimmingCharacters(in: .whitespaces)) }) {
            var blocks: [Block] = []
            var heading: String? = nil
            var current: [String] = []
            for raw in lines {
                let line = raw.trimmingCharacters(in: .whitespaces)
                if Rx.wholeMatchGroups(Self.heading, line) != nil {
                    if heading != nil || !current.isEmpty { blocks.append(Block(heading: heading, lines: current)) }
                    heading = line; current = []
                } else if !line.isEmpty {
                    current.append(line)
                }
            }
            if heading != nil || !current.isEmpty { blocks.append(Block(heading: heading, lines: current)) }
            return blocks
        }
        let paragraphs = text.components(separatedBy: "\n\n").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        if paragraphs.count > 1 {
            return paragraphs.map { p in Block(heading: nil, lines: p.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }) }
        }
        // One paragraph: group sentences into scenes of ~targetWordsPerScene words.
        var sentences: [String] = []
        let flat = text.replacingOccurrences(of: "\n", with: " ")
        flat.enumerateSubstrings(in: flat.startIndex..<flat.endIndex, options: .bySentences) { sub, _, _, _ in
                if let s = sub?.trimmingCharacters(in: .whitespaces), !s.isEmpty { sentences.append(s) }
            }
        if sentences.isEmpty { sentences = [text] }
        var groups: [[String]] = []
        var words = 0
        for s in sentences {
            let w = Self.wordCount(s)
            if groups.isEmpty || (words + w > targetWordsPerScene && words > 0) {
                groups.append([s]); words = w
            } else {
                groups[groups.count - 1].append(s); words += w
            }
        }
        return groups.map { Block(heading: nil, lines: [$0.joined(separator: " ")]) }
    }

    private func toScene(_ index: Int, _ block: Block, _ known: [StoryCharacter]) -> Scene {
        var background = block.heading.map(headingLocation) ?? ""
        var camera: CameraMove? = nil
        var narration: [String] = []
        var action: [String] = []
        var speakers = Set<String>()

        for line in block.lines {
            if let g = Rx.wholeMatchGroups(Self.labeled, line) {
                let key = g[1].trimmingCharacters(in: .whitespaces)
                let value = g[2].trimmingCharacters(in: .whitespaces)
                switch key.lowercased() {
                case "narrator", "narration", "vo", "voiceover", "voice over": narration.append(value)
                case "setting", "background", "location": background = value
                case "camera", "shot": camera = Self.detectCamera(value) ?? camera
                case "visual", "visuals", "action", "scene": action.append(value)
                default: speakers.insert(key.lowercased()); narration.append(value)
                }
            } else {
                action.append(line)
            }
        }
        let joinedAction = action.joined(separator: " ")
        let description = joinedAction.trimmingCharacters(in: .whitespaces).isEmpty ? narration.joined(separator: " ") : joinedAction
        let joinedNarration = narration.joined(separator: " ")
        let spoken = !joinedNarration.isEmpty ? joinedNarration : (block.heading == nil ? description : "")
        let haystack = (description + " " + spoken).lowercased()
        let characterIDs = known.filter { c in
            let n = c.name.trimmingCharacters(in: .whitespaces)
            guard !n.isEmpty else { return false }
            if speakers.contains(n.lowercased()) { return true }
            let re = Rx.compile("\\b" + NSRegularExpression.escapedPattern(for: n.lowercased()) + "\\b")
            return Rx.matches(re, haystack)
        }.map(\.id)

        return Scene(id: idFactory(), order: index, description: String(description.prefix(800)), background: background,
                     characterIDs: characterIDs,
                     camera: camera ?? Self.detectCamera(description) ?? defaultCamera(index),
                     narration: spoken, durationSec: estimateDuration(spoken))
    }

    func estimateDuration(_ narration: String) -> Int {
        let words = Self.wordCount(narration)
        if words == 0 { return min(max(5, minDurationSec), maxDurationSec) }
        let seconds = Int((Double(words) / wordsPerSecond).rounded(.up)) + 1
        return min(max(seconds, minDurationSec), maxDurationSec)
    }

    private func headingLocation(_ heading: String) -> String {
        if let g = Rx.firstGroups(Self.intExt, heading) {
            return g[2].trimmingCharacters(in: CharacterSet(charactersIn: " .-"))
        }
        guard let colon = heading.firstIndex(of: ":") else { return "" }
        var rest = String(heading[heading.index(after: colon)...])
        if let dash = rest.firstIndex(of: "-") { rest = String(rest[rest.index(after: dash)...]) } else { rest = "" }
        return rest.trimmingCharacters(in: .whitespaces)
    }

    private func defaultCamera(_ index: Int) -> CameraMove {
        [CameraMove.pushIn, .panRight, .staticShot, .pullOut][index % 4]
    }

    static func detectCamera(_ text: String) -> CameraMove? {
        let t = text.lowercased()
        func has(_ any: String...) -> Bool { any.contains { t.contains($0) } }
        if has("close-up", "close up", "closeup") { return .closeUp }
        if has("push in", "push-in", "zoom in", "dolly in") { return .pushIn }
        if has("pull out", "zoom out", "pull back") { return .pullOut }
        if has("pan left") { return .panLeft }
        if has("pan right", "pans across", "pan across") { return .panRight }
        if has("tilt up") { return .tiltUp }
        if has("orbit", "circles around") { return .orbit }
        if has("handheld") { return .handheld }
        if has("static", "locked") { return .staticShot }
        return nil
    }
}

/// Pure storyboard edits; every result is renumbered 0..n-1.
enum StoryboardOps {
    static func renumber(_ scenes: [Scene]) -> [Scene] {
        scenes.enumerated().map { var s = $0.element; s.order = $0.offset; return s }
    }

    static func move(_ scenes: [Scene], from: Int, to: Int) -> [Scene] {
        var list = scenes.sorted { $0.order < $1.order }
        guard list.indices.contains(from), list.indices.contains(to), from != to else { return scenes }
        let item = list.remove(at: from)
        list.insert(item, at: to)
        return renumber(list)
    }

    static func insert(_ scenes: [Scene], after index: Int, _ scene: Scene) -> [Scene] {
        var list = scenes.sorted { $0.order < $1.order }
        list.insert(scene, at: min(max(index + 1, 0), list.count))
        return renumber(list)
    }

    static func remove(_ scenes: [Scene], id: String) -> [Scene] {
        renumber(scenes.sorted { $0.order < $1.order }.filter { $0.id != id })
    }

    /// Editing a READY scene's content invalidates its clip; APPROVED scenes keep theirs until regenerated.
    static func edit(_ scenes: [Scene], id: String, _ transform: (Scene) -> Scene) -> [Scene] {
        scenes.map { old in
            guard old.id == id else { return old }
            var new = transform(old)
            let changed = new.description != old.description || new.background != old.background || new.camera != old.camera
                || new.characterIDs != old.characterIDs || new.durationSec != old.durationSec
            if changed && old.status == .ready { new.status = .draft }
            return new
        }
    }
}
