package com.metrolist.android.dj

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal object DjGemini {
    private const val modelUrl =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite"
    private val keyFormat = Regex("(?:AIza[A-Za-z0-9_-]{35}|AQ\\.[A-Za-z0-9._-]{20,512})")
    private val client = OkHttpClient.Builder()
        .callTimeout(7, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    enum class Validation { Available, Rejected, Unavailable }

    fun readKey(text: CharSequence?): String? = text?.toString()?.trim()?.takeIf(keyFormat::matches)

    suspend fun validate(key: String): Validation = exchange(request(modelUrl, key), Validation.Unavailable) { response ->
        when {
            response.isSuccessful -> Validation.Available
            response.code in setOf(400, 401, 403) -> Validation.Rejected
            else -> Validation.Unavailable
        }
    }

    suspend fun interpret(key: String, prompt: String, maxOutputTokens: Int = 96): String? {
        val payload = JSONObject()
            .put("contents", JSONArray().put(JSONObject()
                .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("maxOutputTokens", maxOutputTokens)
                .put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL")))
        val call = Request.Builder()
            .url("$modelUrl:generateContent")
            .header("x-goog-api-key", key)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return exchange<String?>(call, null) { response ->
            if (!response.isSuccessful) return@exchange null
            val parts = JSONObject(response.body.string())
                .optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                ?: return@exchange null
            (0 until parts.length()).mapNotNull { index ->
                val part = parts.optJSONObject(index) ?: return@mapNotNull null
                part.optString("text").takeIf { !part.optBoolean("thought") }
            }.joinToString("").trim().takeIf(String::isNotEmpty)
        }
    }

    private fun request(url: String, key: String) =
        Request.Builder().url(url).header("x-goog-api-key", key).build()

    private suspend fun <T> exchange(request: Request, fallback: T, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resume(fallback)

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use(read)
                    } catch (_: IOException) {
                        fallback
                    } catch (_: JSONException) {
                        fallback
                    }
                    continuation.resume(result)
                }
            })
        }
}
