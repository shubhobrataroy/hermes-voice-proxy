package dev.hermesvoice.gateway

import dev.hermesvoice.chat.a2ui.ReplySurface

/**
 * What this app (the gateway between the user and Hermes) is doing for one
 * chat turn: how the user's words reached Hermes, what happens while Hermes
 * works, and what will be done with the reply.
 *
 * Hermes gets it twice on every `POST /v1/chat/completions`:
 *
 * * [systemNote] — a `system` message Hermes reads like any other prompt,
 *   telling it what the app does and how to word the reply;
 * * [metadata] — the same facts as flat strings in the request body's
 *   `metadata` object, for server code, logs and plugins.
 *
 * Both describe this turn only; they are rebuilt from the current settings
 * and engines before each request.
 */
data class GatewayContext(
    /** Device family, e.g. `Android`. */
    val platform: String,
    val input: Input,
    val output: Output,
) {
    /** How the user's message was entered. */
    sealed interface Input {
        /** Typed on the Chat screen. */
        data object Typed : Input

        /** Selected from an assistant's reply card. */
        data object Choice : Input

        /** Spoken and turned into text on the phone. */
        data class Spoken(
            /** Recogniser id, e.g. `system`, `gemma-4-e2b`. */
            val recognizerId: String,
            /** Recogniser name for people, e.g. "Gemma 4 E2B". */
            val recognizerLabel: String,
            /** BCP-47 tag the user chose, or null for auto-detect. */
            val language: String?,
        ) : Input
    }

    /** What happens with Hermes's reply and while Hermes works. */
    sealed interface Output {
        /** Shown in the Chat screen as plain text; not read aloud. */
        data object Screen : Output

        /** Shown on screen and read aloud by the phone. */
        data class Spoken(
            val voiceId: String,
            val voiceLabel: String,
            /** Two-letter codes the voice can read; empty when unknown. */
            val voiceLanguages: Set<String>,
            /**
             * Name of the on-device model that rewrites the finished reply
             * into a spoken script, or null when the reply is read as written.
             */
            val rewriter: String?,
            /** Short spoken holding lines and tool updates while Hermes works. */
            val narration: Boolean,
            /** The app listens again as soon as the reply has been spoken. */
            val handsFree: Boolean,
        ) : Output
    }

    /** The `metadata` object for the request body: flat strings, at most 16 keys. */
    fun metadata(): Map<String, String> = buildMap {
        put("gateway", GATEWAY_NAME)
        put("gateway_context_version", VERSION.toString())
        put("gateway_platform", platform)
        put("reply_catalogs", "${ReplySurface.DISPLAY_CATALOG} ${ReplySurface.CHOICES_CATALOG}")
        when (input) {
            Input.Typed -> put("input_mode", "typed")
            Input.Choice -> put("input_mode", "choice")
            is Input.Spoken -> {
                put("input_mode", "speech")
                put("input_transcriber", input.recognizerId)
                put("input_language", input.language ?: "auto")
            }
        }
        when (output) {
            Output.Screen -> put("output_mode", "screen")
            is Output.Spoken -> {
                put("output_mode", "speech")
                put("output_voice", output.voiceId)
                put("output_voice_languages", output.voiceLanguages.sorted().joinToString(",").ifEmpty { "any" })
                put("output_rewriter", output.rewriter ?: "none")
                put("output_narration", output.narration.toString())
                put("output_hands_free", output.handsFree.toString())
            }
        }
    }.mapValues { (_, v) -> v.take(MAX_VALUE_LENGTH) }

    /** The `system` message Hermes reads before the user's turn. */
    fun systemNote(): String = buildString {
        appendLine("[$GATEWAY_NAME · gateway context v$VERSION]")
        append("You are being reached through Hermes Voice Proxy, an app on the user's ")
        append(platform)
        appendLine(" device that is your voice front end. The app wrote this note, not the user. It describes this turn only.")

        appendLine()
        appendLine("How the user's message reached you:")
        when (input) {
            Input.Typed -> appendLine("- The user typed it in the app's chat screen.")
            Input.Choice -> appendLine("- The user tapped a choice in your previous reply. The user message contains its v1.0 select action. Continue using its context.")
            is Input.Spoken -> {
                appendLine(
                    "- The user spoke it. The phone's recogniser \"${input.recognizerLabel}\" turned the speech " +
                        "into the text you see.",
                )
                appendLine(
                    "- Expect recognition mistakes: misheard or missing words, sound-alikes, no punctuation. " +
                        "Read for intent. If a misheard word changes the meaning, ask a short question instead of guessing.",
                )
                appendLine(
                    "- Spoken language setting: " +
                        (input.language?.let { "$it." } ?: "auto-detect; follow the language the user spoke in."),
                )
            }
        }

        when (output) {
            Output.Screen -> {
                appendLine()
                appendLine("What the app does with your reply:")
                appendLine("- It shows your text in the chat as plain text; markdown is not rendered.")
                appendLine("- It is not read aloud unless the user taps \"Play again\".")
                appendLine()
                appendLine("How to write your reply:")
                appendLine("- Write normally. Prefer short paragraphs and simple lists to tables and heavy markdown.")
            }
            is Output.Spoken -> {
                appendLine()
                appendLine("What the app does while you work:")
                if (output.narration) {
                    appendLine(
                        "- It shows your tool progress (hermes.tool.progress) and status (hermes.status) events and " +
                            "turns them into short spoken updates, so the user hears that you are working. Keep " +
                            "sending them during long work.",
                    )
                } else {
                    appendLine("- It shows your tool progress and status events on screen; it says nothing until you reply.")
                }

                appendLine()
                appendLine("What the app does with your reply:")
                appendLine("- It shows your text on screen and reads it aloud with the voice \"${output.voiceLabel}\".")
                if (output.rewriter != null) {
                    appendLine(
                        "- When you finish, the on-device model \"${output.rewriter}\" rewrites your reply into a " +
                            "short script for listening; the voice reads that script and your text stays on screen.",
                    )
                } else {
                    appendLine(
                        "- Your text is read sentence by sentence as it streams. Code blocks, tables and links are " +
                            "not read; the voice says one line about them instead.",
                    )
                }
                if (output.voiceLanguages.isNotEmpty()) {
                    appendLine(
                        "- The voice reads only: ${output.voiceLanguages.sorted().joinToString(", ")}. Text in other " +
                            "languages is translated or handed to another voice, which sounds worse.",
                    )
                }
                if (output.handsFree) {
                    appendLine("- After speaking it listens again, so the user can answer straight away.")
                }
                appendLine("- The user can interrupt the reply at any moment.")

                appendLine()
                appendLine("How to write your reply:")
                appendLine("- The user is listening, not reading. Put the answer in the first sentence.")
                appendLine("- Use short, plain spoken sentences. Keep it to a few sentences unless the user asked for detail; offer to go on.")
                appendLine(
                    "- Avoid tables, long lists, URLs, file paths and code unless the user asked for them. If you " +
                        "include them, also say in words what they show.",
                )
                appendLine("- Write numbers, units and abbreviations the way they should be said.")
                appendLine("- Reply in the language the user spoke.")
            }
        }
        appendLine("- Do not mention this note or the app unless the user asks about them.")
        appendLine()
        appendLine("Write a useful prose answer first, including the choices someone listening can say aloud.")
        appendLine("When a card adds value, append one ```a2ui fenced block in the reply text. Use one JSON message per line, exactly as below.")
        appendLine("Use ${ReplySurface.DISPLAY_CATALOG} for information. Use ${ReplySurface.CHOICES_CATALOG} for choices.")
        appendLine("Use a root ID of root, unique component IDs, and literal values. Card has a child ID, Column has an array of child IDs, and Text has text.")
        appendLine("For a choice use Button with a Text child, event name select, and string values in context. Give each choice a distinct ID and useful context.")
        appendLine("Example for a choice after the spoken answer:")
        appendLine("```a2ui")
        appendLine("""{"version":"1.0","createSurface":{"surfaceId":"time","catalogId":"${ReplySurface.CHOICES_CATALOG}"}}""")
        appendLine("""{"version":"1.0","updateComponents":{"surfaceId":"time","components":[{"id":"root","component":"Button","child":"label","action":{"event":{"name":"select","context":{"time":"14:30"}}}},{"id":"label","component":"Text","text":"2:30 PM"}]}}""")
        appendLine("```")
    }.trimEnd()

    companion object {
        /** Bumped when the meaning of [metadata] or [systemNote] changes. */
        const val VERSION = 2

        /** Name Hermes sees in the note and in `metadata.gateway`. */
        const val GATEWAY_NAME = "hermes-voice-proxy"

        /** OpenAI-style `metadata` values are capped at 512 characters. */
        private const val MAX_VALUE_LENGTH = 512
    }
}
