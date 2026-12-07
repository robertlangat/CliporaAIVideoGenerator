package com.clipora.app.data.remote

import com.clipora.app.data.settings.SettingsStore
import com.clipora.core.jobs.JobSnapshot
import com.clipora.core.model.ProviderCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** HTTP client for the Clipora backend. All provider API keys stay on the server. */
class ApiBackend(
    private val settings: SettingsStore,
    private val json: Json,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build(),
) : GenerationBackend {
    override val id: String get() = "api:" + settings.settings.value.apiBaseUrl
    override val isDemo = false
    private val jsonType = "application/json".toMediaType()
    private val base get() = settings.settings.value.apiBaseUrl

    private suspend fun token(): String {
        settings.authToken?.let { return it }
        val body = json.encodeToString(DeviceAuthRequest(settings.deviceId)).toRequestBody(jsonType)
        val res: DeviceAuthResponse = execute(Request.Builder().url("$base/v1/auth/device").post(body).build(), authed = false)
        settings.authToken = res.token
        return res.token
    }

    private suspend inline fun <reified T> call(spec: (Request.Builder) -> Request.Builder): T {
        val request = spec(Request.Builder()).header("Authorization", "Bearer ${token()}").build()
        return try {
            execute(request, authed = true)
        } catch (e: BackendException) {
            if (e.httpStatus == 401) {
                settings.authToken = null
                execute(spec(Request.Builder()).header("Authorization", "Bearer ${token()}").build(), authed = true)
            } else throw e
        }
    }

    private suspend inline fun <reified T> execute(request: Request, authed: Boolean): T = withContext(Dispatchers.IO) {
        val response: Response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw BackendException("network", "Can't reach the Clipora server. Check your connection.", retryable = true)
        }
        response.use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                val err = runCatching { json.decodeFromString<ErrorEnvelope>(text).error }.getOrNull()
                throw BackendException(
                    code = err?.code ?: "http_${r.code}",
                    message = err?.message ?: "Server error (${r.code})",
                    retryable = err?.retryable ?: (r.code == 429 || r.code >= 500),
                    httpStatus = r.code,
                )
            }
            if (T::class == Unit::class) Unit as T else json.decodeFromString<T>(text)
        }
    }

    override suspend fun capabilities(): ProviderCapabilities =
        call<CapabilitiesDto> { it.url("$base/v1/capabilities").get() }.toDomain()

    override suspend fun uploadImage(file: File, mimeType: String, containsRealPerson: Boolean, likenessConsent: Boolean): UploadResponse {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", file.name, file.asRequestBody(mimeType.toMediaType()))
            .addFormDataPart("contains_real_person", containsRealPerson.toString())
            .addFormDataPart("likeness_consent", likenessConsent.toString())
            .build()
        return call { it.url("$base/v1/uploads").post(body) }
    }

    override suspend fun estimate(requests: List<JobRequestDto>): EstimateDto =
        call { it.url("$base/v1/estimate").post(jsonBody(EstimateRequest(requests))) }

    override suspend fun createJob(request: JobRequestDto): JobSnapshot =
        call<JobDto> { it.url("$base/v1/jobs").header("Idempotency-Key", request.idempotencyKey).post(jsonBody(request)) }.toSnapshot()

    override suspend fun getJob(remoteId: String): JobSnapshot =
        call<JobDto> { it.url("$base/v1/jobs/$remoteId").get() }.toSnapshot()

    override suspend fun cancelJob(remoteId: String): JobSnapshot =
        call<JobDto> { it.url("$base/v1/jobs/$remoteId/cancel").post(ByteArray(0).toRequestBody(null)) }.toSnapshot()

    override suspend fun download(job: JobSnapshot, destination: File) = withContext(Dispatchers.IO) {
        // A fresh signed URL is requested each time because signed URLs expire.
        val fresh = getJob(job.id)
        val url = fresh.outputUrl ?: throw BackendException("no_output", "The video isn't ready yet.", retryable = true)
        val absolute = if (url.startsWith("http")) url else base + url
        val tmp = File(destination.parentFile, destination.name + ".part")
        try {
            http.newCall(Request.Builder().url(absolute).get().build()).execute().use { r ->
                if (!r.isSuccessful) throw BackendException("download_${r.code}", "Download failed (${r.code})", retryable = r.code >= 500 || r.code == 403)
                r.body!!.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            }
        } catch (e: IOException) {
            tmp.delete()
            throw BackendException("network", "Download interrupted. It will resume automatically.", retryable = true)
        }
        if (!tmp.renameTo(destination)) throw BackendException("io", "Couldn't save the video.", retryable = true)
    }

    override suspend fun usage(): UsageDto = call { it.url("$base/v1/usage").get() }

    override suspend fun deleteProject(projectId: String) =
        call<Unit> { it.url("$base/v1/projects/$projectId").delete() }

    override suspend fun report(request: ReportRequest) =
        call<Unit> { it.url("$base/v1/reports").post(jsonBody(request)) }

    private inline fun <reified T> jsonBody(value: T): RequestBody = json.encodeToString(value).toRequestBody(jsonType)

    @kotlinx.serialization.Serializable
    private data class ErrorEnvelope(val error: ErrorDto)
}
