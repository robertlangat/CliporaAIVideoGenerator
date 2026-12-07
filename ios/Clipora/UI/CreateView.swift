import SwiftUI

struct CreateView: View {
    @Binding var path: [Route]
    @Environment(Store.self) private var store
    @Environment(AppSettings.self) private var settings

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("Turn ideas, scripts and photos into short animated videos.")
                    .font(.body).foregroundStyle(.secondary)
                if settings.demoMode { DemoBanner() }

                HeroCard(title: "Text to Video", subtitle: "Type an idea or paste a full script. Get an editable storyboard, then generate scene by scene.",
                         icon: "text.bubble.fill", colors: [Brand.violet, Brand.coral]) { start(.text) }
                HeroCard(title: "Photo to Video", subtitle: "Pick a photo and describe the motion. Portrait, pan, cartoon, retro and more.",
                         icon: "photo.fill", colors: [Brand.coral, Brand.sun]) { start(.photo) }

                SectionHeader("More ways to create")
                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
                    SmallCard(title: "Faceless story", subtitle: "Narrated episodes with recurring characters", icon: "book.fill") {
                        start(.faceless, style: StylePresets.storybook.id)
                    }
                    SmallCard(title: "Explainer", subtitle: "Clean animated lessons and product demos", icon: "lightbulb.fill") {
                        start(.explainer, style: StylePresets.explainer.id)
                    }
                    SmallCard(title: "Templates", subtitle: "Stories, sketches, tutorials, lessons", icon: "square.grid.2x2.fill") { path.append(.templates) }
                    SmallCard(title: "Characters", subtitle: "Save looks to reuse across episodes", icon: "person.2.fill") { path.append(.characters) }
                }
                SmallCard(title: "Selfie to cartoon avatar", subtitle: "Turn your selfie into a reusable character (your consent required)", icon: "face.smiling.fill") {
                    path.append(.character(nil, avatar: true))
                }
            }
            .padding(20)
        }
        .navigationTitle("Clipora")
    }

    private func start(_ mode: CreationMode, style: String? = nil) {
        let p = store.createProject(mode: mode, isDemo: settings.demoMode, styleID: style)
        path.append(Route.open(p))
    }
}

private struct HeroCard: View {
    let title: String, subtitle: String, icon: String
    let colors: [Color]
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Image(systemName: icon).font(.title2)
                    Text(title).font(.title.bold())
                    Spacer()
                    Image(systemName: "sparkles")
                }
                Text(subtitle)
                    .font(.body)
                    .padding(8)
                    .background(Brand.ink.opacity(0.35), in: RoundedRectangle(cornerRadius: 10))
            }
            .foregroundStyle(.white)
            .padding(20)
            .frame(maxWidth: .infinity, minHeight: 132, alignment: .leading)
            .background(LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing), in: RoundedRectangle(cornerRadius: 24))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(title). \(subtitle)")
    }
}

private struct SmallCard: View {
    let title: String, subtitle: String, icon: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 6) {
                Image(systemName: icon).foregroundStyle(Brand.violet)
                Text(title).font(.headline)
                Text(subtitle).font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .padding(14)
            .frame(maxWidth: .infinity, minHeight: 112, alignment: .topLeading)
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(Color.secondary.opacity(0.35)))
        }
        .buttonStyle(.plain)
    }
}

struct TemplatesView: View {
    @Binding var path: [Route]
    @Environment(Store.self) private var store
    @Environment(AppSettings.self) private var settings

    var body: some View {
        List(StoryTemplates.all) { t in
            Button {
                let p = store.createProject(mode: t.mode, isDemo: settings.demoMode, title: t.name, styleID: t.styleID)
                let scenes = StoryboardBuilder().build(t.script, knownCharacters: store.characters)
                store.updateProject(p.id) { $0.sourceText = t.script; $0.scenes = scenes }
                path.append(.editor(p.id))
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(t.name).font(.headline)
                    Text("\(t.summary) · \(StylePresets.byID(t.styleID).name)").font(.subheadline).foregroundStyle(.secondary)
                }
            }
            .foregroundStyle(.primary)
        }
        .navigationTitle("Storyboard templates")
    }
}
