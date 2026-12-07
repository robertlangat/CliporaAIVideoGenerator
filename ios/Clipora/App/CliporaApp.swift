import AVFoundation
import SwiftUI
import UserNotifications

@main
struct CliporaApp: App {
    @State private var store: Store
    @State private var settings: AppSettings
    @State private var generation: GenerationCoordinator
    @Environment(\.scenePhase) private var scenePhase

    init() {
        let store = Store()
        let settings = AppSettings()
        _store = State(initialValue: store)
        _settings = State(initialValue: settings)
        _generation = State(initialValue: GenerationCoordinator(store: store, settings: settings))
        // Let previews play sound even with the ring/silent switch on silent.
        try? AVAudioSession.sharedInstance().setCategory(.playback)
    }

    var body: some SwiftUI.Scene {
        WindowGroup {
            RootView()
                .environment(store)
                .environment(settings)
                .environment(generation)
                .tint(Brand.violet)
        }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active: generation.start()
            case .background: generation.enterBackground()
            default: break
            }
        }
    }
}

enum Brand {
    static let ink = Color(red: 0.078, green: 0.067, blue: 0.169)
    static let violet = Color(red: 0.424, green: 0.298, blue: 0.961)
    static let coral = Color(red: 1.0, green: 0.361, blue: 0.478)
    static let sun = Color(red: 1.0, green: 0.788, blue: 0.235)
    static let mint = Color(red: 0.169, green: 0.831, blue: 0.643)
}

enum Route: Hashable {
    case editor(String), photo(String), finish(String), templates, characters, character(String?, avatar: Bool)
}

struct RootView: View {
    @State private var tab = 0
    @State private var createPath: [Route] = []
    @State private var projectsPath: [Route] = []
    @State private var settingsPath: [Route] = []

    var body: some View {
        TabView(selection: $tab) {
            NavigationStack(path: $createPath) {
                CreateView(path: $createPath).withRoutes(path: $createPath)
            }
            .tabItem { Label("Create", systemImage: "plus.circle.fill") }.tag(0)

            NavigationStack(path: $projectsPath) {
                ProjectsView(path: $projectsPath).withRoutes(path: $projectsPath)
            }
            .tabItem { Label("Projects", systemImage: "film.stack") }.tag(1)

            NavigationStack(path: $settingsPath) {
                SettingsView(path: $settingsPath).withRoutes(path: $settingsPath)
            }
            .tabItem { Label("Settings", systemImage: "gearshape") }.tag(2)
        }
    }
}

extension View {
    func withRoutes(path: Binding<[Route]>) -> some View {
        navigationDestination(for: Route.self) { route in
            switch route {
            case .editor(let id): StoryboardEditorView(projectID: id, path: path)
            case .photo(let id): PhotoToVideoView(projectID: id, path: path)
            case .finish(let id): FinishView(projectID: id)
            case .templates: TemplatesView(path: path)
            case .characters: CharactersView(path: path)
            case .character(let id, let avatar): CharacterEditorView(characterID: id, startWithAvatar: avatar)
            }
        }
    }
}

extension Route {
    static func open(_ p: Project) -> Route { p.mode == .photo ? .photo(p.id) : .editor(p.id) }
}
