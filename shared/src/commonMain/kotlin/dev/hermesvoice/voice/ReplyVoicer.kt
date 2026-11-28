package dev.hermesvoice.voice

import dev.hermesvoice.voice.companion.CompanionModel
import dev.hermesvoice.voice.companion.CompanionRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.timeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/*
 * Decides what is actually said for a Hermes reply.
 *
 * Hermes writes for a screen: Markdown, code, links, long lists, and in
 * whatever language the conversation is in. A voice needs short plain
 * sentences in a language it can pronounce. This file closes that gap:
 *
 * - SpokenScriptBuilder turns reply text into speakable sentences without
 *   a model: code and tables become a one-line mention, markup is stripped,
 *   and sentences the voice cannot pronounce are held back and reported.
 * - ReplyVoicer uses the on-device CompanionModel, when there is one, to
 *   write a proper spoken script once Hermes has finished (and to translate
 *   it when the voice cannot read the reply's language), and to word the
 *   short updates spoken while Hermes is still working.
 *
 * Pure Kotlin, so it is unit-tested with a fake model.
 */

/** What the voice in use can do, read when it is needed. */
data class VoiceProfile(
    /**
     * Two-letter codes the voice can pronounce. Empty means unknown, which is
     * treated as "anything".
     */
    val languages: Set<String> = emptySet(),
    /** The user's spoken language (BCP-47), or null for auto. */
    val preferred: String? = null,
)

/**
 * Replaces things that only make sense on a screen (fenced code, tables)
 * with a one-line mention, as text streams in.
 */
private class ScreenOnlyFilter {
    private var inFence = false
    private var lineStart = true
    private var inTableRow = false
    private var ticks = 0
    private var saidCode = false
    private var saidTable = false

    fun process(delta: String): String {
        val out = StringBuilder()
        for (c in delta) {
            if (c == '`') {
                ticks++
                continue
            }
            if (ticks > 0) resolveTicks(out)
            if (inFence) continue
            if (inTableRow) {
                if (c == '\n') {
                    inTableRow = false
                    lineStart = true
                    out.append('\n')
                }
                continue
            }
            if (lineStart && c == '|') {
                inTableRow = true
                if (!saidTable) {
                    saidTable = true
                    out.append("$TABLE_NOTICE\n")
                }
                continue
            }
            if (c == '\n') {
                lineStart = true
            } else if (c != ' ' && c != '\t') {
                lineStart = false
            }
            out.append(c)
        }
        return out.toString()
    }

    /** The reply ended; backticks still held back are settled. */
    fun flush(): String {
        val out = StringBuilder()
        if (ticks > 0) resolveTicks(out)
        return out.toString()
    }

    private fun resolveTicks(out: StringBuilder) {
        val fence = ticks >= 3
        ticks = 0
        if (!fence) return // Inline code: the marks go, the words stay.
        inFence = !inFence
        if (inFence && !saidCode) {
            saidCode = true
            out.append("\n$CODE_NOTICE\n")
        } else if (!inFence) {
            out.append('\n')
            lineStart = true
        }
    }

    private companion object {
        const val CODE_NOTICE = "There is a code sample on the screen."
        const val TABLE_NOTICE = "There is a table on the screen."
    }
}

/** Builds the sentences to speak from reply text that arrives in pieces. */
class SpokenScriptBuilder(
    private val voiceLanguages: () -> Set<String> = { emptySet() },
    /** What Latin-script text is assumed to be (see [detectLanguage]). */
    val latinFallback: String = "en",
) {
    private val filter = ScreenOnlyFilter()
    private val splitter = SentenceSplitter()

    /**
     * The language of the first sentence that was held back because the
     * voice cannot read it, or null when everything was speakable.
     */
    var unread: SpokenLanguage? = null
        private set

    /** How many sentences were let through. */
    var spoken: Int = 0
        private set

    fun add(delta: String): List<String> = check(splitter.add(filter.process(delta)))

    fun flush(): List<String> {
        val fromFilter = splitter.add(filter.flush())
        return check(fromFilter + splitter.flush())
    }

    /**
     * One sentence telling the user that something was not read out, or null
     * when everything was. Null too when the voice could not read the notice.
     */
    fun notice(): String? {
        val language = unread ?: return null
        if (!voiceCanRead(spokenLanguage("en"), voiceLanguages())) return null
        return if (spoken == 0) {
            "The reply is in ${language.name}, which this voice cannot read. " +
                "It is on the screen."
        } else {
            "Part of the reply is in ${language.name}, which this voice cannot " +
                "read. It is on the screen."
        }
    }

    private fun check(sentences: List<String>): List<String> {
        if (sentences.isEmpty()) return sentences
        val voice = voiceLanguages()
        val out = ArrayList<String>()
        for (sentence in sentences) {
            val language = detectLanguage(sentence, latinFallback = latinFallback)
            if (language != null && !voiceCanRead(language, voice)) {
                if (unread == null) unread = language
                continue
            }
            spoken++
            out.add(sentence)
        }
        return out
    }
}

