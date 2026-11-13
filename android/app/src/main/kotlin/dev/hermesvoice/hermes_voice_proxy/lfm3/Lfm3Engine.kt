/*
 * Copyright 2026 The Google AI Edge Authors. All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Written for Hermes Voice Proxy (2026-11-12). The loading steps (sections copied out of the
// bundle and checked by SHA-256, the tokenizer inflated from it, XNNPACK weight caches, the GPU
// with a CPU fallback) follow Lfm3OmniEngine.kt of Google's LiteRT sample
// samples/litert/photo_voice_chat (litert-samples @ 8630c5bc). What is new here: parts are loaded
// on demand (recognition and speech separately), there is no vision, speech is plain
// text-to-speech (the model card's TTS prompt), recognition is the model card's ASR prompt, and
// the depth decoder's accelerator is chosen by measuring both.

package dev.hermesvoice.hermes_voice_proxy.lfm3

import android.util.Log
import com.google.ai.edge.litert.Environment
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import org.json.JSONObject

/**
 * LFM3-Omni-2B on LiteRT graphs: recognition (audio in, text out) and speech (text in, audio
 * out). Every method must be called from the same thread.
 *
 * [bundle] is `LFM3-Omni-2B_int8.litertlm`. [workDir] receives the sections copied out of it
 * (LiteRT opens a model by path) and the XNNPACK weight caches; both are rebuilt when missing.
 */
class Lfm3Engine(private val bundle: File, private val workDir: File) : AutoCloseable {
  /** Times and placements of everything loaded so far. */
  val load = JSONObject()

  private var env: Environment? = null
  private var tokenizer: Lfm3Tokenizer? = null
  private var lm: LmRunner? = null
  private var audio: AudioEncoder? = null
  private var speechDir: File? = null
  private var depth: DepthDecoder? = null
  private var frame: FrameEmbed? = null
  private var codec: CodecDecoder? = null
  private var generator: SpeechGenerator? = null

  private val cacheDir get() = File(workDir, "xnnpack_cache").apply { mkdirs() }
  private val choiceFile get() = File(workDir, "depth_accel.txt")

  private fun environment(): Environment = env ?: Environment.create().also { env = it }

  val speechLoaded: Boolean get() = generator != null
  val recognitionLoaded: Boolean get() = audio != null && lm != null

  /** The depth decoder's accelerator in use ("gpu16" or "cpu"), or null before speech is loaded. */
  var depthName: String? = null
    private set

  /** The accelerator measured as faster on this phone, when [chooseDepth] has run. */
  fun savedDepthChoice(): String? =
    runCatching { choiceFile.readText().trim() }.getOrNull()?.takeIf { it in DEPTH_ACCELS }

  // ------------------------------------------------------------------ loading

  private fun section(name: String): File {
    val s = SECTIONS.getValue(name)
    val dir = File(workDir, "sections").apply { mkdirs() }
    val f = File(dir, "$name.tflite")
    val ok = File(dir, "$name.verified")
    val size = s.end - s.begin
    if (f.length() == size && ok.isFile) return f
    Log.i(TAG, "copying the $name section out of ${bundle.name} (${size / 1_000_000} MB)")
    val t0 = System.nanoTime()
    val sha = copyRange(bundle, s.begin, size, f)
    load.put("${name}_copy_ms", ms(t0))
    check(sha == s.sha256) { "$name section: sha256 $sha is not ${s.sha256}" }
    ok.writeText(sha)
    return f
  }

