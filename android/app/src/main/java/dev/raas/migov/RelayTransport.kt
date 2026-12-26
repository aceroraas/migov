package dev.raas.migov

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Relay-agnostic contract: any backend (HTTP, Firebase, …) can implement this. */
interface RelayTransport {
    suspend fun health(baseUrl: String): Boolean
    suspend fun register(baseUrl: String, req: RegisterRequest): RegisterResponse
    suspend fun putEvent(baseUrl: String, token: String, env: Envelope): PutEventResponse
    suspend fun inbox(baseUrl: String, token: String, limit: Int = 100, waitSec: Int = 0): InboxResponse
    suspend fun ack(baseUrl: String, token: String, eventIds: List<String>): AckResponse
    suspend fun deleteCountry(baseUrl: String, token: String, req: DeleteCountryRequest): DeleteCountryResponse
}

class RelayException(val status: Int, val errorCode: String?, message: String) : Exception(message)

class HttpRelayTransport(private val client: OkHttpClient = defaultClient()) : RelayTransport {

    override suspend fun health(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val healthClient = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
            val request = Request.Builder().url(endpoint(baseUrl, "/healthz")).get().build()
            healthClient.newCall(request).execute().use { response ->
                response.isSuccessful &&
                    AppJson.decodeFromString<HealthResponse>(response.body?.string().orEmpty()).ok
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    override suspend fun register(baseUrl: String, req: RegisterRequest): RegisterResponse {
        val request = Request.Builder()
            .url(endpoint(baseUrl, "/v1/devices/register"))
            .post(AppJson.encodeToString(req).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return client.executeJson(request)
    }

    override suspend fun putEvent(baseUrl: String, token: String, env: Envelope): PutEventResponse {
        val request = Request.Builder()
            .url(endpoint(baseUrl, "/v1/events"))
            .header("Authorization", "Bearer $token")
            .post(AppJson.encodeToString(env).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return client.executeJson(request)
    }

    override suspend fun inbox(
        baseUrl: String,
        token: String,
        limit: Int,
        waitSec: Int
    ): InboxResponse {
        val request = Request.Builder()
            .url(endpoint(baseUrl, "/v1/inbox?limit=$limit&wait=$waitSec"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return client.executeJson(request)
    }

    override suspend fun ack(baseUrl: String, token: String, eventIds: List<String>): AckResponse {
        val request = Request.Builder()
            .url(endpoint(baseUrl, "/v1/acks"))
            .header("Authorization", "Bearer $token")
            .post(AppJson.encodeToString(AckRequest(eventIds)).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return client.executeJson(request)
    }

    override suspend fun deleteCountry(baseUrl: String, token: String, req: DeleteCountryRequest): DeleteCountryResponse {
        val request = Request.Builder()
            .url(endpoint(baseUrl, "/v1/country/delete"))
            .header("Authorization", "Bearer $token")
            .post(AppJson.encodeToString(req).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return client.executeJson(request)
    }
}

fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(35, TimeUnit.SECONDS)
    .writeTimeout(15, TimeUnit.SECONDS)
    .callTimeout(0, TimeUnit.SECONDS)
    .build()

private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

private fun endpoint(baseUrl: String, path: String): String = baseUrl.trimEnd('/') + path

/** Executes the call on IO and decodes the DTO; non-2xx becomes [RelayException]. [IOException] propagates. */
private suspend inline fun <reified T> OkHttpClient.executeJson(request: Request): T =
    withContext(Dispatchers.IO) {
        newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val apiError = runCatching { AppJson.decodeFromString<ApiError>(body) }.getOrNull()
                val message = apiError?.message?.takeIf { it.isNotBlank() } ?: "HTTP ${response.code}"
                val code = apiError?.error?.takeIf { it.isNotBlank() }
                throw RelayException(response.code, code, message)
            }
            AppJson.decodeFromString<T>(body)
        }
    }
