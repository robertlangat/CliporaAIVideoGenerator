import Foundation

/// JSON coders matching the backend's snake_case wire format.
/// Note: fields use "Id" (not "ID") so camelCase <-> snake_case conversion round-trips.
enum JSONCoding {
    static let encoder: JSONEncoder = {
        let e = JSONEncoder()
        e.keyEncodingStrategy = .convertToSnakeCase
        return e
    }()
    static let decoder: JSONDecoder = {
        let d = JSONDecoder()
        d.keyDecodingStrategy = .convertFromSnakeCase
        return d
    }()
}

struct BackendError: Error, LocalizedError {
    var code: String
    var message: String
    var retryable: Bool
    var httpStatus: Int? = nil
    var errorDescription: String? { message }
}

struct DeviceAuthResponse: Codable { var userId: String; var token: String }

struct UploadResponse: Codable { var id: String; var width: Int?; var height: Int?; var sizeBytes: Int }

struct ReferenceImageDTO: Codable, Equatable { var uploadId: String; var tag: String }
struct CaptionCueDTO: Codable, Equatable { var startMs: Int; var endMs: Int; var text: String }
struct AssemblyClipDTO: Codable, Equatable { var jobId: String; var sceneId: String; var durationSec: Int }
struct NarrationLineDTO: Codable, Equatable { var sceneId: String; var text: String }

struct AssemblySpecDTO: Codable, Equatable {
    var clips: [AssemblyClipDTO]
    var captions: [CaptionCueDTO] = []
    var captionPosition: String = "bottom"
    var narration: [NarrationLineDTO] = []
    var voiceId: String? = nil
    var musicTrackId: String? = nil
    var musicVolume: Double = 0.25
    var narrationVolume: Double = 1
    var duckMusic: Bool = true
}

struct JobRequestDTO: Codable, Equatable {
    var idempotencyKey: String
    var kind: String
    var projectId: String
    var projectTitle: String = ""
    var sceneId: String? = nil
    var prompt: String = ""
    var durationSec: Int = 5
    var aspectRatio: String = "9:16"
    var seed: Int64? = nil
    var imageUploadId: String? = nil
    var referenceImages: [ReferenceImageDTO] = []
    var useKeyframe: Bool = false
    var likenessConsent: Bool = false
    var styleId: String? = nil
    var assembly: AssemblySpecDTO? = nil
}

struct EstimateRequestDTO: Codable { var jobs: [JobRequestDTO] }

struct JobDTO: Codable, Equatable {
    var id: String
    var kind: String
    var status: String
    var progress: Double? = nil
    var errorCode: String? = nil
    var errorMessage: String? = nil
    var retryable: Bool = false
    var outputUrl: String? = nil
    var outputWidth: Int? = nil
    var outputHeight: Int? = nil
    var outputDurationSec: Double? = nil
    var isSample: Bool = false
}

struct EstimateDTO: Codable, Equatable {
    var credits: Int
    var usd: Double
    var durationSec: Int
    var width: Int?
    var height: Int?
    var creditsRemaining: Int
    var allowed: Bool
    var reason: String?
}

struct UsageDTO: Codable {
    var creditsLimit: Int
    var creditsUsed: Int
    var creditsReserved: Int
    var periodEnd: String
    var retentionDaysUploads: Int
    var retentionDaysOutputs: Int
}

struct ReportRequestDTO: Codable { var jobId: String?; var projectId: String?; var reason: String; var details: String = "" }

private struct ErrorEnvelope: Codable { struct Body: Codable { var code: String; var message: String; var retryable: Bool }; var error: Body }

extension BackendError {
    static func from(status: Int, data: Data) -> BackendError {
        if let env = try? JSONCoding.decoder.decode(ErrorEnvelope.self, from: data) {
            return BackendError(code: env.error.code, message: env.error.message, retryable: env.error.retryable, httpStatus: status)
        }
        return BackendError(code: "http_\(status)", message: "Server error (\(status))", retryable: status == 429 || status >= 500, httpStatus: status)
    }
}

/// Everything the app needs from a generation service: the Clipora server, or the on-device demo.
protocol GenerationBackend: AnyObject {
    var id: String { get }
    var isDemo: Bool { get }
    func capabilities() async throws -> ProviderCapabilities
    func uploadImage(_ file: URL, containsRealPerson: Bool, likenessConsent: Bool) async throws -> UploadResponse
    func estimate(_ jobs: [JobRequestDTO]) async throws -> EstimateDTO
    func createJob(_ request: JobRequestDTO) async throws -> JobDTO
    func getJob(_ id: String) async throws -> JobDTO
    func cancelJob(_ id: String) async throws -> JobDTO
    func download(_ job: JobDTO, to destination: URL) async throws
    func usage() async throws -> UsageDTO?
    func deleteProject(_ id: String) async throws
    func report(_ request: ReportRequestDTO) async throws
}