  /** The language model and tokenizer (needed by both recognition and speech). */
  fun ensureLm(): LmRunner {
    lm?.let { return it }
    check(bundle.isFile && bundle.length() == BUNDLE_BYTES) {
      "The LFM3 Omni model file is missing or incomplete (${bundle.length()} of $BUNDLE_BYTES bytes)."
    }
    val t0 = System.nanoTime()
    val decoderFile = section("decoder")
    val embedderFile = section("embedder")
    val tt = System.nanoTime()
    val tok = SECTIONS.getValue("tokenizer")
    tokenizer = RandomAccessFile(bundle, "r").use { raf ->
      val bytes = ByteArray((tok.end - tok.begin).toInt())
      raf.seek(tok.begin)
      raf.readFully(bytes)
      // 8-byte little-endian size, then zlib
      val reader = InputStreamReader(InflaterInputStream(bytes.inputStream(8, bytes.size - 8), Inflater()), Charsets.UTF_8)
      Lfm3Tokenizer.load(reader.buffered(1 shl 16))
    }
    load.put("tokenizer_ms", ms(tt))
    val tl = System.nanoTime()
    val cpu = Accel("cpu", threads = THREADS)
    val runner = LmRunner(
      decoderFile, embedderFile,
      cpu.cached(cacheDir, decoderFile, "decoder").options(),
      cpu.cached(cacheDir, embedderFile, "embedder").options(),
      environment(), PREFILL, STATE, inPlace = true,
    )
    lm = runner
    load.put("lm_load_ms", ms(tl))
    load.put("lm_total_ms", ms(t0))
    load.put("lm_accel", cpu.toString())
    return runner
  }

  /** What recognition needs on top of [ensureLm]. */
  fun ensureRecognition() {
    ensureLm()
    if (audio != null) return
    val t0 = System.nanoTime()
    val file = section("audio")
    val cpu = Accel("cpu", threads = THREADS)
    audio = AudioEncoder(file, cpu.cached(cacheDir, file, "audio"), environment())
    load.put("audio_load_ms", ms(t0))
  }

  private fun speechFile(name: String): File {
    val dir = speechDir ?: error("The LFM3 Omni voice files are not downloaded.")
    return File(dir, name).also { check(it.isFile) { "The LFM3 Omni voice file $name is missing." } }
  }

  private fun openDepth(name: String): DepthDecoder {
    val file = speechFile(DEPTH_FRAME2)
    val accel = Accel.named(name, THREADS)
    val t0 = System.nanoTime()
    fun open(a: Accel) = DepthDecoder.frame2(Graph(file, "depth_frame", a.cached(cacheDir, file, "depth_frame2"), environment()))
    return try {
      open(accel).also { load.put("depth_${name}_accel", accel.toString()) }
    } catch (e: Exception) {
      if (accel.kind == "cpu") throw e
      Log.w(TAG, "depth decoder on $accel failed, CPU instead: $e")
      load.put("depth_${name}_error", "${e.javaClass.simpleName}: ${e.message}".take(300))
      open(Accel("cpu", threads = THREADS)).also { load.put("depth_${name}_accel", "cpu(fallback)") }
    } finally {
      load.put("depth_${name}_load_ms", ms(t0))
    }
  }

  /**
   * What speech needs on top of [ensureLm]: the depth decoder on [depthAccel] (null = the saved
   * choice, else the GPU), the frame embedding and the codec decoder (both on the CPU: the model
   * card says the codec sounds worse on a GPU).
   */
  fun ensureSpeech(dir: File, depthAccel: String? = null) {
    val lmRunner = ensureLm()
    speechDir = dir
    val want = depthAccel ?: depthName ?: savedDepthChoice() ?: DEFAULT_DEPTH
    if (generator != null && depthName == want) return
    val t0 = System.nanoTime()
    val cpu = Accel("cpu", threads = THREADS)
    if (frame == null) {
      val f = speechFile(FRAME)
      frame = FrameEmbed(f, cpu.cached(cacheDir, f, "frame"), environment())
    }
    if (codec == null) {
      val f = speechFile(CODEC)
      codec = CodecDecoder(f, cpu.cached(cacheDir, f, "codec"), environment(), readWindow(speechFile(WINDOW)), overlap = true)
    }
    if (depthName != want) {
      depth?.close()
      depth = null
      depth = openDepth(want)
      depthName = want
    }
    generator = SpeechGenerator(lmRunner, depth!!, frame!!)
    load.put("speech_load_ms", ms(t0))
    load.put("depth_accel", depthName)
  }