/** What the agent has been doing, for wording a progress update. */
data class ProgressContext(
    val userText: String,
    /** Tool steps so far, oldest first. */
    val steps: List<String> = emptyList(),
    /** The tail of the agent's reasoning, when the server streams it. */
    val reasoning: String = "",
    val elapsed: Duration = Duration.ZERO,
    /** The last update spoken, so the next one says something new. */
    val previousLine: String = "",
) {
    val hasDetail: Boolean get() = steps.isNotEmpty() || reasoning.trim().isNotEmpty()
}

class ReplyVoicer(
    private val companion: () -> CompanionModel? = { null },
    private val profile: () -> VoiceProfile = { VoiceProfile() },
    /**
     * Longest wait for the model's next piece of script before giving up and
     * reading the reply as written. Covers a cold model load too.
     */
    val tokenGap: Duration = 20.seconds,
    /** Longest wait for a progress update; a late one is worthless. */
    val updateTimeout: Duration = 6.seconds,
    /**
     * Replies longer than this are shortened before the model sees them, to
     * stay inside its context window.
     */
    val maxReplyChars: Int = 6000,
    /**
     * Diagnostics: what happened to each reply (rewritten, read as written
     * and why). Wired to the debug log in the app.
     */
    private val log: (String) -> Unit = {},
) {
    /**
     * True when replies are held until Hermes has finished and then rewritten
     * for the ear. False: they are spoken sentence by sentence as they arrive.
     */
    val rewrites: Boolean get() = companion() != null

    /**
     * Loads the model ahead of the first use. Never throws. Run it in a
     * coroutine of its own; it returns when the model is loaded or has failed.
     */
    suspend fun warmUp() {
        val model = companion() ?: return
        try {
            if (!model.prepare()) log("voicer: warmup unavailable model=${model.id}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("voicer: warmup failed model=${model.id} type=${e::class.simpleName}")
        }
    }

    /** A builder for speaking a reply as it is written. */
    fun newScript(): SpokenScriptBuilder {
        val current = profile()
        return SpokenScriptBuilder(
            voiceLanguages = { profile().languages },
            latinFallback = latinFallbackOf(current),
        )
    }

    /**
     * The sentences to speak for a finished [reply], in order.
     *
     * Never fails: when the model is missing, slow or wrong, the reply is
     * read as written, and what cannot be read is reported in one sentence.
     * Cancelling the collector stops the model's generation.
     */
    @OptIn(FlowPreview::class)
    fun script(userText: String, reply: String): Flow<String> = flow {
        suspend fun asWritten() {
            val builder = newScript()
            val sentences = builder.add(reply) + builder.flush()
            for (sentence in sentences) emit(sentence)
            val notice = builder.notice()
            if (notice != null) emit(notice)
        }

        val current = profile()
        val replyLanguage = detectLanguage(reply, latinFallback = latinFallbackOf(current))
        val readable = replyLanguage == null || voiceCanRead(replyLanguage, current.languages)
        val model = companion()
        // With a model every reply goes through it, short plain ones too:
        // besides tidying for the ear it gives the reply a human tone.
        if (model == null) {
            log("voicer: no companion model, reply read as written")
            asWritten()
            return@flow
        }
        val ready = try {
            withTimeoutOrNull(tokenGap) { model.prepare() } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (!ready) {
            log("voicer: ${model.id} did not load, reply read as written")
            asWritten()
            return@flow
        }
        val builder = newScript()
        var any = false
        var failure: Throwable? = null

        val request = scriptRequest(
            userText = userText,
            reply = reply,
            target = if (readable) {
                replyLanguage ?: spokenLanguage("en")
            } else {
                targetLanguage(current)
            },
            translate = !readable,
        )
        model.generate(request)
            .timeout(tokenGap)
            .catch { failure = it }
            .collect { delta ->
                val sentences = builder.add(delta)
                if (sentences.isNotEmpty()) any = true
                for (sentence in sentences) emit(sentence)
            }

        // The reply is read as written when the model fails, unless part of
        // its script has been spoken already: saying it twice would be worse.
        val error = failure
        if (error != null) {
            log("voicer: rewrite failed model=${model.id} type=${error::class.simpleName} fallback=${!any}")
            try {
                model.cancel()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort.
            }
        } else {
            val rest = builder.flush()
            if (rest.isNotEmpty()) any = true
            for (sentence in rest) emit(sentence)
            log("voicer: rewrite completed model=${model.id} has_speech=$any")
        }
        if (!any) {
            log("voicer: reading original reply model=${model.id}")
            asWritten()
        }
    }

    /**
     * One short sentence about what Hermes is doing right now, or null when
     * there is no model, nothing specific to say, or it took too long.
     */
    suspend fun progressLine(context: ProgressContext): String? {
        val model = companion() ?: return null
        if (!context.hasDetail) return null
        val current = profile()
        val preferred = languageCodeOf(current.preferred)
        val target = if (preferred != null &&
            voiceCanRead(spokenLanguage(preferred), current.languages)
        ) {
            spokenLanguage(preferred)
        } else {
            targetLanguage(current)
        }

        var timedOut = true
        val line = withTimeoutOrNull(updateTimeout) {
            val value: String? = try {
                if (!model.prepare()) {
                    null
                } else {
                    val text = StringBuilder()
                    model.generate(progressRequest(context, target)).collect { text.append(it) }
                    tidyLine(text.toString(), current)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            timedOut = false
            value
        }
        if (timedOut) {
            try {
                model.cancel()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort.
            }
        }
        return line
    }

    /** Stops whatever the model is generating. */
    suspend fun cancel() {
        try {
            companion()?.cancel()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort.
        }
    }

    // ---------------------------------------------------------------- prompts

    private fun scriptRequest(
        userText: String,
        reply: String,
        target: SpokenLanguage,
        translate: Boolean,
    ): CompanionRequest {
        val system = buildString {
            appendLine(
                "You turn an assistant's written reply into a script that a " +
                    "text-to-speech voice will read aloud to the user.",
            )
            appendLine("Rules:")
            appendLine(
                if (translate) {
                    "- Write the script in ${target.name} only. The reply is in " +
                        "another language: translate it. The voice cannot " +
                        "pronounce any other language."
                } else {
                    "- Write the script in ${target.name}."
                },
            )
            appendLine(
                "- Speak like a warm, caring friend, not a report. Feel the moment " +
                    "and let it show: glad for good news (\"Oh nice, ...\"), gentle and " +
                    "sorry for bad news or a failure (\"Ah, sorry, ...\"), relieved when " +
                    "something got fixed, curious or encouraging when it fits. Open " +
                    "with a short natural reaction such as \"Okay!\", \"Sure,\", \"Hmm,\", " +
                    "\"Good news,\" or \"Oh no,\" when it suits, and use contractions.",
            )
            appendLine(
                "- Lead with the answer. Keep every fact, number, name and decision " +
                    "the user needs. Drop greetings, repetition and filler.",
            )
            appendLine(
                "- Plain spoken sentences only: no Markdown, lists, headings, emoji, " +
                    "code, commands, file paths or web addresses.",
            )
            appendLine(
                "- Do not read code, tables or long lists aloud. Say in a few words " +
                    "what they are for and that they are on the screen.",
            )
            appendLine(
                "- Write numbers, units, symbols and abbreviations the way a person " +
                    "would say them.",
            )
            appendLine(
                "- Be brief: five sentences at most, unless the user asked for " +
                    "steps or detail.",
            )
            appendLine(
                "- Add no facts that are not in the reply and change none. A short " +
                    "reaction or a kind word is welcome; inventing details is not.",
            )
            append("- Output the script and nothing else.")
        }
        return CompanionRequest(
            system = system,
            prompt = "The user said:\n${clip(userText, 600)}\n\n" +
                "The assistant's written reply:\n${clip(reply, maxReplyChars)}\n\n" +
                "Spoken script:",
            maxTokens = 384,
            temperature = 0.6,
        )
    }

    private fun progressRequest(context: ProgressContext, target: SpokenLanguage): CompanionRequest {
        val prompt = buildString {
            appendLine("The user asked:\n${clip(context.userText, 400)}")
            appendLine()
            if (context.steps.isNotEmpty()) {
                appendLine("What the assistant has done so far, oldest first:")
                for (step in context.steps) {
                    appendLine("- ${clip(step, 120)}")
                }
                appendLine()
            }
            if (context.reasoning.trim().isNotEmpty()) {
                appendLine("The assistant's latest notes to itself:")
                appendLine(clip(context.reasoning.trim(), 300))
                appendLine()
            }
            appendLine("Working for ${context.elapsed.inWholeSeconds} seconds.")
            if (context.previousLine.isNotEmpty()) {
                appendLine(
                    "The last update said: ${context.previousLine} " +
                        "Say something different.",
                )
            }
            append("Update:")
        }
        return CompanionRequest(
            system = "You are the voice of an assistant that is still working on the " +
                "user's request. Tell the user what it is doing right now, in one " +
                "short spoken sentence of at most fourteen words, in " +
                "${target.name}. First person, present tense, everyday words. " +
                "Relate it to what the user asked for. No file paths, commands, " +
                "code or quotation marks. Do not answer the request, do not guess " +
                "the result, and do not promise a time. Output the sentence and " +
                "nothing else.",
            prompt = prompt,
            maxTokens = 40,
            temperature = 0.6,
        )
    }

    // ---------------------------------------------------------------- helpers

    /**
     * The model's update, reduced to one clean sentence, or null when it is
     * unusable.
     */
    private fun tidyLine(raw: String, profile: VoiceProfile): String? {
        val firstLine = raw.trim().split('\n').firstOrNull { it.trim().isNotEmpty() } ?: ""
        var line = speakable(quotationMarks.replace(firstLine, ""))
        line = statusPrefix.replaceFirst(line, "")
        if (line.isEmpty() || line.length > 160) return null
        val language = detectLanguage(line, latinFallback = latinFallbackOf(profile))
        if (language != null && !voiceCanRead(language, profile.languages)) {
            return null
        }
        return if (line.last() in sentenceEnds) line else "$line."
    }

    private companion object {
        val quotationMarks = Regex("[\"“”«»]")
        val statusPrefix = Regex("^(update|status)$WS*:$WS*", RegexOption.IGNORE_CASE)
        const val sentenceEnds = ".!?…।。！？"

        fun latinFallbackOf(profile: VoiceProfile): String {
            val code = languageCodeOf(profile.preferred)
            return if (code != null && isLatinLanguage(code)) code else "en"
        }

        /** The language to speak in when the voice cannot read the reply's own. */
        fun targetLanguage(profile: VoiceProfile): SpokenLanguage {
            val preferred = languageCodeOf(profile.preferred)
            if (preferred != null &&
                voiceCanRead(spokenLanguage(preferred), profile.languages)
            ) {
                return spokenLanguage(preferred)
            }
            if (profile.languages.isEmpty() || "en" in profile.languages) {
                return spokenLanguage("en")
            }
            return spokenLanguage(profile.languages.first())
        }

        /**
         * Keeps the start and the end of a long text; conclusions are usually at
         * one of the two.
         */
        fun clip(text: String, max: Int): String {
            val t = text.trim()
            if (t.length <= max) return t
            val head = (max * 3) / 4
            val tail = max - head
            return "${t.substring(0, head)}\n[…]\n${t.substring(t.length - tail)}"
        }
    }
}
