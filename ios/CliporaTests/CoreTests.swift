import XCTest
@testable import Clipora

final class CoreTests: XCTestCase {
    private var n = 0
    private lazy var builder = StoryboardBuilder(idFactory: { [unowned self] in self.n += 1; return "s\(self.n)" })

    func testShortIdeaBecomesSingleScene() {
        let scenes = builder.build("A robot learns to bake bread.")
        XCTAssertEqual(scenes.count, 1)
        XCTAssertEqual(scenes[0].description, "A robot learns to bake bread.")
        XCTAssertTrue((2...10).contains(scenes[0].durationSec))
    }

    func testSceneHeadingsAreParsed() {
        let script = """
        Scene 1: Opening
        Setting: a misty forest
        Mira walks between tall trees. Pan right.
        Narrator: Mira had never been this far from home.
        Scene 2: Discovery
        Mira: Is anyone there?
        A glowing door appears. Close-up.
        """
        let mira = StoryCharacter(id: "c1", name: "Mira", description: "a girl with a red hood")
        let scenes = builder.build(script, knownCharacters: [mira])
        XCTAssertEqual(scenes.count, 2)
        XCTAssertEqual(scenes[0].background, "a misty forest")
        XCTAssertEqual(scenes[0].camera, .panRight)
        XCTAssertEqual(scenes[0].narration, "Mira had never been this far from home.")
        XCTAssertEqual(scenes[0].characterIDs, ["c1"])
        XCTAssertEqual(scenes[1].camera, .closeUp)
        XCTAssertEqual(scenes[1].narration, "Is anyone there?")
        XCTAssertEqual(scenes[1].characterIDs, ["c1"])
    }

    func testScreenplayHeadingsBecomeBackgrounds() {
        let scenes = builder.build("INT. KITCHEN - NIGHT\nA cat stares at the fridge.\n\nEXT. GARDEN - DAY\nThe cat chases a butterfly.")
        XCTAssertEqual(scenes.map(\.background), ["KITCHEN", "GARDEN"])
    }

    func testLongParagraphIsGrouped() {
        let text = (1...12).map { "Sentence number \($0) has exactly seven words." }.joined(separator: " ")
        let scenes = builder.build(text)
        XCTAssertTrue((4...12).contains(scenes.count), "got \(scenes.count)")
    }

    func testAllTemplatesProduceScenes() {
        for t in StoryTemplates.all {
            let scenes = builder.build(t.script)
            XCTAssertGreaterThanOrEqual(scenes.count, 3, t.id)
            XCTAssertTrue(scenes.allSatisfy { !$0.narration.isEmpty }, t.id)
        }
    }

    func testReorderAddRemove() {
        let s = (0..<4).map { Scene(id: "id\($0)", order: $0, description: "scene \($0)") }
        let moved = StoryboardOps.move(s, from: 0, to: 3)
        XCTAssertEqual(moved.map(\.id), ["id1", "id2", "id3", "id0"])
        let added = StoryboardOps.insert(moved, after: 1, Scene(id: "new", order: 99, description: "new"))
        XCTAssertEqual(added.map(\.order), [0, 1, 2, 3, 4])
        XCTAssertEqual(added[2].id, "new")
        XCTAssertEqual(StoryboardOps.remove(added, id: "id2").map(\.order), [0, 1, 2, 3])
    }

    func testEditingReadyResetsButApprovedKeepsClip() {
        let s = [Scene(id: "a", order: 0, description: "one", status: .ready, clipPath: "x"),
                 Scene(id: "b", order: 1, description: "two", status: .approved, clipPath: "y")]
        XCTAssertEqual(StoryboardOps.edit(s, id: "a") { var c = $0; c.description = "changed"; return c }[0].status, .draft)
        let e2 = StoryboardOps.edit(s, id: "b") { var c = $0; c.description = "changed"; return c }
        XCTAssertEqual(e2[1].status, .approved)
        XCTAssertEqual(e2[1].clipPath, "y")
    }

