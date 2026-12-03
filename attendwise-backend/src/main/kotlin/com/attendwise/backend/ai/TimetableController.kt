package com.attendwise.backend.ai

import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.util.concurrent.ConcurrentHashMap

@RestController
@RequestMapping("/api/ai")
class TimetableController(
    private val timetableService: TimetableService
) {
    // Simple per-user throttle so one account can't burn through the Gemini quota.
    private val lastCall = ConcurrentHashMap<String, Long>()

    @PostMapping("/timetable")
    fun parseTimetable(
        @AuthenticationPrincipal userId: String,
        @Valid @RequestBody request: TimetableParseRequest
    ): ResponseEntity<Any> {
        val now = System.currentTimeMillis()
        val previous = lastCall[userId]
        if (previous != null && now - previous < 10_000) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(mapOf("error" to "Please wait a few seconds before trying again."))
        }
        lastCall[userId] = now

        return try {
            ResponseEntity.ok(timetableService.parse(request))
        } catch (e: IllegalStateException) {
            ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(mapOf("error" to (e.message ?: "AI unavailable")))
        }
    }
}
