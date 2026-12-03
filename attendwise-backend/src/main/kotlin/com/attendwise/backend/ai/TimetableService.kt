package com.attendwise.backend.ai

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import java.util.Base64

/**
 * Reads a photo / PDF of a weekly timetable with Gemini and returns it as structured subjects + sessions.
 * The API key stays on the server (GEMINI_API_KEY env var on Render) and is never shipped in the APK.
 */
@Service
class TimetableService(
    private val objectMapper: ObjectMapper,
    @Value("\${gemini.api-key:}") private val apiKey: String,
    @Value("\${gemini.model:gemini-2.5-flash}") private val model: String,
    @Value("\${gemini.fallback-model:gemini-flash-latest}") private val fallbackModel: String
) {
    private val logger = LoggerFactory.getLogger(TimetableService::class.java)

    private val restClient = RestClient.builder()
        .baseUrl("https://generativelanguage.googleapis.com")
        .requestFactory(SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(15_000)
            setReadTimeout(120_000)
        })
        .build()

    companion object {
        private val ALLOWED_MIME = setOf("image/jpeg", "image/png", "image/webp", "application/pdf")
        private const val MAX_BYTES = 15 * 1024 * 1024
        private val DAYS = listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")
        private val TIME = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

        private const val PROMPT = """
You are reading a student's weekly class timetable (a photo, screenshot or PDF).
Extract every recurring class and return JSON only.

First decide whether the file really is a weekly class timetable / routine.
If it is NOT (e.g. a selfie, notes page, exam schedule with dates only, random document),
or it is too blurry/cropped to read days and times, set "isTimetable" to false,
return "subjects": [] and put a short reason for the student in "message"
(e.g. "This looks like a page of notes, not a timetable."). Never invent classes.

Rules:
- One entry per distinct subject. Merge sessions of the same subject (same course name or code) into that entry.
- Use a clean, human-readable subject name (e.g. "Data Structures" rather than "DS-LEC-A"). If only a code is shown, use the code.
- Include labs/tutorials as their own subject only if the timetable lists them as separate courses; otherwise merge into the parent subject.
- Skip breaks, lunch, free periods, "library", and empty cells.
- day must be one of MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY.
- start and end are 24-hour "HH:mm". Infer AM/PM from context (college classes are normally 07:00-20:00).
- A cell spanning several consecutive periods is ONE session from the first start to the last end.
- If the timetable shows period numbers with a time header row, use those times.
- If it is a timetable but nothing readable is found, return isTimetable true, empty subjects and a message.
"""
    }

    fun parse(request: TimetableParseRequest): TimetableParseResponse {
        if (apiKey.isBlank()) {
            throw IllegalStateException("AI timetable import is not configured on the server (missing GEMINI_API_KEY).")
        }
        val mime = request.mimeType.lowercase().trim()
        require(mime in ALLOWED_MIME) { "Unsupported file type. Upload a JPG, PNG, WEBP image or a PDF." }

        val bytes = try {
            Base64.getDecoder().decode(request.data)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("The uploaded file could not be read.")
        }
        require(bytes.isNotEmpty()) { "The uploaded file is empty." }
        require(bytes.size <= MAX_BYTES) { "File is too large. Please upload a file under 15 MB." }

        val body = mapOf(
            "contents" to listOf(
                mapOf(
                    "role" to "user",
                    "parts" to listOf(
                        mapOf("inline_data" to mapOf("mime_type" to mime, "data" to request.data)),
                        mapOf("text" to PROMPT.trimIndent())
                    )
                )
            ),
            "generationConfig" to mapOf(
                "temperature" to 0.1,
                "responseMimeType" to "application/json",
                "responseSchema" to responseSchema()
            )
        )

        val raw: JsonNode = try {
            callWithRetry(body)
        } catch (e: RestClientResponseException) {
            logger.error("Gemini call failed: {} {}", e.statusCode, e.responseBodyAsString.take(500))
            val code = e.statusCode.value()
            // Gemini's own reason (e.g. "API key not valid") - it never echoes the key itself
            val reason = try {
                objectMapper.readTree(e.responseBodyAsString).path("error").path("message").asText("")
            } catch (parseError: Exception) {
                ""
            }.take(160).ifBlank { "check GEMINI_API_KEY" }
            throw IllegalStateException(
                when (code) {
                    429, 500, 503 -> "AI service is busy right now. Please try again in a minute."
                    400, 401, 403 -> "AI is misconfigured on the server (Gemini $code: $reason)"
                    404 -> "AI model '$model' is not available (Gemini 404: set GEMINI_MODEL on the server)."
                    else -> "AI service could not read the timetable (Gemini $code). Please try again."
                }
            )
        }

        val text = raw.path("candidates").path(0).path("content").path("parts")
            .firstOrNull { it.has("text") }?.path("text")?.asText()
        if (text.isNullOrBlank()) {
            val reason = raw.path("promptFeedback").path("blockReason").asText("")
            logger.warn("Gemini returned no text. blockReason={}", reason)
            return TimetableParseResponse(
                isTimetable = false,
                message = "Couldn't read a timetable from that file. Try a clear, straight photo of the full grid."
            )
        }

        val parsed = try {
            objectMapper.readValue(text, TimetableParseResponse::class.java)
        } catch (e: Exception) {
            logger.warn("Unparseable Gemini output: {}", text.take(500))
            throw IllegalStateException("AI returned an unreadable result. Please try again.")
        }
        val clean = sanitize(parsed)
        return when {
            !clean.isTimetable -> clean.copy(
                subjects = emptyList(),
                message = clean.message?.takeIf { it.isNotBlank() }
                    ?: "This doesn't look like a class timetable. Upload a photo or PDF of your weekly timetable."
            )
            clean.subjects.isEmpty() -> clean.copy(
                message = clean.message?.takeIf { it.isNotBlank() }
                    ?: "No classes with clear days and times were found. Try a sharper photo of the full timetable."
            )
            else -> clean
        }
    }

    /**
     * Gemini models are sometimes overloaded (500/503). Retry the configured model once,
     * then try the fallback model before giving up.
     */
    private fun callWithRetry(body: Any): JsonNode {
        val models = listOf(model, model, fallbackModel)
        var last: RestClientResponseException? = null
        for ((attempt, m) in models.withIndex()) {
            try {
                return restClient.post()
                    .uri("/v1beta/models/{model}:generateContent", m)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode::class.java)
                    ?: throw IllegalStateException("Empty response from AI service.")
            } catch (e: RestClientResponseException) {
                val code = e.statusCode.value()
                if (code != 500 && code != 503) throw e
                logger.warn("Gemini {} overloaded ({}), attempt {}", m, code, attempt + 1)
                last = e
                Thread.sleep(1500L * (attempt + 1))
            }
        }
        throw last!!
    }

    /** Drop anything malformed and de-duplicate, so the app only ever receives valid sessions. */
    private fun sanitize(input: TimetableParseResponse): TimetableParseResponse {
        val merged = linkedMapOf<String, Pair<String, MutableSet<ParsedSession>>>()
        for (subject in input.subjects) {
            val name = subject.name.trim().take(60)
            if (name.isEmpty()) continue
            val bucket = merged.getOrPut(name.lowercase()) { name to linkedSetOf() }.second
            for (s in subject.sessions) {
                val day = s.day.trim().uppercase()
                val start = normalizeTime(s.start) ?: continue
                val end = normalizeTime(s.end) ?: continue
                if (day !in DAYS || start == end) continue
                bucket += ParsedSession(day, start, end)
            }
        }
        return TimetableParseResponse(
            isTimetable = input.isTimetable,
            message = input.message?.trim()?.take(200),
            subjects = merged.values
                .filter { it.second.isNotEmpty() }
                .map { (name, sessions) ->
                    ParsedSubject(name, sessions.sortedWith(compareBy({ DAYS.indexOf(it.day) }, { it.start })))
                }
        )
    }

    private fun normalizeTime(value: String): String? {
        val v = value.trim()
        val parts = v.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val out = "%02d:%02d".format(h, m)
        return if (TIME.matches(out)) out else null
    }

    private fun responseSchema() = mapOf(
        "type" to "OBJECT",
        "properties" to mapOf(
            "isTimetable" to mapOf("type" to "BOOLEAN"),
            "message" to mapOf("type" to "STRING", "description" to "Short reason shown to the student when nothing usable was found"),
            "subjects" to mapOf(
                "type" to "ARRAY",
                "items" to mapOf(
                    "type" to "OBJECT",
                    "properties" to mapOf(
                        "name" to mapOf("type" to "STRING"),
                        "sessions" to mapOf(
                            "type" to "ARRAY",
                            "items" to mapOf(
                                "type" to "OBJECT",
                                "properties" to mapOf(
                                    "day" to mapOf("type" to "STRING", "description" to "MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY or SUNDAY"),
                                    "start" to mapOf("type" to "STRING", "description" to "24h HH:mm"),
                                    "end" to mapOf("type" to "STRING", "description" to "24h HH:mm")
                                ),
                                "required" to listOf("day", "start", "end")
                            )
                        )
                    ),
                    "required" to listOf("name", "sessions")
                )
            )
        ),
        "required" to listOf("isTimetable", "subjects")
    )
}
