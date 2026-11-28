package dev.hermesvoice.gateway

import dev.hermesvoice.chat.a2ui.ReplyDecoder
import dev.hermesvoice.chat.a2ui.ReplySurface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GatewayContextTest {
    private val spoken = GatewayContext(
        platform = "Android",
        input = GatewayContext.Input.Spoken(
            recognizerId = "gemma-4-e2b",
            recognizerLabel = "Gemma 4 E2B",
            language = "bn-BD",
        ),
        output = GatewayContext.Output.Spoken(
            voiceId = "piper-lessac",
            voiceLabel = "Piper · Lessac",
            voiceLanguages = setOf("en"),
            rewriter = "Gemma 4 E2B",
            narration = true,
            handsFree = true,
        ),
    )

    private val typed = GatewayContext("Android", GatewayContext.Input.Typed, GatewayContext.Output.Screen)

    @Test
    fun spokenMetadataListsTheEnginesAndSwitches() {
        assertEquals(
            mapOf(
                "gateway" to "hermes-voice-proxy",
                "gateway_context_version" to "2",
                "gateway_platform" to "Android",
                "reply_catalogs" to "${ReplySurface.DISPLAY_CATALOG} ${ReplySurface.CHOICES_CATALOG}",
                "input_mode" to "speech",
                "input_transcriber" to "gemma-4-e2b",
                "input_language" to "bn-BD",
                "output_mode" to "speech",
                "output_voice" to "piper-lessac",
                "output_voice_languages" to "en",
                "output_rewriter" to "Gemma 4 E2B",
                "output_narration" to "true",
                "output_hands_free" to "true",
            ),
            spoken.metadata(),
        )
    }

    @Test
    fun metadataStaysWithinOpenAiLimits() {
        val long = spoken.copy(platform = "x".repeat(2000))
        val m = long.metadata()
        assertTrue(m.size <= 16)
        assertTrue(m.keys.all { it.length <= 64 })
        assertTrue(m.values.all { it.length <= 512 })
    }

    @Test
    fun typedMetadataSaysScreenOnly() {
        val m = typed.metadata()
        assertEquals("typed", m["input_mode"])
        assertEquals("screen", m["output_mode"])
        assertFalse(m.containsKey("output_voice"))
    }

    @Test
    fun unknownVoiceLanguagesAndAutoLanguageAreSpelledOut() {
        val ctx = spoken.copy(
            input = (spoken.input as GatewayContext.Input.Spoken).copy(language = null),
            output = (spoken.output as GatewayContext.Output.Spoken).copy(voiceLanguages = emptySet(), rewriter = null),
        )
        val m = ctx.metadata()
        assertEquals("auto", m["input_language"])
        assertEquals("any", m["output_voice_languages"])
        assertEquals("none", m["output_rewriter"])
    }

    @Test
    fun spokenNoteExplainsRecognitionSpeechAndHowToReply() {
        val note = spoken.systemNote()
        assertTrue(note.startsWith("[hermes-voice-proxy · gateway context v2]"))
        assertTrue("Gemma 4 E2B" in note)
        assertTrue("recognition mistakes" in note)
        assertTrue("bn-BD" in note)
        assertTrue("hermes.tool.progress" in note)
        assertTrue("Piper · Lessac" in note)
        assertTrue("rewrites your reply" in note)
        assertTrue("reads only: en" in note)
        assertTrue("listens again" in note)
        assertTrue("Put the answer in the first sentence" in note)
    }

    @Test
    fun withoutRewriterOrNarrationTheNoteSaysTextIsReadAsWritten() {
        val ctx = spoken.copy(
            output = (spoken.output as GatewayContext.Output.Spoken).copy(
                rewriter = null,
                narration = false,
                handsFree = false,
                voiceLanguages = emptySet(),
            ),
        )
        val note = ctx.systemNote()
        assertTrue("read sentence by sentence" in note)
        assertTrue("says nothing until you reply" in note)
        assertFalse("rewrites your reply" in note)
        assertFalse("listens again" in note)
        assertFalse("reads only" in note)
    }

    @Test
    fun typedNoteSaysTheReplyIsShownNotSpoken() {
        val note = typed.systemNote()
        assertTrue("typed it" in note)
        assertTrue("markdown is not rendered" in note)
        assertFalse("recognition mistakes" in note)
        assertFalse("Put the answer in the first sentence" in note)
    }

    @Test
    fun advertisedChoiceExampleRendersForTypedAndSpokenTurns() {
        for (context in listOf(typed, spoken)) {
            val decoder = ReplyDecoder()
            decoder.push(context.systemNote())
            decoder.finish()
            assertEquals("2:30 PM", decoder.surface?.summary)
            assertEquals(ReplySurface.CHOICES_CATALOG, decoder.surface?.catalogId)
            assertTrue(ReplySurface.DISPLAY_CATALOG in context.systemNote())
        }
    }
}
