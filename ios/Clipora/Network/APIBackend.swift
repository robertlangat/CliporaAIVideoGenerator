import Foundation

/// Client for the Clipora FastAPI backend. Provider API keys never reach the app.
final class APIBackend: GenerationBackend {
    private let settings: AppSettings
    private let session: URLSession
    let isDemo = false
    var id: String { "api:" + settings.apiBaseURL }

    init(settings: AppSettings, session: URLSession = .shared) {
        self.settings = settings
        self.session = session
    }

    private var base: String { settings.apiBaseURL }

    // MARK: transport

    private func url(_ path: String) throws -> URL {
        guard let u = URL(string: base + path), u.scheme != nil else {
            throw BackendError(code: "bad_url", message: "Set a valid server URL in Settings.", retryable: false)
        }
        return u
    }

    private func send(_ request: URLRequest) async throws -> (Data, Int) {
        do {
            let (data, response) = try await session.data(for: request)
            return (data, (response as? HTTPURLResponse)?.statusCode ?? 0)
        } catch {
            throw BackendError(code: "network", message: "Can't reach the Clipora server. Check your connection.", retryable: true)
        }
    }

    private func token() async throws -> String {
        if let t = settings.authToken { return t }
        var req = URLRequest(url: try url("/v1/auth/device"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONCoding.encoder.encode(["device_id": settings.deviceID])
        let (data, status) = try await send(req)
        guard (200..<300).contains(status) else { throw BackendError.from(status: status, data: data) }
        let auth = try JSONCoding.decoder.decode(DeviceAuthResponse.self, from: data)
        settings.authToken = auth.token
        return auth.token
    }

    private func call<T: Decodable>(_ method: String, _ path: String, body: Data? = nil, contentType: String = "application/json",
                                    headers: [String: String] = [:], as: T.Type) async throws -> T {
        for attempt in 0..<2 {
            var req = URLRequest(url: try url(path))
            req.httpMethod = method
            req.httpBody = body
            if body != nil { req.setValue(contentType, forHTTPHeaderField: "Content-Type") }
            headers.forEach { req.setValue($0.value, forHTTPHeaderField: $0.key) }
            req.setValue("Bearer \(try await token())", forHTTPHeaderField: "Authorization")
            let (data, status) = try await send(req)
            if status == 401 && attempt == 0 { settings.authToken = nil; continue }
            guard (200..<300).contains(status) else { throw BackendError.from(status: status, data: data) }
            if T.self == EmptyResponse.self { return EmptyResponse() as! T }
            do { return try JSONCoding.decoder.decode(T.self, from: data) }
            catch { throw BackendError(code: "bad_response", message: "Unexpected server response.", retryable: false) }
        }
        throw BackendError(code: "unauthorized", message: "Couldn't sign in to the server.", retryable: true)
    }

    private struct EmptyResponse: Decodable {}

    // MARK: GenerationBackend

    func capabilities() async throws -> ProviderCapabilities {
        try await call("GET", "/v1/capabilities", as: ProviderCapabilities.self)
    }

    func uploadImage(_ file: URL, containsRealPerson: Bool, likenessConsent: Bool) async throws -> UploadResponse {
        let boundary = "clipora-\(UUID().uuidString)"
        var body = Data()
        func field(_ name: String, _ value: String) {
            body.append("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n".data(using: .utf8)!)
        }
        field("contains_real_person", containsRealPerson ? "true" : "false")
        field("likeness_consent", likenessConsent ? "true" : "false")
        body.append("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"\(file.lastPathComponent)\"\r\nContent-Type: image/jpeg\r\n\r\n".data(using: .utf8)!)
        guard let bytes = try? Data(contentsOf: file) else {
            throw BackendError(code: "missing_file", message: "The original image is no longer on this device. Pick it again.", retryable: false)
        }
        body.append(bytes)
        body.append("\r\n--\(boundary)--\r\n".data(using: .utf8)!)
        return try await call("POST", "/v1/uploads", body: body, contentType: "multipart/form-data; boundary=\(boundary)", as: UploadResponse.self)
    }

    func estimate(_ jobs: [JobRequestDTO]) async throws -> EstimateDTO {
        try await call("POST", "/v1/estimate", body: try JSONCoding.encoder.encode(EstimateRequestDTO(jobs: jobs)), as: EstimateDTO.self)
    }

    func createJob(_ request: JobRequestDTO) async throws -> JobDTO {
        try await call("POST", "/v1/jobs", body: try JSONCoding.encoder.encode(request),
                       headers: ["Idempotency-Key": request.idempotencyKey], as: JobDTO.self)
    }

    func getJob(_ id: String) async throws -> JobDTO { try await call("GET", "/v1/jobs/\(id)", as: JobDTO.self) }

    func cancelJob(_ id: String) async throws -> JobDTO { try await call("POST", "/v1/jobs/\(id)/cancel", as: JobDTO.self) }

    func download(_ job: JobDTO, to destination: URL) async throws {
        // Signed URLs expire, so always ask for a fresh one.
        let fresh = try await getJob(job.id)
        guard let raw = fresh.outputUrl, let u = URL(string: raw.hasPrefix("http") ? raw : base + raw) else {
            throw BackendError(code: "no_output", message: "The video isn't ready yet.", retryable: true)
        }
        do {
            let (tmp, response) = try await session.download(from: u)
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            guard (200..<300).contains(status) else {
                throw BackendError(code: "download_\(status)", message: "Download failed (\(status)).", retryable: true)
            }
            try? FileManager.default.removeItem(at: destination)
            try FileManager.default.moveItem(at: tmp, to: destination)
        } catch let e as BackendError {
            throw e
        } catch {
            throw BackendError(code: "network", message: "Download interrupted. It will resume automatically.", retryable: true)
        }
    }

    func usage() async throws -> UsageDTO? { try await call("GET", "/v1/usage", as: UsageDTO.self) }

    func deleteProject(_ id: String) async throws { _ = try await call("DELETE", "/v1/projects/\(id)", as: EmptyResponse.self) }

    func report(_ request: ReportRequestDTO) async throws {
        _ = try await call("POST", "/v1/reports", body: try JSONCoding.encoder.encode(request), as: EmptyResponse.self)
    }
}
