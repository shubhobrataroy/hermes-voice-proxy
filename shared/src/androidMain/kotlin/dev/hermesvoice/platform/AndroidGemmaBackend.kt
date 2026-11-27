package dev.hermesvoice.platform

import dev.hermesvoice.gemma.GemmaEngine
import dev.hermesvoice.voice.engines.GemmaBackend
import kotlinx.coroutines.flow.Flow

/** The native Gemma engine behind [GemmaBackend]. */
class AndroidGemmaBackend(private val engine: GemmaEngine) : GemmaBackend {
    override suspend fun load(modelPath: String) = engine.load(modelPath)

    override suspend fun unload() = engine.unload()

    override suspend fun transcribe(wav: ByteArray, languages: List<String>): String =
        engine.transcribe(wav, languages)

    override fun generate(system: String?, prompt: String, maxTokens: Int, temperature: Double): Flow<String> =
        engine.generate(system, prompt, maxTokens, temperature)

    override suspend fun cancelGenerate() = engine.cancelGenerate()
}
