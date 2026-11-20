package dev.hermesvoice.hermes_voice_proxy

import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

class MainActivity : FlutterActivity() {
    private var player: PcmPlayerChannel? = null
    private var gemma: GemmaChannel? = null
    private var lfm3: Lfm3Channel? = null
    private var mcp: McpChannel? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        player = PcmPlayerChannel(messenger)
        gemma = GemmaChannel(messenger, applicationContext)
        lfm3 = Lfm3Channel(messenger)
        mcp = McpChannel(messenger, applicationContext)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        player?.dispose(); player = null
        gemma?.dispose(); gemma = null
        lfm3?.dispose(); lfm3 = null
        mcp?.dispose(); mcp = null
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
