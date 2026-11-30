package io.github.mazilin.nautile.domain.ai

import java.time.LocalDate
import java.time.LocalTime

data class AiScheduleDraft(
    val title: String? = null,
    val date: LocalDate? = null,
    val hour: Int? = null,
    val minute: Int = 0,
    val afternoon: Boolean? = null,
    val needsPeriod: Boolean = false,
    val durationMinutes: Int? = null,
    val endTime: LocalTime? = null,
)
