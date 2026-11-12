package dev.hermesvoice.hermes_voice_proxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.hermesvoice.hermes_voice_proxy.lfm3.Lfm3Engine
import dev.hermesvoice.hermes_voice_proxy.lfm3.Lfm3Service
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Debug builds only: measures LFM3 Omni from adb, without the UI. Results go to logcat under the
 * tag `Lfm3Bench` as one JSON line per run.
 *
 *   adb shell am broadcast -n dev.hermesvoice.hermes_voice_proxy/.Lfm3DebugReceiver --es op load
 *   ... --es op asr --es wav /sdcard/Android/data/dev.hermesvoice.hermes_voice_proxy/files/A3.wav [--es system "..."]
 *   ... --es op tts --es text "Hello." [--es system "..."] [--ez silent true]
 *   ... --es op bench --es text "..."
 *   ... --es op stop
 */
class Lfm3DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val op = intent.getStringExtra("op") ?: return
        val models = File(context.filesDir, "models")
        val bundleDir = File(models, "lfm3-omni-2b")
        val bundle = File(bundleDir, "LFM3-Omni-2B_int8.litertlm")
        val work = File(bundleDir, "work")
        val speech = File(models, "lfm3-omni-2b-voice").takeIf { it.isDirectory }
        if (op == "stop") { Lfm3Service.stop(); Log.i(TAG, "{\"op\":\"stop\"}"); return }
        val pending = goAsync()
        thread(name = "lfm3-debug") {
            try {
                val t0 = System.nanoTime()
                val out = when (op) {
                    "load" -> Lfm3Service.load(bundle, work, speech, recognition = intent.getBooleanExtra("recognition", true))
                    "asr" -> {
                        Lfm3Service.load(bundle, work, null, recognition = true)
                        val bytes = File(intent.getStringExtra("wav")!!).readBytes()
                        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                        var at = 12
                        while (b.getInt(at) != 0x61746164) at += 8 + b.getInt(at + 4)
                        val rate = b.getInt(24)
                        Lfm3Service.transcribe(bytes.copyOfRange(at + 8, bytes.size), rate,
                            intent.getStringExtra("system") ?: Lfm3Engine.ASR_SYSTEM)
                    }
                    "tts" -> {
                        Lfm3Service.load(bundle, work, speech, recognition = false)
                        Lfm3Service.speak(intent.getStringExtra("text")!!, intent.getStringExtra("system") ?: Lfm3Engine.TTS_SYSTEM,
                            work, intent.getBooleanExtra("silent", false))
                    }
                    "bench" -> {
                        Lfm3Service.load(bundle, work, speech, recognition = false)
                        Lfm3Service.benchmark(intent.getStringExtra("text") ?: Lfm3Service.CALIBRATION_TEXT, work)
                    }
                    else -> error("unknown op $op")
                }
                Log.i(TAG, out.put("op", op).put("op_ms", (System.nanoTime() - t0) / 1e6).toString())
            } catch (t: Throwable) {
                Log.e(TAG, "{\"op\":\"$op\",\"error\":\"${t.javaClass.simpleName}: ${t.message}\"}", t)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object { const val TAG = "Lfm3Bench" }
}
