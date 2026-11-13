package dev.hermesvoice.voice

/*
 * Working out which language a piece of text is in, so a voice is never
 * handed words it cannot pronounce, and whether a reply was written to be
 * read rather than heard.
 *
 * Pure Kotlin. Markup is stripped by `speakable` in SentenceSplitter.kt.
 */

private val writtenForReading = Regex(
    "```|https?://|^[ \\t]*\\|.*\\|[ \\t]*$|^[ \\t]*#{1,6}[ \\t]|^[ \\t]*[-*+][ \\t]+$NON_WS" +
        "|^[ \\t]*[0-9]+[.)][ \\t]+$NON_WS",
    RegexOption.MULTILINE,
)

/**
 * True when [text] would be read badly as written: it has code, a table,
 * links, lists or headings, or it is long enough that a listener would
 * rather have the gist.
 */
fun looksWrittenForReading(text: String, longerThan: Int = 700): Boolean {
    if (text.length > longerThan) return true
    return writtenForReading.containsMatchIn(text)
}

/**
 * A language as a voice sees it: the two-letter code, and its English name
 * for prompts and for telling the user what happened.
 */
class SpokenLanguage(val code: String, val name: String) {
    override fun equals(other: Any?): Boolean = other is SpokenLanguage && other.code == code

    override fun hashCode(): Int = code.hashCode()

    override fun toString(): String = "SpokenLanguage($code)"
}

private val languageNames = mapOf(
    "en" to "English",
    "bn" to "Bangla",
    "hi" to "Hindi",
    "ur" to "Urdu",
    "ar" to "Arabic",
    "fa" to "Persian",
    "ru" to "Russian",
    "uk" to "Ukrainian",
    "el" to "Greek",
    "he" to "Hebrew",
    "th" to "Thai",
    "ta" to "Tamil",
    "te" to "Telugu",
    "gu" to "Gujarati",
    "pa" to "Punjabi",
    "ml" to "Malayalam",
    "kn" to "Kannada",
    "zh" to "Chinese",
    "ja" to "Japanese",
    "ko" to "Korean",
    "es" to "Spanish",
    "fr" to "French",
    "de" to "German",
    "it" to "Italian",
    "pt" to "Portuguese",
    "nl" to "Dutch",
    "tr" to "Turkish",
    "id" to "Indonesian",
    "vi" to "Vietnamese",
    "pl" to "Polish",
)

/** The two-letter code of a BCP-47 tag (`en-US` -> `en`), or null. */
fun languageCodeOf(tag: String?): String? {
    val code = tag?.split('-', '_')?.first()?.trim()?.lowercase()
    return if (code == null || code.isEmpty()) null else code
}

fun spokenLanguage(code: String): SpokenLanguage =
    SpokenLanguage(code, languageNames[code] ?: code.uppercase())

private class ScriptRange(val from: Int, val to: Int, val code: String)

/**
 * Unicode blocks that identify a language well enough to choose a voice.
 * The first entry of a shared script (Arabic, Cyrillic, Devanagari, Han) is
 * the language assumed when nothing else is known.
 */
private val scripts = listOf(
    ScriptRange(0x0980, 0x09FF, "bn"),
    ScriptRange(0x0900, 0x097F, "hi"),
    ScriptRange(0x0600, 0x06FF, "ar"),
    ScriptRange(0x0750, 0x077F, "ar"),
    ScriptRange(0x0400, 0x04FF, "ru"),
    ScriptRange(0x0370, 0x03FF, "el"),
    ScriptRange(0x0590, 0x05FF, "he"),
    ScriptRange(0x0E00, 0x0E7F, "th"),
    ScriptRange(0x0B80, 0x0BFF, "ta"),
    ScriptRange(0x0C00, 0x0C7F, "te"),
    ScriptRange(0x0A80, 0x0AFF, "gu"),
    ScriptRange(0x0A00, 0x0A7F, "pa"),
    ScriptRange(0x0D00, 0x0D7F, "ml"),
    ScriptRange(0x0C80, 0x0CFF, "kn"),
    ScriptRange(0x3040, 0x30FF, "ja"),
    ScriptRange(0xAC00, 0xD7AF, "ko"),
    ScriptRange(0x1100, 0x11FF, "ko"),
    ScriptRange(0x4E00, 0x9FFF, "zh"),
    ScriptRange(0x3400, 0x4DBF, "zh"),
)

/**
 * Languages that are written with the same letters as [code], so a voice
 * for one of them will at least attempt the others.
 */
private val sameScript = listOf(
    setOf("ar", "ur", "fa"),
    setOf("ru", "uk"),
    setOf("hi"),
)

/**
 * The language [text] is written in, judged by its letters, or null when it
 * has none (numbers, punctuation).
 *
 * Latin-script languages cannot be told apart this way; they are reported as
 * [latinFallback] (the user's spoken language when it is a Latin one,
 * otherwise English). That is deliberate: a Latin voice reading French is
 * accented, a Latin voice reading Bangla is silence or noise, and only the
 * second needs handling.
 */
fun detectLanguage(text: String, latinFallback: String = "en"): SpokenLanguage? {
    val counts = LinkedHashMap<String, Int>()
    var latin = 0
    var i = 0
    while (i < text.length) {
        var rune = text[i].code
        i++
        if (rune in 0xD800..0xDBFF && i < text.length) {
            val low = text[i].code
            if (low in 0xDC00..0xDFFF) {
                rune = 0x10000 + ((rune - 0xD800) shl 10) + (low - 0xDC00)
                i++
            }
        }
        if ((rune in 0x41..0x5A) || (rune in 0x61..0x7A) || (rune in 0xC0..0x24F)) {
            latin++
            continue
        }
        if (rune < 0x370) continue
        for (script in scripts) {
            if (rune >= script.from && rune <= script.to) {
                counts[script.code] = (counts[script.code] ?: 0) + 1
                break
            }
        }
    }
    // Japanese text is mostly Han characters with some kana; kana settles it.
    if ((counts["ja"] ?: 0) > 0 && counts.containsKey("zh")) {
        val han = counts.remove("zh")!!
        counts["ja"] = counts["ja"]!! + han
    }
    if (latin == 0 && counts.isEmpty()) return null
    var top: String? = null
    var topCount = 0
    for ((code, n) in counts) {
        if (n > topCount) {
            top = code
            topCount = n
        }
    }
    // A few Latin words (names, units) inside another script do not make the
    // text Latin; a quoted foreign word inside Latin text does not make it
    // foreign.
    val foreign = top != null && topCount * 2 >= latin
    return spokenLanguage(if (foreign) top!! else latinFallback)
}

/**
 * True for languages written with Latin letters (everything this file has
 * no other script for).
 */
fun isLatinLanguage(code: String): Boolean =
    scripts.none { it.code == code } && sameScript.none { code in it }

/**
 * Whether a voice that speaks [voiceLanguages] can read text in [language].
 * An empty [voiceLanguages] means "unknown": assume it can.
 */
fun voiceCanRead(language: SpokenLanguage, voiceLanguages: Set<String>): Boolean {
    if (voiceLanguages.isEmpty() || language.code in voiceLanguages) return true
    // Any Latin-script voice will attempt any Latin-script language.
    if (isLatinLanguage(language.code)) {
        return voiceLanguages.any { isLatinLanguage(it) }
    }
    for (group in sameScript) {
        if (language.code in group) {
            return voiceLanguages.any { it in group }
        }
    }
    return false
}
