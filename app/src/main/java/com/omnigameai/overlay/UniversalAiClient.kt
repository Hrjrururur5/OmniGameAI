package com.omnigameai.overlay

import android.graphics.Bitmap
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class AiDecision(
    val rawJson: JSONObject,
    val commentary: String,
    val evalOrStatus: String,
    val action: String,
    val moveUci: String,
    val moveSan: String,
    val myTurn: Boolean,
    val gameOver: Boolean,
    val xNorm: Float,
    val yNorm: Float,
    val x2Norm: Float,
    val y2Norm: Float,
    val durationMs: Long,
    val latencyMs: Long
)

object UniversalAiClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun bitmapToJpegBase64(bitmap: Bitmap, maxSide: Int = 1024, quality: Int = 78): String {
        val w = bitmap.width
        val h = bitmap.height
        val scale = if (maxOf(w, h) > maxSide) maxSide.toFloat() / maxOf(w, h) else 1f
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (w * scale).toInt().coerceAtLeast(1),
                (h * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled !== bitmap) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun askVision(
        provider: AiProvider,
        apiKey: String,
        model: String,
        customUrl: String,
        prompt: String,
        jpegBase64: String
    ): AiDecision {
        if (apiKey.isBlank() && provider != AiProvider.CUSTOM) {
            throw IllegalStateException("Missing API key for ${provider.displayName}. Open OmniGame AI app to paste your key.")
        }
        val t0 = System.currentTimeMillis()
        val rawText = when (provider) {
            AiProvider.GEMINI -> callGemini(apiKey, model, prompt, jpegBase64)
            AiProvider.ANTHROPIC -> callAnthropic(apiKey, model, prompt, jpegBase64)
            AiProvider.OPENROUTER, AiProvider.OPENAI, AiProvider.GROQ, AiProvider.CUSTOM -> {
                val url = if (provider == AiProvider.CUSTOM) customUrl else provider.defaultUrl
                callOpenAiCompatible(provider, url, apiKey, model, prompt, jpegBase64)
            }
        }
        val latency = System.currentTimeMillis() - t0
        val obj = extractJsonObject(rawText)
        return AiDecision(
            rawJson = obj,
            commentary = obj.optString("commentary", obj.optString("thought", "Thinking...")),
            evalOrStatus = obj.optString("eval", obj.optString("telemetry", "")),
            action = obj.optString("action", "wait").lowercase(),
            moveUci = obj.optString("move_uci", "").trim().lowercase(),
            moveSan = obj.optString("move_san", ""),
            myTurn = obj.optBoolean("my_turn", true),
            gameOver = obj.optBoolean("game_over", false),
            xNorm = obj.optDouble("x", 0.5).toFloat().coerceIn(0.02f, 0.98f),
            yNorm = obj.optDouble("y", 0.5).toFloat().coerceIn(0.02f, 0.98f),
            x2Norm = obj.optDouble("x2", 0.5).toFloat().coerceIn(0.02f, 0.98f),
            y2Norm = obj.optDouble("y2", 0.5).toFloat().coerceIn(0.02f, 0.98f),
            durationMs = obj.optLong("duration_ms", 350L).coerceIn(80L, 2500L),
            latencyMs = latency
        )
    }

    private fun callGemini(apiKey: String, model: String, prompt: String, b64: String): String {
        val cleanModel = model.removePrefix("models/")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent"
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", prompt))
                    put(JSONObject().put("inlineData", JSONObject().apply {
                        put("mimeType", "image/jpeg")
                        put("data", b64)
                    }))
                })
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.25)
                put("responseMimeType", "application/json")
            })
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            val str = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw RuntimeException("Gemini HTTP ${resp.code}: ${str.take(220)}")
            }
            val root = JSONObject(str)
            return root.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        }
    }

    private fun callOpenAiCompatible(
        provider: AiProvider,
        url: String,
        apiKey: String,
        model: String,
        prompt: String,
        b64: String
    ): String {
        val contentArr = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", prompt))
            put(JSONObject().put("type", "image_url").put("image_url", JSONObject().apply {
                put("url", "data:image/jpeg;base64,$b64")
            }))
        }
        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.25)
            put("max_tokens", 350)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", contentArr)
            }))
        }
        val rb = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(jsonMedia))
        if (apiKey.isNotBlank()) {
            rb.addHeader("Authorization", "Bearer $apiKey")
        }
        if (provider == AiProvider.OPENROUTER) {
            rb.addHeader("HTTP-Referer", "https://github.com/omnigame-ai")
            rb.addHeader("X-Title", "OmniGame AI Overlay")
        }
        http.newCall(rb.build()).execute().use { resp ->
            val str = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw RuntimeException("${provider.displayName} HTTP ${resp.code}: ${str.take(220)}")
            }
            val root = JSONObject(str)
            return root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
        }
    }

    private fun callAnthropic(apiKey: String, model: String, prompt: String, b64: String): String {
        val contentArr = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "image")
                put("source", JSONObject().apply {
                    put("type", "base64")
                    put("media_type", "image/jpeg")
                    put("data", b64)
                })
            })
            put(JSONObject().put("type", "text").put("text", prompt))
        }
        val body = JSONObject().apply {
            put("model", model)
            put("max_tokens", 350)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", contentArr)
            }))
        }
        val req = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            val str = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw RuntimeException("Anthropic HTTP ${resp.code}: ${str.take(220)}")
            }
            val root = JSONObject(str)
            return root.getJSONArray("content")
                .getJSONObject(0)
                .getString("text")
        }
    }

    private fun extractJsonObject(text: String): JSONObject {
        val cleaned = text.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return JSONObject(cleaned.substring(start, end + 1))
        }
        return JSONObject().put("commentary", cleaned.take(140)).put("action", "wait")
    }
}
