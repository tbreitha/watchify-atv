package org.jellyfin.androidtv.tt

import java.text.Normalizer

/**
 * Tuner-Tags: Sendernamen für Sprachbefehle vergleichen (Alexa-Skill; gleiche Logik wie in der Android-Auto-App) („ZDF neo“ ↔ „ZDFneo HD“, „Kanal 5“ ↔ Nummer 5).
 */
object TtVoice {
    class Candidate(val label: String, val name: String, val number: String?, val value: Any) {
        // einmal aufbereitet (die Liste wird für viele Anfragen wiederverwendet)
        internal val normName by lazy { normalize(name) }
        internal val normLabel by lazy { normalize(label) }
        internal val nameWords by lazy { words(name) }
        internal val plainName by lazy { nameWords.filter { it !in FILLER && it !in QUALITY }.joinToString("") }
    }

    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    // Füllwörter, die Assistant im Suchbegriff mitliefern kann
    private val FILLER = setOf(
        "spiele", "spiel", "starte", "start", "zeige", "zeig", "schalte", "schalt", "auf", "um", "ein", "an",
        "den", "die", "das", "der", "sender", "kanal", "programm", "live", "fernsehen", "bitte", "jellyfin", "aa", "moviefy", "watchify", "fernseher", "zu", "mal",
        "play", "channel", "on",
    )
    private val QUALITY = setOf("hd", "sd", "fhd", "uhd", "4k", "hevc", "h265", "de", "ger", "deutsch")

    private val NUMBER_WORDS = mapOf(
        "eins" to "1", "zwei" to "2", "drei" to "3", "vier" to "4", "fünf" to "5", "sechs" to "6", "sieben" to "7",
        "acht" to "8", "neun" to "9", "zehn" to "10", "elf" to "11", "zwölf" to "12",
    )

    private fun words(text: String): List<String> {
        val plain = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFC)
            .replace("+", " plus ")
            .replace(NON_WORD, " ")
        return plain.split(' ').filter { it.isNotBlank() }
    }

    /** Suchbegriff für die Server-Suche (Wörter ohne Füllwörter, mit Leerzeichen). */
    fun searchText(text: String): String {
        val w = words(text)
        return w.filter { it !in FILLER }.ifEmpty { w }.joinToString(" ")
    }

    /** Vergleichsform: klein, ohne Satzzeichen, Leerzeichen und Qualitätskennungen (HD, SD …). */
    /** [query] (ohne Leerzeichen) entspricht einer Folge ganzer Wörter im Namen. */
    private fun wholeWords(nameWords: List<String>, query: String): Boolean {
        val w = nameWords.filter { it !in QUALITY }
        for (from in w.indices) {
            val sb = StringBuilder()
            for (i in from until w.size) {
                sb.append(w[i])
                if (sb.length > query.length) break
                if (sb.length == query.length) {
                    if (sb.toString() == query) return true
                    break
                }
            }
        }
        return false
    }

    fun normalize(text: String): String = words(text).filter { it !in QUALITY }.joinToString("")

    /** Suchbegriffe ohne Füllwörter – einmal mit Zahlwörtern als Ziffern („Sat eins“ = „sat1“), einmal wörtlich („RTL zwei“). */
    fun queries(text: String): List<String> {
        val raw = words(text)
        fun build(w: List<String>): String = w.filter { it !in FILLER }.ifEmpty { w }.filter { it !in QUALITY }.joinToString("")
        return listOf(build(raw.map { NUMBER_WORDS[it] ?: it }), build(raw)).distinct()
    }

    fun score(query: String, c: Candidate): Int {
        if (query.isEmpty()) return 0
        if (c.number != null && query == c.number) return 95
        val name = c.normName
        if (name.isEmpty()) return 0
        return when {
            name == query -> 100
            c.plainName == query -> 90
            c.normLabel == query -> 98
            name.startsWith(query) -> 80 - (name.length - query.length).coerceAtMost(20)
            query.startsWith(name) && name.length >= 3 -> 70 - (query.length - name.length).coerceAtMost(20)
            // ganze Wörter im längeren Namen („South Park“ in „Comedy Central South Park“)
            query.length >= 4 && wholeWords(c.nameWords, query) -> 72
            query.length >= 3 && name.contains(query) -> 55
            name.length >= 3 && query.contains(name) -> 50
            else -> 0
        }
    }

    /** Bester Treffer (bei Gleichstand der frühere in [candidates]); null = nichts Passendes. */
    fun best(text: String, candidates: List<Candidate>, minScore: Int = 1): Candidate? {
        val qs = queries(text)
        var best: Candidate? = null
        var bestScore = minScore - 1
        for (c in candidates) {
            val s = qs.maxOf { score(it, c) }
            if (s > bestScore) {
                best = c
                bestScore = s
            }
        }
        return best
    }
}