  // ------------------------------------------------------------------ recognition

  /**
   * Transcribes up to 30 s of 16 kHz mono audio. Greedy, as the model card's example; the
   * switches to speech are never sampled.
   */
  fun transcribe(pcm16k: FloatArray, system: String, stop: () -> Boolean = { false }): JSONObject {
    ensureRecognition()
    val lmRunner = lm!!
    val tok = tokenizer!!
    val t0 = System.nanoTime()
    val rows = audio!!.encode(pcm16k)
    val encodeMs = ms(t0)
    val out = JSONObject().put("audio_s", pcm16k.size / 16000.0).put("encode_ms", encodeMs).put("audio_tokens", rows.size)
    if (rows.isEmpty()) return out.put("text", "")
    val prompt = "<|startoftext|><|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n<|vision_start|>" +
      ChatPrompt.AUDIO.repeat(rows.size) + "<|vision_end|><|im_end|>\n<|im_start|>assistant\n<think></think>"
    val ids = tok.encode(prompt)
    var a = 0
    val embedded = ids.map { id -> if (id == Tokens.AUDIO) rows[a++] else lmRunner.embedToken(id) }
    check(a == rows.size) { "audio placeholders $a / ${rows.size}" }
    val tp = System.nanoTime()
    lmRunner.prefill(embedded)
    val prefillMs = ms(tp)
    val suppress = Tokens.NEVER_SAMPLED + intArrayOf(Tokens.MIXED_START, Tokens.AUDIO_START)
    val text = ArrayList<Int>()
    val td = System.nanoTime()
    val room = lmRunner.cacheLength - lmRunner.pos - 1
    for (step in 0 until minOf(MAX_TEXT_TOKENS, room)) {
      if (stop()) break
      val logits = lmRunner.textLogits()
      for (id in suppress) logits[id] = Float.NEGATIVE_INFINITY
      val token = Sampler.argmax(logits)
      if (token in Tokens.EOS) break
      text.add(token)
      lmRunner.step(lmRunner.embedToken(token))
    }
    return out.put("text", tok.decode(text).trim())
      .put("prompt_tokens", ids.size)
      .put("prefill_ms", prefillMs)
      .put("decode_ms", ms(td))
      .put("text_tokens", text.size)
      .put("total_ms", ms(t0))
  }

  // ------------------------------------------------------------------ speech

