package com.nuvio.tv.data.remote.mood

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.auth.AuthManager
import com.squareup.moshi.Moshi
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Client delle Edge Function della ricerca Ispirazione.
 *
 * Non passa dal Postgrest SDK perché le funzioni restituiscono payload
 * già pronti per la UI (poster, motivo del punteggio, id dettaglio).
 */
@Singleton
class MoodSearchApi @Inject constructor(
    private val moshi: Moshi,
    private val httpClient: OkHttpClient,
    private val authManager: AuthManager
) {
    private val jsonMediaType = "application/json".toMediaType()
    private val searchAdapter = moshi.adapter(MoodSearchRequest::class.java)
    private val searchResponseAdapter = moshi.adapter(MoodSearchResponse::class.java)
    private val feedbackAdapter = moshi.adapter(MoodFeedbackRequest::class.java)

    suspend fun search(request: MoodSearchRequest): MoodSearchResponse {
        val payload = searchAdapter.toJson(request)
        val body = execute("mood-search", payload)
        return searchResponseAdapter.fromJson(body)
            ?: throw MoodApiException(500, "Risposta Ispirazione non valida")
    }

    suspend fun feedback(request: MoodFeedbackRequest): MoodFeedbackResponse {
        val payload = feedbackAdapter.toJson(request)
        val body = execute("mood-feedback", payload)
        return moshi.adapter(MoodFeedbackResponse::class.java).fromJson(body)
            ?: throw MoodApiException(500, "Risposta feedback non valida")
    }

    private suspend fun execute(function: String, payload: String): String =
        withContext(Dispatchers.IO) {
            val baseUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
            if (baseUrl.isBlank() || !baseUrl.startsWith("http")) {
                throw MoodApiException(0, "Supabase non configurato")
            }
            val accessToken = authManager.getAccessTokenOrNull()
                ?: throw MoodApiException(401, "Sessione non disponibile")

            val request = Request.Builder()
                .url("$baseUrl/functions/v1/$function")
                .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            val response = try {
                httpClient.newCall(request).execute()
            } catch (error: Exception) {
                throw MoodApiException(0, error.message)
            }

            response.use { result ->
                val text = result.body?.string().orEmpty()
                if (!result.isSuccessful) {
                    val serverMessage = runCatching {
                        JSONObject(text).optString("error").takeIf { it.isNotBlank() }
                    }.getOrNull()
                    throw MoodApiException(result.code, serverMessage)
                }
                text
            }
        }
}

class MoodApiException(
    val statusCode: Int,
    val serverMessage: String? = null
) : Exception(serverMessage ?: "Errore Ispirazione ($statusCode)")
