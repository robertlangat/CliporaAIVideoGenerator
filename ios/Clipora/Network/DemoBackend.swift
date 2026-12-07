import Foundation

/// On-device demo: nothing is generated or charged. Outputs are bundled clips stamped "SAMPLE OUTPUT".
/// Job state is a pure function of the creation time encoded in the job id, so it survives app restarts.
/// Put `#fail` in a prompt to simulate a provider failure.
final class DemoBackend: GenerationBackend {
    let id = "demo"
    let isDemo = true
    private let clock: () -> Date

    init(clock: @escaping () -> Date = Date.init) { self.clock = clock }

    func capabilities() async throws -> ProviderCapabilities { .demo }

    func uploadImage(_ file: URL, containsRealPerson: Bool, likenessConsent: Bool) async throws -> UploadResponse {
        if containsRealPerson && !likenessConsent {
            throw BackendError(code: "likeness_consent_required", message: "Confirm you have permission to animate this person.", retryable: false)
        }
        return UploadResponse(id: "demo-upload-\(UUID().uuidString)", width: nil, height: nil, sizeBytes: 0)
    }

    func estimate(_ jobs: [JobRequestDTO]) async throws -> EstimateDTO {
        let caps = ProviderCapabilities.demo
        let secs = jobs.reduce(0) { total, r in
            total + (r.kind == JobKind.assemble.rawValue ? (r.assembly?.clips.reduce(0) { $0 + $1.durationSec } ?? 0) : caps.clampDuration(r.durationSec))
        }
        let wh = caps.resolutions[jobs.first?.aspectRatio ?? "9:16"]
        return EstimateDTO(credits: 0, usd: 0, durationSec: secs, width: wh?.first, height: wh?.last, creditsRemaining: 9999,
                           allowed: true, reason: "Demo mode: sample clips, no credits used")
    }

    func createJob(_ r: JobRequestDTO) async throws -> JobDTO {
        let fail = r.prompt.lowercased().contains("#fail")
        let ratio = AspectRatio(rawValue: r.aspectRatio) ?? .portrait
        let ms = Int64(clock().timeIntervalSince1970 * 1000)
        let id = ["demo", r.kind, ratio.rawValue.replacingOccurrences(of: ":", with: "x"), String(ms), fail ? "F" : "S", UUID().uuidString.prefix(8).description].joined(separator: "~")
        return try await getJob(id)
    }

    func getJob(_ id: String) async throws -> JobDTO {
        let p = id.split(separator: "~").map(String.init)
        guard p.count >= 6, p[0] == "demo", let ms = Double(p[3]) else {
            throw BackendError(code: "not_found", message: "Demo job not found.", retryable: false, httpStatus: 404)
        }
        let kind = p[1]
        let ratio = p[2].replacingOccurrences(of: "x", with: ":")
        let elapsed = clock().timeIntervalSince1970 - ms / 1000
        let wh = ProviderCapabilities.demo.resolutions[ratio] ?? [720, 1280]
        let assemble = kind == JobKind.assemble.rawValue
        let queued = 1.5, run: Double = assemble ? 4 : 7
        if elapsed < queued { return JobDTO(id: id, kind: kind, status: "queued", isSample: true) }
        if elapsed < queued + run {
            return JobDTO(id: id, kind: kind, status: assemble ? "assembling" : "generating",
                          progress: assemble ? nil : (elapsed - queued) / run, isSample: true)
        }
        if p[4] == "F" {
            return JobDTO(id: id, kind: kind, status: "failed", errorCode: "demo_simulated_failure",
                          errorMessage: "Simulated failure (#fail in prompt). Your draft is safe — edit and retry.", retryable: true, isSample: true)
        }
        return JobDTO(id: id, kind: kind, status: "complete", progress: 1, outputUrl: "demo://\(id)",
                      outputWidth: wh[0], outputHeight: wh[1], outputDurationSec: 4, isSample: true)
    }

    func cancelJob(_ id: String) async throws -> JobDTO {
        var job = try await getJob(id)
        if !(JobStatus(rawValue: job.status)?.isTerminal ?? true) { job.status = "cancelled"; job.progress = nil }
        return job
    }

    func download(_ job: JobDTO, to destination: URL) async throws {
        let p = job.id.split(separator: "~").map(String.init)
        let name: (String, String)
        if job.kind == JobKind.avatar.rawValue {
            name = ("sample_avatar", "png")
        } else {
            switch p.count > 2 ? p[2] : "" {
            case "16x9": name = ("sample_landscape", "mp4")
            case "1x1": name = ("sample_square", "mp4")
            default: name = ("sample_portrait", "mp4")
            }
        }
        guard let src = Bundle.main.url(forResource: name.0, withExtension: name.1) else {
            throw BackendError(code: "missing_sample", message: "Bundled sample missing.", retryable: false)
        }
        try? FileManager.default.removeItem(at: destination)
        try FileManager.default.copyItem(at: src, to: destination)
    }

    func usage() async throws -> UsageDTO? { nil }
    func deleteProject(_ id: String) async throws {}
    func report(_ request: ReportRequestDTO) async throws {}
}
