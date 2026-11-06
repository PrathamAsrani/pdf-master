package app.pdfmaster.feature.ask

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** What Sarvam heard: the words and the language they were spoken in. */
internal data class Heard(val transcript: String, val languageCode: String)

/** One earlier question and its answer, for follow-ups like "and what about the rate?". */
internal data class Exchange(val question: String, val answer: String)

/** A failed call, with the HTTP status when there was one (0 = never reached Sarvam). */
internal class SarvamException(val status: Int, message: String) : Exception(message)

/**
 * Sarvam AI over plain HTTPS: speech to text (Saaras), the answer (Sarvam-105B),
 * text to speech (Bulbul). No SDK — three POSTs, nothing else to ship.
 *
 * What is sent: the recorded question, the question's text, and the passages of
 * the open document chosen by [DocumentContext]. No file name, no file.
 */
internal class SarvamClient(private val apiKey: String) {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun transcribe(wav: ByteArray): Heard = withContext(Dispatchers.IO) {
        val boundary = "----pdfmaster" + UUID.randomUUID().toString().replace("-", "")
        val body = ByteArrayOutputStream().apply {
            fun field(name: String, value: String) {
                write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
            }
            field("model", STT_MODEL)
            field("language_code", "unknown")
            write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"question.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
            write(wav)
            write("\r\n--$boundary--\r\n".toByteArray())
        }.toByteArray()
        val reply = post("$BASE/speech-to-text", "multipart/form-data; boundary=$boundary", body)
        Heard(
            transcript = reply["transcript"]?.jsonPrimitive?.contentOrNull.orEmpty().trim(),
            languageCode = reply["language_code"]?.jsonPrimitive?.contentOrNull ?: "en-IN",
        )
    }

    suspend fun answer(
        documentText: String,
        question: String,
        languageCode: String,
        history: List<Exchange>,
    ): String = withContext(Dispatchers.IO) {
        val request = buildJsonObject {
            put("model", LLM_MODEL)
            put("temperature", 0.1)
            put("reasoning_effort", "low")
            put("max_tokens", 1024)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", systemPrompt(languageCode) + "\n\nDOCUMENT:\n" + documentText)
                }
                history.takeLast(MAX_HISTORY).forEach { turn ->
                    addJsonObject { put("role", "user"); put("content", turn.question) }
                    addJsonObject { put("role", "assistant"); put("content", turn.answer) }
                }
                addJsonObject { put("role", "user"); put("content", question) }
            }
        }
        val reply = post("$BASE/v1/chat/completions", "application/json", request.toString().toByteArray())
        val content = reply["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
        // Reasoning belongs in reasoning_content; strip it anyway if a model inlines it.
        content.replace(Regex("(?s)<think>.*?</think>"), "").trim()
    }

    /** Base64-decoded WAV, or null for a language Bulbul cannot speak. */
    suspend fun speak(text: String, languageCode: String): ByteArray? = withContext(Dispatchers.IO) {
        val language = languageCode.takeIf { it in TTS_LANGUAGES } ?: return@withContext null
        val request = buildJsonObject {
            put("text", text.take(TTS_LIMIT))
            put("language_code", language)
            put("model", TTS_MODEL)
        }
        val reply = post("$BASE/text-to-speech", "application/json", request.toString().toByteArray())
        val audio = reply["audios"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull ?: return@withContext null
        android.util.Base64.decode(audio, android.util.Base64.DEFAULT)
    }

    private fun post(url: String, contentType: String, body: ByteArray): JsonObject {
        val connection = try {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 90_000
                setRequestProperty("api-subscription-key", apiKey)
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", contentType)
                setFixedLengthStreamingMode(body.size)
            }
        } catch (e: Exception) {
            throw SarvamException(0, e.message ?: "connection failed")
        }
        try {
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val message = runCatching {
                    json.parseToJsonElement(text).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                throw SarvamException(status, message ?: "HTTP $status")
            }
            return json.parseToJsonElement(text).jsonObject
        } catch (e: SarvamException) {
            throw e
        } catch (e: Exception) {
            throw SarvamException(0, e.message ?: "network error")
        } finally {
            connection.disconnect()
        }
    }

    private fun systemPrompt(languageCode: String) = """
        You are a careful document analyst inside a PDF reader. The user is asking about the document below,
        often an investment, loan or insurance document.
        Rules:
        - Answer ONLY from the document. If it does not say, answer that the document does not mention it. Never guess or use outside knowledge.
        - For yes/no questions start with "Yes", "No" or "Not stated", then explain in one to three short sentences.
        - When asked whether security is given against an investment, look for security, collateral, charge,
          mortgage, pledge, hypothecation, guarantee, escrow, trustee, and "secured"/"unsecured", and say what the
          security is, who holds it and what it covers.
        - Cite the page, e.g. "(page 4)", and quote the key words of the clause.
        - Reply in the language with code $languageCode, in plain sentences with no markdown, lists or symbols —
          the answer may be read aloud. Keep it under 120 words.
    """.trimIndent()

    companion object {
        private const val BASE = "https://api.sarvam.ai"
        const val STT_MODEL = "saaras:v4"
        const val LLM_MODEL = "sarvam-105b"
        const val TTS_MODEL = "bulbul:v3"
        private const val TTS_LIMIT = 2_500
        private const val MAX_HISTORY = 3
        private val TTS_LANGUAGES = setOf(
            "bn-IN", "en-IN", "gu-IN", "hi-IN", "kn-IN", "ml-IN", "mr-IN", "od-IN", "pa-IN", "ta-IN", "te-IN",
        )
    }
}
