import PhotosUI
import SwiftUI

struct CharactersView: View {
    @Binding var path: [Route]
    @Environment(Store.self) private var store

    var body: some View {
        List {
            Section {
                Text("Saved characters keep the same description, outfit, style, seed and reference image across scenes and episodes. Mention a character by name in your script and Clipora adds them to the scene.")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            ForEach(store.characters) { c in
                Button { path.append(.character(c.id, avatar: false)) } label: {
                    HStack(spacing: 12) {
                        Thumbnail(path: c.referenceImagePath).frame(width: 56, height: 56)
                        VStack(alignment: .leading) {
                            Text(c.name).font(.headline)
                            Text(c.description).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
                            Text(StylePresets.byID(c.styleID).name + (c.seed != nil ? " · seed locked" : "")).font(.caption)
                        }
                    }
                }
                .foregroundStyle(.primary)
            }
        }
        .navigationTitle("Characters")
        .toolbar { Button("New", systemImage: "plus") { path.append(.character(nil, avatar: false)) } }
    }
}

private struct Thumbnail: View {
    let path: String?
    var body: some View {
        if let path, let image = UIImage(contentsOfFile: Media.url(path).path) {
            Image(uiImage: image).resizable().scaledToFill().clipShape(RoundedRectangle(cornerRadius: 10)).accessibilityLabel("Reference image")
        } else {
            Image(systemName: "person.crop.square").resizable().scaledToFit().foregroundStyle(.secondary)
        }
    }
}

struct CharacterEditorView: View {
    let characterID: String?
    let startWithAvatar: Bool
    @Environment(Store.self) private var store
    @Environment(GenerationCoordinator.self) private var generation
    @Environment(\.dismiss) private var dismiss

    @State private var character: StoryCharacter?
    @State private var refPick: PhotosPickerItem?
    @State private var selfiePick: PhotosPickerItem?
    @State private var selfiePath: String?
    @State private var message: String?

    var body: some View {
        Group {
            if let binding = Binding($character) { form(binding) } else { ProgressView() }
        }
        .navigationTitle(character?.name.isEmpty == false ? character!.name : "New character")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if character == nil {
                character = characterID.flatMap(store.character) ?? StoryCharacter(id: UUID().uuidString, name: "", description: "", seed: Int64.random(in: 0...4_294_967_295))
            }
        }
        .onChange(of: refPick) { _, item in importPick(item) { rel in character?.referenceImagePath = rel } }
        .onChange(of: selfiePick) { _, item in importPick(item) { rel in selfiePath = rel } }
        // Pick up the avatar when the background job lands it.
        .onChange(of: avatarJob?.localPath) { _, _ in
            if let id = character?.id, let saved = store.character(id) { character?.referenceImagePath = saved.referenceImagePath }
        }
        .alert("Clipora", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) { Button("OK") {} } message: { Text(message ?? "") }
    }

    private var avatarJob: LocalJob? { character.flatMap { store.jobs(character: $0.id).first } }

    private func form(_ c: Binding<StoryCharacter>) -> some View {
        Form {
            Section("Who") {
                TextField("Name (use it in scripts)", text: c.name)
                TextField("Look: face, hair, body, age range", text: c.description, axis: .vertical).lineLimit(2...5)
                TextField("Outfit", text: c.outfit)
            }
            Section("Visual style") { StylePicker(selected: c.wrappedValue.styleID) { c.wrappedValue.styleID = $0 } }
            Section("Reference image") {
                if c.wrappedValue.referenceImagePath != nil {
                    Thumbnail(path: c.wrappedValue.referenceImagePath).frame(width: 180, height: 180)
                    if avatarJob?.isSample == true && avatarJob?.localPath == c.wrappedValue.referenceImagePath { SampleBadge(text: "DEMO · sample avatar") }
                }
                PhotosPicker(c.wrappedValue.referenceImagePath == nil ? "Add reference image" : "Replace image", selection: $refPick, matching: .images)
                Toggle("If this reference shows a real person, it's me or I have their permission to use their likeness.", isOn: c.likenessConsent)
                    .font(.subheadline)
                Text("Seed \(c.wrappedValue.seed.map(String.init) ?? "random") is reused for every scene with this character so the look stays consistent. If a scene drifts, regenerate just that scene.")
                    .font(.caption).foregroundStyle(.secondary)
            }
            Section(startWithAvatar ? "Selfie → cartoon avatar" : "Make a cartoon avatar from a selfie") {
                Text("Clipora turns your selfie into a stylised character in the style above and saves it as this character's reference image.").font(.subheadline)
                if let selfiePath { Thumbnail(path: selfiePath).frame(width: 120, height: 120) }
                PhotosPicker(selfiePath == nil ? "Choose selfie" : "Change selfie", selection: $selfiePick, matching: .images)
                Button("Create avatar") { createAvatar() }
                    .disabled(selfiePath == nil || !c.wrappedValue.likenessConsent || avatarJob?.isActive == true)
                if !c.wrappedValue.likenessConsent { Text("Turn on the permission toggle above to create an avatar from a real photo.").font(.caption).foregroundStyle(.secondary) }
                if let job = avatarJob { JobStatusView(job: job) }
            }
            Section {
                Button("Save character") { save() }.frame(maxWidth: .infinity)
                if let id = characterID {
                    Button("Delete character", role: .destructive) { store.deleteCharacter(id); dismiss() }.frame(maxWidth: .infinity)
                }
            }
        }
    }

    private func importPick(_ item: PhotosPickerItem?, _ done: @escaping (String) -> Void) {
        guard let item, let id = character?.id else { return }
        Task {
            do {
                guard let data = try await item.loadTransferable(type: Data.self) else { return }
                done(try Media.importImage(data, folder: "characters/\(id)"))
            } catch { message = "Couldn't read that image." }
        }
    }

    private func save() {
        guard let c = character else { return }
        guard !c.name.trimmingCharacters(in: .whitespaces).isEmpty else { message = "Give the character a name."; return }
        store.saveCharacter(c)
        dismiss()
    }

    private func createAvatar() {
        guard let c = character, let selfiePath else { return }
        guard !c.name.trimmingCharacters(in: .whitespaces).isEmpty else { message = "Give the character a name first."; return }
        store.saveCharacter(c)
        do { try generation.generateAvatar(c, selfiePath: selfiePath) } catch { message = (error as? BackendError)?.message ?? error.localizedDescription }
    }
}