  /**
   * Speaks [text]: 24 kHz mono chunks go to [onPcm] (on the codec's thread) as they are made,
   * about one a second of speech. [stop] is polled once per 80 ms frame. Returns the timings.
   */
  fun synthesize(
    text: String,
    system: String = TTS_SYSTEM,
    seed: Long = 0,
    stop: () -> Boolean = { false },
    onPcm: (FloatArray) -> Unit = {},
  ): JSONObject {
    val gen = generator ?: error("The LFM3 Omni voice is not loaded.")
    val lmRunner = lm!!
    val d = depth!!
    val c = codec!!
    val t0 = System.nanoTime()
    val prompt = "<|startoftext|><|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n$text<|im_end|>\n" +
      "<|im_start|>assistant\n<think></think><|audio_start|>"
    val ids = tokenizer!!.encode(prompt)
    val rows = ids.map { lmRunner.embedToken(it) }
    c.reset()
    val samples = AtomicLong()
    val firstPcm = AtomicLong(-1)
    c.sink = { pcm ->
      if (pcm.isNotEmpty()) {
        firstPcm.compareAndSet(-1, System.nanoTime())
        samples.addAndGet(pcm.size.toLong())
        onPcm(pcm)
      }
    }
    val depth0 = d.ns
    val lm0 = lmRunner.decodeNs
    val frame0 = frame!!.graph.ns
    val codec0 = c.graph.ns
    // 12.5 frames a second; a generous cap from the text's length so a runaway answer still ends
    val maxSlots = minOf(MAX_FRAMES, (12.5 * (text.length * 0.15 + 5.0)).toInt())
    val listener = object : SpeechGenerator.Listener {
      override fun onFrame(codes: IntArray) = c.push(codes)
    }
    val result = try {
      gen.generate(rows, SpeechGenerator.Mode.AUDIO, explicitTextOnly = false, maxNewTokens = maxSlots,
        sampling = Sampling(), rng = Rng(seed), listener = listener, stop = stop, depth = d)
    } finally {
      runCatching { c.finish() }
    }
    val wallNs = System.nanoTime() - t0
    val frames = result.frames.size
    val audioS = samples.get() / SAMPLE_RATE.toDouble()
    val genNs = wallNs - result.prefillNs
    return JSONObject()
      .put("depth_accel", depthName)
      .put("chars", text.length)
      .put("prompt_tokens", ids.size)
      .put("frames", frames)
      .put("audio_s", audioS)
      .put("wall_ms", wallNs / 1e6)
      .put("prefill_ms", result.prefillNs / 1e6)
      .put("first_pcm_ms", if (firstPcm.get() < 0) -1.0 else (firstPcm.get() - t0) / 1e6)
      // seconds of compute per second of speech: everything after the prompt, as the model card counts it
      .put("rtf", if (audioS > 0) genNs / 1e9 / audioS else -1.0)
      .put("depth_ms_per_frame", if (frames > 0) (d.ns - depth0) / 1e6 / frames else -1.0)
      .put("lm_ms_per_frame", if (frames > 0) (lmRunner.decodeNs - lm0) / 1e6 / frames else -1.0)
      .put("frame_embed_ms_per_frame", if (frames > 0) (frame!!.graph.ns - frame0) / 1e6 / frames else -1.0)
      .put("codec_ms", (c.graph.ns - codec0) / 1e6)
      .put("finished", result.finished)
      .put("stopped", result.stopped)
  }

  /**
   * Speaks [text] silently with the depth decoder on the GPU and on the CPU, keeps the faster
   * one loaded and remembers it for this phone. Returns both measurements.
   */
  fun chooseDepth(dir: File, text: String): JSONObject {
    val out = JSONObject()
    var best: String? = null
    var bestRtf = Double.MAX_VALUE
    for (name in DEPTH_ACCELS) {
      try {
        ensureSpeech(dir, name)
        val placed = load.optString("depth_${name}_accel")
        if (name != "cpu" && placed.contains("fallback")) {
          out.put(name, JSONObject().put("error", load.optString("depth_${name}_error")))
          continue
        }
        val r = synthesize(text)
        out.put(name, r)
        val rtf = r.getDouble("rtf")
        if (rtf > 0 && rtf < bestRtf) {
          bestRtf = rtf
          best = name
        }
      } catch (e: Exception) {
        Log.w(TAG, "measuring the depth decoder on $name failed: $e")
        out.put(name, JSONObject().put("error", "${e.javaClass.simpleName}: ${e.message}".take(300)))
      }
    }
    val choice = best ?: "cpu"
    ensureSpeech(dir, choice)
    runCatching { choiceFile.writeText(choice) }
    return out.put("chosen", choice)
  }

  override fun close() {
    runCatching { depth?.close() }
    runCatching { frame?.close() }
    runCatching { codec?.close() }
    runCatching { audio?.close() }
    runCatching { lm?.close() }
    depth = null; frame = null; codec = null; audio = null; lm = null; generator = null; depthName = null
  }

  private class Section(val begin: Long, val end: Long, val sha256: String)

