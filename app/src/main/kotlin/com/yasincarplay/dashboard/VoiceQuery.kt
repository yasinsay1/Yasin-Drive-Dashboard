package com.yasincarplay.dashboard

import java.util.Locale

enum class VoiceKind { ANYTHING, FAVORITES, PODCAST, RADIO }

data class VoiceQuery(val kind: VoiceKind, val term: String)

private val fillers = setOf("radyo", "radyosu", "radyosunu", "radio", "podcast", "podcasti", "podcastini", "çal", "oynat", "aç", "dinle")

/** Splits a spoken request such as "Power radyosunu aç" into what to play and the name to look for. */
fun parseVoiceQuery(raw: String): VoiceQuery {
    val words = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    // Turkish casing: "I" lowers to "ı", so compare both ways.
    val lower = words.map { it.lowercase(Locale.forLanguageTag("tr")).replace('ı', 'i') }
    val plain = fillers.map { it.replace('ı', 'i') }.toSet()
    val term = words.filterIndexed { i, _ -> lower[i] !in plain && !lower[i].startsWith("favori") }.joinToString(" ")
    val kind = when {
        lower.any { it.startsWith("favori") } -> VoiceKind.FAVORITES
        lower.any { it.startsWith("podcast") } -> VoiceKind.PODCAST
        term.isEmpty() -> VoiceKind.ANYTHING
        else -> VoiceKind.RADIO
    }
    return VoiceQuery(kind, term)
}
