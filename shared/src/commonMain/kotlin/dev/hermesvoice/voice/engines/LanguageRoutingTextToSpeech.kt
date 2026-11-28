package dev.hermesvoice.voice.engines

import dev.hermesvoice.voice.PrefetchingTextToSpeech
import dev.hermesvoice.voice.SpokenLanguage
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.VoiceLanguages
import dev.hermesvoice.voice.detectLanguage
import dev.hermesvoice.voice.isLatinLanguage
import dev.hermesvoice.voice.languageCodeOf
import dev.hermesvoice.voice.voiceCanRead

/**
 * Sends each sentence to a voice that can pronounce it.
 *
 * The chosen voice (say an English neural voice) speaks whatever it can.
 * A sentence in a language it cannot read goes to the fallback voice (the
 * phone's own text-to-speech, which usually has many languages installed),
 * with the language set to match the sentence rather than the app setting.
 */
class LanguageRoutingTextToSpeech(
    val primary: TextToSpeech,
    fallback: TextToSpeech? = null,
) : TextToSpeech, PrefetchingTextToSpeech, VoiceLanguages {
    val fallback: TextToSpeech? = if (primary === fallback) null else fallback

    override val id: String get() = primary.id

    override val label: String get() = primary.label

    /**
     * Everything either voice can read; empty (unknown) when either voice
     * does not say what it can read.
     */
    override val languages: Set<String>
        get() {
            val first = languagesOf(primary) ?: return emptySet()
            val other = fallback ?: return first
            val second = languagesOf(other) ?: return emptySet()
            return first + second
        }

    override suspend fun prepare(): Boolean = primary.prepare()

    /** The voice for [language]. */
    private fun engineFor(language: SpokenLanguage?): TextToSpeech {
        val other = fallback
        if (language == null || other == null) return primary
        if (voiceCanRead(language, languagesOf(primary) ?: emptySet())) return primary
        return if (voiceCanRead(language, languagesOf(other) ?: emptySet())) other else primary
    }

    override suspend fun speak(text: String, locale: String?) {
        val language = detectLanguage(text, latinFallback = latinFallback(locale))
        engineFor(language).speak(text, localeFor(language, locale))
    }

    override val lookAhead: Int
        get() = (primary as? PrefetchingTextToSpeech)?.lookAhead ?: 1

    override fun prefetch(text: String) {
        val engine = engineFor(detectLanguage(text))
        (engine as? PrefetchingTextToSpeech)?.prefetch(text)
    }

    override suspend fun stop() {
        primary.stop()
        fallback?.stop()
    }

    override suspend fun dispose() {
        primary.dispose()
        fallback?.dispose()
    }

    private companion object {
        fun languagesOf(engine: TextToSpeech): Set<String>? {
            if (engine !is VoiceLanguages) return null
            val languages = engine.languages
            return languages.ifEmpty { null }
        }

        fun latinFallback(locale: String?): String {
            val code = languageCodeOf(locale)
            return if (code != null && isLatinLanguage(code)) code else "en"
        }

        /**
         * The app's spoken language is kept unless the sentence is plainly in
         * another one (a different script), in which case the sentence wins.
         */
        fun localeFor(language: SpokenLanguage?, locale: String?): String? {
            if (language == null) return locale
            val chosen = languageCodeOf(locale)
            if (chosen == language.code) return locale
            val textLatin = isLatinLanguage(language.code)
            if (textLatin && (chosen == null || isLatinLanguage(chosen))) return locale
            return language.code
        }
    }
}
