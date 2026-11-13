package dev.hermesvoice.hermes_voice_proxy

import android.os.Handler
import android.os.Looper
import dev.hermesvoice.hermes_voice_proxy.lfm3.Lfm3Engine
import dev.hermesvoice.hermes_voice_proxy.lfm3.Lfm3Service
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.util.concurrent.Executors

/**
 * LFM3 Omni for Flutter: recognition and speech on LiteRT graphs ([Lfm3Service]).
 * Results that carry measurements are JSON strings.
 */
class Lfm3Channel(messenger: BinaryMessenger) : MethodChannel.MethodCallHandler {
    private val channel = MethodChannel(messenger, "hermes_voice/lfm3")
    private val main = Handler(Looper.getMainLooper())
    // load / transcribe / speak block until done; a small pool keeps `speak` from delaying a `transcribe`
    private val workers = Executors.newCachedThreadPool()
    private var workDir: File? = null

    init { channel.setMethodCallHandler(this) }

    private fun run(result: MethodChannel.Result, code: String, block: () -> Any?) {
        workers.execute {
            try {
                val value = block()
                main.post { result.success(value) }
            } catch (t: Throwable) {
                main.post { result.error(code, t.message ?: t.javaClass.simpleName, null) }
            }
        }
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "load" -> {
                val bundle = call.argument<String>("bundlePath")
                val work = call.argument<String>("workDir")
                if (bundle == null || work == null) { result.error("args", "bundlePath and workDir are required", null); return }
                val speech = call.argument<String>("speechDir")
                val recognition = call.argument<Boolean>("recognition") ?: false
                workDir = File(work)
                run(result, "load") {
                    Lfm3Service.load(File(bundle), File(work), speech?.let(::File), recognition).toString()
                }
            }
            "transcribe" -> {
                val pcm = call.argument<ByteArray>("pcm")
                if (pcm == null) { result.error("args", "pcm is required", null); return }
                val rate = call.argument<Int>("sampleRate") ?: 16000
                val system = call.argument<String>("system") ?: Lfm3Engine.ASR_SYSTEM
                run(result, "transcribe") { Lfm3Service.transcribe(pcm, rate, system).toString() }
            }
            "speak" -> {
                val text = call.argument<String>("text")
                if (text == null) { result.error("args", "text is required", null); return }
                val system = call.argument<String>("system") ?: Lfm3Engine.TTS_SYSTEM
                val silent = call.argument<Boolean>("silent") ?: false
                run(result, "speak") { Lfm3Service.speak(text, system, workDir, silent).toString() }
            }
            "prefetch" -> {
                val text = call.argument<String>("text")
                val system = call.argument<String>("system") ?: Lfm3Engine.TTS_SYSTEM
                if (text != null) Lfm3Service.prefetch(text, system, workDir)
                result.success(null)
            }
            "stop" -> {
                Lfm3Service.stop()
                result.success(null)
            }
            "benchmark" -> {
                val text = call.argument<String>("text") ?: Lfm3Service.CALIBRATION_TEXT
                val work = workDir
                if (work == null) { result.error("state", "LFM3 Omni is not loaded", null); return }
                run(result, "benchmark") { Lfm3Service.benchmark(text, work).toString() }
            }
            "speed" -> {
                val work = call.argument<String>("workDir")
                result.success(work?.let { Lfm3Service.speed(File(it))?.toString() })
            }
            "unload" -> run(result, "unload") { Lfm3Service.unload(); null }
            else -> result.notImplemented()
        }
    }

    fun dispose() {
        channel.setMethodCallHandler(null)
        Lfm3Service.stop()
    }
}
