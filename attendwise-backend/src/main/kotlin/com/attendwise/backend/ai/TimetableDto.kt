package com.attendwise.backend.ai

import jakarta.validation.constraints.NotBlank

data class TimetableParseRequest(
    @field:NotBlank val mimeType: String,
    @field:NotBlank val data: String // base64 of the uploaded image / PDF
)

data class ParsedSession(
    val day: String,   // MONDAY..SUNDAY
    val start: String, // HH:mm, 24h
    val end: String    // HH:mm, 24h
)

data class ParsedSubject(
    val name: String,
    val sessions: List<ParsedSession>
)

data class TimetableParseResponse(
    val subjects: List<ParsedSubject> = emptyList(),
    /** false when the upload is not a class timetable (selfie, notes, blurry/cropped photo...) */
    val isTimetable: Boolean = true,
    /** Human-readable explanation when nothing usable was found */
    val message: String? = null
)
