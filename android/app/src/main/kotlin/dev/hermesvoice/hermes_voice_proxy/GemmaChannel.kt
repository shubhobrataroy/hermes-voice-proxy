package dev.hermesvoice.hermes_voice_proxy

import android.content.Context
import dev.sbr.transcriber.LiteRtEngine
import dev.sbr.transcriber.transcriptionPrompt
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Gemma transcription through the Transcription SDK's LiteRT-LM engine.
 * `load` takes an already-downloaded model file; `transcribe` takes one WAV
 * phrase and answers with its text.
 */
class GemmaChannel(messenger: BinaryMessenger, private val context: Context) : MethodChannel.MethodCallHandler {
    private val channel = MethodChannel(messenger, "hermes_voice/gemma")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var engine: LiteRtEngine? = null
    private var loadedKey: String? = null

    init { channel.setMethodCallHandler(this) }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "load" -> {
                val path = call.argument<String>("modelPath")
                val languages = (call.argument<List<String>>("languages") ?: listOf("en")).toSet()
                if (path == null) { result.error("args", "modelPath is required", null); return }
                val key = "$path|${languages.sorted()}"
                if (engine != null && loadedKey == key) { result.success("Ready"); return }
                scope.launch {
                    try {
                        engine?.close(); engine = null; loadedKey = null
                        val cache = File(context.cacheDir, "litertlm").apply { mkdirs() }
                        val created = LiteRtEngine(cache.absolutePath, transcriptionPrompt(languages))
                        val status = created.initialize(path)
                        engine = created; loadedKey = key
                        result.success(status)
                    } catch (e: Throwable) {
                        result.error("load", e.message ?: "Cannot load the model", null)
                    }
                }
            }
            "transcribe" -> {
                val wav = call.argument<ByteArray>("wav")
                val loaded = engine
                if (wav == null || loaded == null) { result.error("state", "Model is not loaded", null); return }
                scope.launch {
                    try {
                        var text = ""
                        loaded.transcribe(wav).collect { text = it }
                        result.success(text)
                    } catch (e: Throwable) {
                        result.error("transcribe", e.message ?: "Transcription failed", null)
                    }
                }
            }
            "unload" -> scope.launch {
                runCatching { engine?.close() }
                engine = null; loadedKey = null
                result.success(null)
            }
            else -> result.notImplemented()
        }
    }

    fun dispose() {
        channel.setMethodCallHandler(null)
        scope.cancel()
    }
}