  companion object {
    const val TAG = "Lfm3"
    const val SAMPLE_RATE = 24000
    const val THREADS = 4
    const val BUNDLE_BYTES = 3_226_750_192L
    const val DEPTH_FRAME2 = "LFM3-Omni-2B_depth_frame2_f32.tflite"
    const val FRAME = "LFM3-Omni-2B_frame_embed_f32.tflite"
    const val CODEC = "LFM3-Omni-2B_codec_decoder_f12_f32.tflite"
    const val WINDOW = "codec_window_f32.npy"
    const val TTS_SYSTEM = "Perform TTS in American English using a female voice."
    const val ASR_SYSTEM = "Perform ASR in English."

    /** Tried in this order by [chooseDepth]; the first is the default before anything is measured. */
    val DEPTH_ACCELS = listOf("gpu16", "cpu")
    const val DEFAULT_DEPTH = "gpu16"
    private const val MAX_TEXT_TOKENS = 256
    private const val MAX_FRAMES = 750

    /** The section table of the bundle (runner/bundle_sections.json of the model repository). */
    private val SECTIONS = mapOf(
      "tokenizer" to Section(49152, 2623427, "00b70753b3d704e0b4a50ad259049b5c3a21764bd0b956030b594640591c78df"),
      "decoder" to Section(2637824, 1793140336, "a71be337df6dee4abe02a245ca3de3ad225d5700593cb77cb75131b45c2151d1"),
      "embedder" to Section(1793146880, 2056829088, "a6e228188eaf8dab5937168e1725f0d2ac7a75d0ef15845992546337c794194a"),
      "audio" to Section(2056830976, 2521933164, "cb411308b21ba1cf65162f85ead010325c0a3316cc865f5c330f7548040ce5bf"),
    )
    private val PREFILL = intArrayOf(1024, 256, 64, 16, 4, 1)
    private val STATE: List<String> =
      listOf(0, 1, 11, 13, 15, 17, 19, 21, 23, 3, 5, 7, 9).map { "kv_cache_c_$it" } +
        listOf(10, 12, 14, 16, 18, 2, 20, 22, 4, 6, 8).map { "kv_cache_k_$it" } +
        listOf(10, 12, 14, 16, 18, 2, 20, 22, 4, 6, 8).map { "kv_cache_v_$it" }

    private fun ms(sinceNs: Long) = (System.nanoTime() - sinceNs) / 1e6

    /** The float32 values of a NumPy `.npy` file (version 1 or 2 header). */
    fun readWindow(file: File): FloatArray {
      val bytes = file.readBytes()
      val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
      check(bytes.size > 12 && bytes[0] == 0x93.toByte() && bytes[1] == 'N'.code.toByte()) { "${file.name} is not a .npy file" }
      val major = bytes[6].toInt()
      val start = if (major == 1) 10 + (b.getShort(8).toInt() and 0xffff) else 12 + b.getInt(8)
      b.position(start)
      return FloatArray(b.remaining() / 4) { b.getFloat() }
    }

    /** Copies [size] bytes from [src] at [begin] into [dst]; returns their SHA-256 (hex). */
    private fun copyRange(src: File, begin: Long, size: Long, dst: File): String {
      val md = MessageDigest.getInstance("SHA-256")
      val tmp = File(dst.path + ".part")
      RandomAccessFile(src, "r").use { raf ->
        raf.seek(begin)
        tmp.outputStream().buffered(1 shl 20).use { out ->
          val buf = ByteArray(1 shl 20)
          var left = size
          while (left > 0) {
            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            check(n > 0) { "short read of ${src.name}" }
            out.write(buf, 0, n)
            md.update(buf, 0, n)
            left -= n
          }
        }
      }
      val magic = ByteArray(4)
      RandomAccessFile(tmp, "r").use { it.seek(4); it.readFully(magic) }
      check(String(magic, Charsets.US_ASCII) == "TFL3") { "${dst.name}: not a TFLite flatbuffer" }
      check(tmp.renameTo(dst)) { "rename ${tmp.name}" }
      return md.digest().joinToString("") { "%02x".format(it) }
    }
  }
}
