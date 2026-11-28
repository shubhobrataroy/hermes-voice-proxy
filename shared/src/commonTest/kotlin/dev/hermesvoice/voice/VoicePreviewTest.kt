package dev.hermesvoice.voice

import dev.hermesvoice.testing.FakeTts
import dev.hermesvoice.testing.settle
import kotlinx.coroutines.test.TestScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoicePreviewTest {
    private class Rig(scope: TestScope, var busy: Boolean = false) {
        val engines = mutableMapOf<String?, FakeTts>()
        val inUse = FakeTts()
        val inUseId: String? = "piper"
        val disposed = mutableListOf<String?>()
        var reloads = 0
        val preview = VoicePreview(
            engineFor = { id ->
                if (id == inUseId) {
                    PreviewEngine(inUse, owned = false)
                } else {
                    val fake = engines.getOrPut(id) { FakeTts() }
                    val tts = object : TextToSpeech by fake {
                        override suspend fun dispose() {
                            disposed.add(id)
                        }
                    }
                    PreviewEngine(tts, owned = id != null)
                }
            },
            busy = { busy },
            scope = scope,
            afterOwned = { reloads++ },
        )
    }

    @Test
    fun playsThePreviewLineAndReportsPlayingUntilItEnds() {
        val scope = TestScope()
        val rig = Rig(scope)
        rig.preview.play(VoicePick("kokoro"))
        scope.settle()
        assertEquals(VoicePick("kokoro"), rig.preview.state.value.playing)
        assertEquals(listOf(PREVIEW_LINE), rig.engines["kokoro"]!!.spoken)
        rig.engines["kokoro"]!!.finishSentence()
        scope.settle()
        assertNull(rig.preview.state.value.playing)
        // A voice built for the preview is disposed, and the voice in use reloads its model.
        assertEquals(listOf<String?>("kokoro"), rig.disposed)
        assertEquals(1, rig.reloads)
    }

    @Test
    fun theVoiceInUseIsNotDisposed() {
        val scope = TestScope()
        val rig = Rig(scope)
        rig.preview.play(VoicePick("piper"))
        scope.settle()
        assertEquals(listOf(PREVIEW_LINE), rig.inUse.spoken)
        rig.inUse.finishSentence()
        scope.settle()
        assertTrue(rig.disposed.isEmpty())
        assertEquals(0, rig.reloads)
    }

    @Test
    fun stopEndsThePreviewAtOnce() {
        val scope = TestScope()
        val rig = Rig(scope)
        rig.preview.play(VoicePick("kokoro"))
        scope.settle()
        rig.preview.stop()
        assertNull(rig.preview.state.value.playing)
        scope.settle()
        assertEquals(1, rig.engines["kokoro"]!!.stopCount)
        assertEquals(listOf<String?>("kokoro"), rig.disposed)
    }

    @Test
    fun startingAnotherPreviewStopsTheFirst() {
        val scope = TestScope()
        val rig = Rig(scope)
        rig.preview.play(VoicePick("kokoro"))
        scope.settle()
        rig.preview.play(VoicePick(null))
        scope.settle()
        assertEquals(1, rig.engines["kokoro"]!!.stopCount)
        assertEquals(VoicePick(null), rig.preview.state.value.playing)
        assertEquals(listOf(PREVIEW_LINE), rig.engines[null]!!.spoken)
        // The phone voice is shared, so it is never disposed.
        rig.engines[null]!!.finishSentence()
        scope.settle()
        assertEquals(listOf<String?>("kokoro"), rig.disposed)
        assertNull(rig.preview.state.value.playing)
    }

    @Test
    fun stoppingABuiltVoiceReloadsTheOneInUseBeforeAnythingElseRuns() {
        val scope = TestScope()
        val rig = Rig(scope)
        rig.preview.play(VoicePick("kokoro"))
        scope.settle()
        // Without waiting for the preview to wind down: its load may still be under way.
        rig.preview.stop()
        assertEquals(1, rig.reloads)
    }

    @Test
    fun stoppingForgetsAnEarlierFailure() {
        val scope = TestScope()
        val rig = Rig(scope)
        rig.engines["kokoro"] = FakeTts().apply { failWith = SpeechEngineException("x") }
        rig.preview.play(VoicePick("kokoro"))
        scope.settle()
        rig.preview.stop()
        assertEquals(VoicePreviewState(), rig.preview.state.value)
    }

    @Test
    fun nothingPlaysWhileASessionRuns() {
        val scope = TestScope()
        val rig = Rig(scope, busy = true)
        rig.preview.play(VoicePick("kokoro"))
        scope.settle()
        assertNull(rig.preview.state.value.playing)
        assertTrue(rig.engines.isEmpty())
    }

    @Test
    fun aFailureIsReportedForThatVoice() {
        val scope = TestScope()
        val rig = Rig(scope)
        rig.engines["kokoro"] = FakeTts().apply { failWith = SpeechEngineException("Could not load the voice: x") }
        rig.preview.play(VoicePick("kokoro"))
        scope.settle()
        val state = rig.preview.state.value
        assertNull(state.playing)
        assertEquals(VoicePick("kokoro"), state.failed)
        assertEquals("Could not load the voice: x", state.error)
    }
}