    func testCaptionsCoverTimeline() {
        let scenes = [Scene(id: "a", order: 0, description: "", narration: "Every night, Pip the fox kept the lighthouse burning bright for the boats.", durationSec: 5),
                      Scene(id: "b", order: 1, description: "", narration: "But tonight the light went out.", durationSec: 4)]
        let cues = CaptionBuilder.fromScenes(scenes)
        XCTAssertTrue(cues.allSatisfy { $0.text.count <= CaptionBuilder.maxCharsPerCue })
        XCTAssertEqual(cues.first?.startMs, 0)
        XCTAssertEqual(cues.last?.endMs, 9000)
        for (a, b) in zip(cues, cues.dropFirst()) { XCTAssertLessThanOrEqual(a.endMs, b.startMs) }
    }

    func testCostMatchesRunwayPricing() {
        let caps = ProviderCapabilities.runwayGen45
        let est = CostEstimator.forScenes(caps, [Scene(id: "a", order: 0, description: "x", durationSec: 5),
                                                  Scene(id: "b", order: 1, description: "y", durationSec: 30)], includeNarration: false)
        XCTAssertEqual(est.clipSeconds, 15)
        XCTAssertEqual(est.clipCredits, 180)
        XCTAssertEqual(est.usd(caps), 1.80, accuracy: 1e-9)
    }

    func testCapabilitiesHideUnsupportedRatios() {
        let caps = ProviderCapabilities.runwayGen45
        XCTAssertFalse(caps.ratios(for: .text).contains(.square))
        XCTAssertTrue(caps.ratios(for: .photo).contains(.square))
        XCTAssertEqual(caps.resolutionLabel(.portrait), "720×1280")
    }

    func testPromptLimitAndCharacterConsistency() {
        let c = StoryCharacter(id: "c1", name: "Kai", description: "a courier with silver hair", outfit: "a yellow raincoat")
        let long = Scene(id: "a", order: 0, description: String(repeating: "word ", count: 400), characterIDs: ["c1"])
        XCTAssertLessThanOrEqual(PromptComposer.scenePrompt(long, styleID: "cartoon_2d", characters: [c]).utf16.count, 1000)
        var short = long; short.description = "Kai runs."
        let p = PromptComposer.scenePrompt(short, styleID: "cartoon_2d", characters: [c])
        XCTAssertTrue(p.contains("silver hair") && p.contains("yellow raincoat"))
        var withRef = c; withRef.referenceImagePath = "x.png"
        XCTAssertTrue(PromptComposer.scenePrompt(short, styleID: "cartoon_2d", characters: [withRef], useTags: true).contains("@Kai,"))
    }

    func testReferenceTagFollowsProviderRules() {
        let rule = try! NSRegularExpression(pattern: "^[A-Za-z][A-Za-z0-9_]{2,15}$")
        for name in ["Kai", "Dr. Pip-Fox the Third", "42", "Ø"] {
            let tag = StoryCharacter(id: "x", name: name, description: "").referenceTag
            XCTAssertNotNil(rule.firstMatch(in: tag, range: NSRange(tag.startIndex..., in: tag)), "\(name) -> \(tag)")
        }
    }

    func testDemoJobTimelineIsDerivedFromID() async throws {
        var now = Date(timeIntervalSince1970: 1_000_000)
        let demo = DemoBackend(clock: { now })
        let job = try await demo.createJob(JobRequestDTO(idempotencyKey: "k1", kind: "scene_clip", projectId: "p", prompt: "a fox", durationSec: 5, aspectRatio: "9:16"))
        XCTAssertEqual(job.status, "queued")
        now = now.addingTimeInterval(3)
        let running = try await DemoBackend(clock: { now }).getJob(job.id)
        XCTAssertEqual(running.status, "generating")
        XCTAssertNotNil(running.progress)
        now = now.addingTimeInterval(10)
        let done = try await demo.getJob(job.id)
        XCTAssertEqual(done.status, "complete")
        XCTAssertEqual(done.outputWidth, 720)
        XCTAssertTrue(done.isSample)
    }

    func testRequestEncodingUsesServerFieldNames() throws {
        let req = JobRequestDTO(idempotencyKey: "k", kind: "photo_clip", projectId: "p", imageUploadId: "up_1", likenessConsent: true)
        let json = String(data: try JSONCoding.encoder.encode(req), encoding: .utf8)!
        XCTAssertTrue(json.contains("\"idempotency_key\""))
        XCTAssertTrue(json.contains("\"image_upload_id\":\"up_1\""))
        XCTAssertTrue(json.contains("\"likeness_consent\":true"))
        XCTAssertFalse(json.contains("seed"))
    }
}
