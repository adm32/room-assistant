package com.example.ava.esphome.voiceassistant

private val SENTENCE_END = Regex("[.!;\\n]+")
private val NOT_LETTERS = Regex("[^\\p{L}\\p{N}']+")

private val OKAY = setOf(
    "ok", "oké", "okay", "rendben", "kész", "megvan", "persze", "done", "sure", "alright"
)

/** Words that say a device was switched or changed, in Hungarian or English. */
private val DONE = Regex(
    "(be|ki|fel|le|át|vissza)kapcsol(va|tam|tuk|om|juk)" +
            "|(be|át|vissza)állít(va|ottam|ottuk|om)|állít(va|ottam|ottuk)" +
            "|(le|el)?némít(va|ottam|om)|feloldva" +
            "|(fel|le)(hangosít|halkít)(va|ottam|om)" +
            "|(le|el)?(sötétít|világosít)(ve|va|ettem|ottam)" +
            "|(meg|le|el)(állít|indít)(va|ottam|om)" +
            "|(el|le)olt(va|ottam|om)|szüneteltet(ve|tem|em)|folytat(va|tam|om)|lejátszása?" +
            "|turned|turning|switched|switching|set|dimmed|brightened|changed|muted|unmuted" +
            "|paused|resumed|stopped|started|activated|playing"
)

/** Words of replies with something to hear: answers, problems, and what could be misheard. */
private val WORTH_SAYING = Regex(
    "igen|nem|nincs|nincsen|van|vannak|volt|már|de|sajnos|sajnálom|hiba|csak" +
            "|yes|no|not|is|are|was|were|already|but|sorry|error|only|unable|can't|couldn't" +
            "|időzítő\\p{L}*|ébreszt\\p{L}*|emlékeztet\\p{L}*|perc\\p{L}*|másodperc\\p{L}*|óra\\p{L}*" +
            "|timers?|alarms?|reminders?|minutes?|seconds?|hours?"
)

/** How a question starts. "Can you" and "would you" are left out, those ask for something. */
private val QUESTION = setOf(
    "mi", "mit", "milyen", "mennyi", "mennyire", "mikor", "hol", "hány", "hogy", "hogyan", "miért",
    "melyik", "van", "what", "what's", "which", "when", "where", "who", "why", "how", "is", "are",
    "did", "does"
)

/**
 * Whether [reply] only says that a command was carried out, like "Felkapcsoltam a lámpát", so
 * nothing is missed if it isn't spoken. Anything unknown counts as worth saying.
 * @param request What the user said, if known.
 */
fun isConfirmation(reply: String, request: String = ""): Boolean {
    // The request can begin with the wake word, which may have been misheard as two words
    if ('?' in reply || words(request).take(3).any { it in QUESTION }) return false
    val sentences = reply.split(SENTENCE_END).map { words(it) }.filter { it.isNotEmpty() }
    return sentences.isNotEmpty() && sentences.all { sentence ->
        sentence.none { WORTH_SAYING.matches(it) } &&
                (sentence.all { it in OKAY } || sentence.any { DONE.matches(it) })
    }
}

private fun words(text: String) =
    text.lowercase().replace('’', '\'').split(NOT_LETTERS).filter { it.isNotEmpty() }

/** What Home Assistant says if the service that answers has a problem, often with technical details. */
private val ERROR_REPORT = Regex(
    "Google Generative AI|\\b[45]\\d\\d [A-Z]+(_[A-Z]+)*\\b|\\{\\s*['\"](error|code)['\"]"
)

/** Whether [reply] is a technical error message, which nobody wants to hear read aloud. */
fun isErrorReport(reply: String) = ERROR_REPORT.containsMatchIn(reply)
