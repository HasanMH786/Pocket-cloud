package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class GroundedMovieMetadata(
    val title: String,
    val year: String,
    val genres: String,
    val rating: String,
    val synopsis: String,
    val posterUrl: String,
    val backdropUrl: String,
    val groundingSources: List<String>
)

class GeminiMediaAndDiagnosticsService {

    // Grounded movie metadata lookup: gemini-4-hydrogen (LOW thinking) + Google Search tool,
    // with automatic failover to gemini-3.5-flash-lite (MINIMAL thinking).
    private val primarySearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            },
            tools = listOf(Tool.googleSearch()),
            systemInstruction = content {
                text(
                    "You are a media metadata indexer. Use Google Search to find accurate movie details " +
                        "for the given title/year. Respond ONLY with a raw JSON object (no markdown fences) " +
                        "containing keys: title, year, genres, rating, synopsis, posterUrl, backdropUrl."
                )
            }
        )
    }

    private val fallbackSearchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            },
            tools = listOf(Tool.googleSearch()),
            systemInstruction = content {
                text(
                    "You are a media metadata indexer. Use Google Search to find accurate movie details " +
                        "for the given title/year. Respond ONLY with a raw JSON object (no markdown fences) " +
                        "containing keys: title, year, genres, rating, synopsis, posterUrl, backdropUrl."
                )
            }
        )
    }

    // Complex network, relay & library diagnostics: gemini-4-carbon with ThinkingLevel.HIGH (NO maxOutputTokens)
    private val deepThinkingArchitectModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-carbon",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.HIGH
                }
            },
            systemInstruction = content {
                text(
                    "You are PocketCloud's Principal Systems & Network Architect. Analyze LAN, mDNS, " +
                        "Wi-Fi Direct, Nearby Connections, WebSocket relay tunnels, thermal throttling, " +
                        "and media library organization problems clearly and concisely with actionable steps."
                )
            }
        )
    }

    suspend fun lookupMovieWithSearchGrounding(title: String, yearHint: String): GroundedMovieMetadata? {
        val prompt = buildString {
            append("Find official movie metadata for: \"$title\"")
            if (yearHint.isNotBlank()) append(" ($yearHint)")
            append(". Return JSON with title, year, genres (comma-separated), rating (e.g. 8.4), concise 2-sentence synopsis, and posterUrl/backdropUrl if known (or empty string).")
        }
        return try {
            val response = runWithFallback(primarySearchModel, fallbackSearchModel) { model ->
                model.generateContent(prompt)
            }
            val raw = response.text?.trim().orEmpty()
            val cleaned = raw
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            if (cleaned.isBlank()) return null

            val jsonStart = cleaned.indexOf('{')
            val jsonEnd = cleaned.lastIndexOf('}')
            if (jsonStart < 0 || jsonEnd <= jsonStart) return null
            val json = JSONObject(cleaned.substring(jsonStart, jsonEnd + 1))

            val sources = mutableListOf<String>()
            response.candidates.firstOrNull()?.groundingMetadata?.let { gm ->
                gm.groundingChunks.forEach { chunk ->
                    chunk.web?.let { web ->
                        val label = web.title ?: web.uri
                        if (!label.isNullOrBlank()) sources.add(label)
                    }
                }
            }

            GroundedMovieMetadata(
                title = json.optString("title", title).ifBlank { title },
                year = json.optString("year", yearHint),
                genres = json.optString("genres", "Cinema").ifBlank { "Cinema" },
                rating = json.optString("rating", "7.5").ifBlank { "7.5" },
                synopsis = json.optString("synopsis", "Indexed via Google Search Grounding."),
                posterUrl = json.optString("posterUrl", ""),
                backdropUrl = json.optString("backdropUrl", ""),
                groundingSources = sources.distinct().take(4)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Search Grounding movie lookup failed", e)
            null
        }
    }

    fun streamDeepArchitectureDiagnostic(query: String): Flow<String> = flow {
        val acc = StringBuilder()
        deepThinkingArchitectModel.generateContentStream(query).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                acc.append(delta)
                emit(acc.toString())
            }
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; falling back to gemini-3.5-flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    companion object {
        private const val TAG = "GeminiService"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
        private val TRANSIENT_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_PHRASES = listOf(
            "unavailable", "overloaded", "high demand",
            "resource exhausted", "resource_exhausted",
            "quota", "rate limit", "too many requests", "deadline exceeded"
        )
    }
}
