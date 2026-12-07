import AVKit
import Network
import SwiftUI

/// Plays one or more local clips back-to-back (a rough storyboard preview when several are given).
struct ClipPlayer: View {
    let paths: [String]
    let aspect: AspectRatio
    var maxHeight: CGFloat = 380
    var label = "Video preview"
    @State private var player: AVQueuePlayer?

    var body: some View {
        VideoPlayer(player: player)
            .aspectRatio(aspect.value, contentMode: .fit)
            .frame(maxWidth: .infinity, maxHeight: maxHeight)
            .background(Color.black)
            .clipShape(RoundedRectangle(cornerRadius: 14))
            .accessibilityLabel(label)
            .onAppear(perform: load)
            .onChange(of: paths) { _, _ in load() }
            .onDisappear { player?.pause() }
    }

    private func load() {
        let items = paths.filter { Media.exists($0) }.map { AVPlayerItem(url: Media.url($0)) }
        player = AVQueuePlayer(items: items)
    }
}

struct SampleBadge: View {
    var text = "DEMO · sample output"
    var body: some View {
        Label(text, systemImage: "flask.fill")
            .font(.caption.weight(.semibold))
            .padding(.horizontal, 10).padding(.vertical, 4)
            .background(Brand.sun, in: Capsule())
            .foregroundStyle(Brand.ink)
    }
}

struct DemoBanner: View {
    var body: some View {
        Label("Demo mode: generations are simulated and every result is a labelled sample clip. No credits are used. Turn it off in Settings to use your Clipora server.",
              systemImage: "flask")
            .font(.subheadline)
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Brand.sun.opacity(0.18), in: RoundedRectangle(cornerRadius: 14))
    }
}

@Observable
final class NetworkMonitor {
    static let shared = NetworkMonitor()
    private(set) var isOnline = true
    private let monitor = NWPathMonitor()

    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            DispatchQueue.main.async { self?.isOnline = path.status == .satisfied }
        }
        monitor.start(queue: DispatchQueue(label: "clipora.network"))
    }
}

struct OfflineBanner: View {
    let needsNetwork: Bool
    private var network = NetworkMonitor.shared

    init(needsNetwork: Bool) { self.needsNetwork = needsNetwork }

    var body: some View {
        if needsNetwork && !network.isOnline {
            Label("You're offline. Edits are saved on this device; generation requests will send when you're back online.", systemImage: "wifi.slash")
                .font(.subheadline)
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.red.opacity(0.15), in: RoundedRectangle(cornerRadius: 14))
        }
    }
}

/// Status that only shows a percentage when the backend reports real progress.
struct JobStatusView: View {
    let job: LocalJob

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.caption.weight(.semibold)).foregroundStyle(color)
            if job.isBusy {
                if let p = job.progress { ProgressView(value: p).frame(maxWidth: 160) } else { ProgressView().controlSize(.small) }
            }
            if let msg = job.errorMessage, job.status == .failed || job.status == .submitting {
                Text(msg).font(.caption).foregroundStyle(job.status == .failed ? .red : .secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var label: String {
        switch job.status {
        case .submitting: return job.errorMessage == nil ? "Sending" : "Waiting to send"
        case .generating: return job.progress.map { "Generating \(Int($0 * 100))%" } ?? "Generating"
        case .complete: return job.localPath == nil ? "Downloading" : "Complete"
        default: return job.status.label
        }
    }

    private var color: Color {
        switch job.status {
        case .failed: return .red
        case .complete: return Brand.mint
        case .generating, .assembling: return Brand.violet
        default: return .secondary
        }
    }
}

struct StylePicker: View {
    let selected: String
    let onSelect: (String) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(StylePresets.all) { style in
                    let isOn = style.id == selected
                    Button { onSelect(style.id) } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            RoundedRectangle(cornerRadius: 10)
                                .fill(LinearGradient(colors: style.swatch.map(Color.init(hex:)), startPoint: .topLeading, endPoint: .bottomTrailing))
                                .frame(height: 52)
                            Text(style.name).font(.subheadline.weight(.semibold))
                            Text(style.tagline).font(.caption).foregroundStyle(.secondary)
                        }
                        .frame(width: 112)
                        .padding(8)
                        .overlay(RoundedRectangle(cornerRadius: 14).stroke(isOn ? Brand.violet : Color.secondary.opacity(0.4), lineWidth: isOn ? 3 : 1))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(style.name), \(style.tagline)")
                    .accessibilityAddTraits(isOn ? .isSelected : [])
                }
            }
            .padding(.vertical, 4)
        }
    }
}

struct RatioPicker: View {
    let supported: [AspectRatio]
    let selected: AspectRatio
    let caps: ProviderCapabilities
    let locked: Bool
    let onSelect: (AspectRatio) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Picker("Format", selection: Binding(get: { selected }, set: onSelect)) {
                ForEach(supported) { r in Text(r.rawValue).tag(r) }
            }
            .pickerStyle(.segmented)
            .disabled(locked)
            Text("\(selected.label) · \(caps.resolutionLabel(selected)) · \(caps.minDurationSec)–\(caps.maxDurationSec) s per clip · \(caps.displayName)")
                .font(.caption).foregroundStyle(.secondary)
            if locked { Text("Format is locked once clips exist, so all scenes match.").font(.caption).foregroundStyle(.secondary) }
        }
    }
}

/// Shows duration, resolution and cost before any paid generation.
struct EstimateSheet: View {
    let title: String
    let isDemo: Bool
    let load: () async throws -> EstimateDTO
    let onConfirm: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var estimate: EstimateDTO?
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                if let e = estimate {
                    LabeledContent("Duration", value: "\(e.durationSec) s")
                    if let w = e.width, let h = e.height { LabeledContent("Resolution", value: "\(w)×\(h)") }
                    if isDemo {
                        LabeledContent("Cost", value: "None (demo sample output)")
                    } else {
                        LabeledContent("Cost", value: "\(e.credits) credits (≈ $\(String(format: "%.2f", e.usd)))")
                        LabeledContent("Remaining this month", value: "\(e.creditsRemaining) credits")
                    }
                    if let r = e.reason { Text(r).font(.footnote).foregroundStyle(e.allowed ? Color.secondary : Color.red) }
                } else if let error {
                    Text("Couldn't get a cost estimate: \(error)").foregroundStyle(.red)
                } else {
                    HStack { ProgressView(); Text("Checking cost and quota…") }
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Generate") { onConfirm(); dismiss() }.disabled(estimate?.allowed != true)
                }
            }
            .task {
                do { estimate = try await load() } catch { self.error = (error as? BackendError)?.message ?? error.localizedDescription }
            }
        }
        .presentationDetents([.medium])
    }
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
}

struct SectionHeader: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).font(.headline).padding(.top, 8).accessibilityAddTraits(.isHeader) }
}
