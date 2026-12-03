package com.ankit.attendwise.data.remote.dto

import androidx.annotation.Keep

@Keep
data class TimetableParseRequest(
    val mimeType: String,
    val data: String
)

@Keep
data class ParsedSessionDto(
    val day: String,
    val start: String,
    val end: String
)

@Keep
data class ParsedSubjectDto(
    val name: String,
    val sessions: List<ParsedSessionDto>
)

@Keep
data class TimetableParseResponse(
    val subjects: List<ParsedSubjectDto>?,
    val isTimetable: Boolean? = true,
    val message: String? = null
)
