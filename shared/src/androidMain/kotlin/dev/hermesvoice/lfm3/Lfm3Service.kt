package dev.hermesvoice.lfm3

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * The one LFM3 Omni engine of the process, with its two threads: every model call runs on
 * [engineThread] (recognition and speech share the language model, so they take turns), and
 * playback runs on [playThread] so making speech never waits for the speaker.
 *
 * Speech is streamed: audio is written to the speaker in the chunks the codec produces (about a
 * second each) while later frames are still being generated. When the phone makes speech slower
 * than real time, playback of a sentence is held back just long enough that it should not run
 * dry in the middle (see [Playback]).
 */
object Lfm3Service {
  private const val TAG = "Lfm3"
  private val engineThread: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "lfm3-engine") }
  private val playThread: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "lfm3-play") }

  private var engine: Lfm3Engine? = null
  private var engineKey: String? = null
  private var speechDir: File? = null
  private val depthOptions by lazy { deviceDepthOptions() }

  private val lock = Any()
  private var current: Job? = null
  private val prefetched = LinkedHashMap<String, Job>()
  @Volatile private var track: AudioTrack? = null

  /** One sentence being made: its audio chunks in order, then an empty array as the end mark. */
  private class Job(val text: String, val system: String) {
    val chunks = LinkedBlockingQueue<FloatArray>()
    @Volatile var cancelled = false
    @Volatile var genStartNs = -1L
    @Volatile var stats: JSONObject? = null
    @Volatile var error: Throwable? = null
  }

  private fun <T> onEngine(block: () -> T): T = try {
    engineThread.submit(java.util.concurrent.Callable { block() }).get()
  } catch (e: java.util.concurrent.ExecutionException) {
    throw e.cause ?: e
  }

  private fun speedFile(workDir: File) = File(workDir, "speed.json")

  /**
   * Loads what is asked for (blocking; call off the main thread). Phones with more memory
   * measure GPU and CPU on first speech load; memory-constrained phones use CPU directly.
   * Returns the load record.
   */
  fun load(bundle: File, workDir: File, speech: File?, recognition: Boolean): JSONObject = onEngine {
    val key = bundle.absolutePath
    if (engine == null || engineKey != key) {
      engine?.close()
      workDir.mkdirs()
      engine = Lfm3Engine(bundle, workDir)
      engineKey = key
    }
    val e = engine!!
    val t0 = System.nanoTime()
    if (recognition) e.ensureRecognition()
    if (speech != null) {
      speechDir = speech
      if (depthOptions.size == 1) {
        e.ensureSpeech(speech, "cpu")
      } else if (e.savedDepthChoice() == null) {
        val measured = e.chooseDepth(speech, CALIBRATION_TEXT, depthOptions)
        Log.i(TAG, "depth decoder choice: $measured")
        e.load.put("depth_choice", measured)
        saveSpeed(workDir, measured.optJSONObject(measured.optString("chosen")))
      } else {
        e.ensureSpeech(speech)
      }
    }
    e.load.put("call_ms", (System.nanoTime() - t0) / 1e6)
    Log.i(TAG, "load: ${e.load}")
    JSONObject(e.load.toString())
  }

  /** The last measured speech speed on this phone (written after every spoken sentence), or null. */
  fun speed(workDir: File): JSONObject? = runCatching { JSONObject(speedFile(workDir).readText()) }.getOrNull()

  private fun saveSpeed(workDir: File?, stats: JSONObject?) {
    if (workDir == null || stats == null || stats.optDouble("rtf", -1.0) <= 0 || stats.optBoolean("stopped")) return
    // very short sentences are dominated by the lead-in; they do not describe the phone
    if (stats.optDouble("audio_s") < 1.5) return
    runCatching {
      speedFile(workDir).writeText(
        JSONObject().put("rtf", stats.getDouble("rtf")).put("depth_accel", stats.optString("depth_accel")).toString()
      )
    }
  }

  fun transcribe(pcm16le: ByteArray, sampleRate: Int, system: String): JSONObject {
    val shorts = ByteBuffer.wrap(pcm16le).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    var pcm = FloatArray(shorts.remaining()) { shorts.get(it) / 32768f }
    if (sampleRate != 16000) pcm = resample(pcm, sampleRate, 16000)
    return onEngine {
      val e = engine ?: error("LFM3 Omni is not loaded.")
      e.transcribe(pcm, system).also { Log.i(TAG, "transcribe: $it") }
    }
  }

  /** Measure the safe depth decoder placements on [text]; the faster one stays loaded. */
  fun benchmark(text: String, workDir: File): JSONObject = onEngine {
    val e = engine ?: error("LFM3 Omni is not loaded.")
    val dir = speechDir ?: error("The LFM3 Omni voice is not loaded.")
    e.chooseDepth(dir, text, depthOptions).also {
      Log.i(TAG, "benchmark: $it")
      saveSpeed(workDir, it.optJSONObject(it.optString("chosen")))
    }
  }

  private fun start(job: Job, workDir: File?) {
    engineThread.execute {
      try {
        if (!job.cancelled) {
          val e = engine ?: error("LFM3 Omni is not loaded.")
          check(e.speechLoaded) { "The LFM3 Omni voice is not loaded." }
          job.genStartNs = System.nanoTime()
          val stats = e.synthesize(job.text, job.system, seed = job.text.hashCode().toLong(), stop = { job.cancelled }) { pcm ->
            if (!job.cancelled) job.chunks.put(pcm)
          }
          job.stats = stats
          Log.i(TAG, "speak: $stats")
          saveSpeed(workDir, stats)
        }
      } catch (t: Throwable) {
        Log.w(TAG, "speech failed: $t")
        job.error = t
      } finally {
        job.chunks.put(END)
      }
    }
  }

  /** Starts making [text] now so that a later [speak] of the same text starts sooner. */
  fun prefetch(text: String, system: String, workDir: File?) {
    synchronized(lock) {
      if (current?.text == text || prefetched.containsKey(text) || prefetched.size >= 2) return
      prefetched[text] = Job(text, system).also { start(it, workDir) }
    }
  }

  /**
   * Speaks [text] and returns its timings when the last sample has played, or as soon as [stop]
   * is called (blocking; call off the main thread). [silent] makes the speech without playing it.
   */
  fun speak(
    text: String,
    system: String,
    workDir: File?,
    silent: Boolean = false,
    onPlaybackStarted: (() -> Unit)? = null,
  ): JSONObject {
    val called = System.nanoTime()
    val job = synchronized(lock) {
      val ready = prefetched.remove(text)
      // anything else that was prefetched is for a sentence that is no longer next
      for (j in prefetched.values) j.cancelled = true
      prefetched.clear()
      (ready ?: Job(text, system).also { start(it, workDir) }).also { current = it }
    }
    val played = try {
      playThread.submit(java.util.concurrent.Callable { Playback(job, called, silent, onPlaybackStarted).run() }).get()
    } catch (e: java.util.concurrent.ExecutionException) {
      throw e.cause ?: e
    } finally {
      synchronized(lock) { if (current === job) current = null }
    }
    job.error?.let { if (!job.cancelled) throw it }
    val out = job.stats?.let { JSONObject(it.toString()) } ?: JSONObject()
    for (k in played.keys()) out.put(k, played.get(k))
    return out.put("cancelled", job.cancelled)
  }

  /** Stops the sentence being spoken and drops everything prefetched. Returns at once. */
  fun stop() {
    synchronized(lock) {
      current?.cancelled = true
      for (j in prefetched.values) j.cancelled = true
      prefetched.clear()
    }
    runCatching {
      track?.let {
        it.pause()
        it.flush()
      }
    }
  }

  fun unload() {
    stop()
    onEngine {
      engine?.close()
      engine = null
      engineKey = null
    }
  }

  /**
   * Plays one job. The speaker is started once enough audio is in hand: at once when speech is
   * made faster than it plays; otherwise after `length x (1 - 1 / rtf)` seconds of it exist, the
   * head start that lets the rest arrive in time (length is guessed from the text, rtf measured
   * on this sentence so far). The wait is capped so a very slow phone still starts speaking.
   */
  private class Playback(
    private val job: Job,
    private val called: Long,
    private val silent: Boolean,
    private val onPlaybackStarted: (() -> Unit)?,
  ) {
    fun run(): JSONObject {
      val out = JSONObject()
      val estimate = maxOf(1.5, job.text.length * SECONDS_PER_CHAR)
      val held = ArrayList<FloatArray>()
      var heldSamples = 0L
      var ended = false
      // ---- hold back
      while (!job.cancelled && !ended) {
        val chunk = job.chunks.poll(20, TimeUnit.MILLISECONDS) ?: continue
        if (chunk.isEmpty()) {
          ended = true
          break
        }
        held.add(chunk)
        heldSamples += chunk.size
        val heldS = heldSamples / RATE.toDouble()
        val rtf = (System.nanoTime() - job.genStartNs) / 1e9 / heldS
        val need = if (rtf <= 1.02) 0.0 else minOf(MAX_HOLD_S, estimate * (1.0 - 1.0 / rtf))
        if (heldS >= need) break
      }
      out.put("held_s", heldSamples / RATE.toDouble())
      if (job.cancelled || silent) {
        if (silent) while (!ended && !job.cancelled) ended = job.chunks.take().isEmpty()
        return out
      }
      if (heldSamples == 0L) return out
      // ---- play
      val t = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
          .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(maxOf(
          AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), RATE * 4))
        .build()
      track = t
      var written = 0L
      var firstSoundNs = -1L
      fun detectPlaybackStart() {
        if (firstSoundNs < 0 && t.playbackHeadPosition > 0) {
          firstSoundNs = System.nanoTime()
          onPlaybackStarted?.invoke()
        }
      }
      try {
        // Playback already has its lead-in buffered above. A short utterance can
        // end before it fills AudioTrack's default one-second start threshold.
        t.setStartThresholdInFrames(minOf(t.startThresholdInFrames.toLong(), heldSamples, (RATE / 10).toLong()).toInt())
        t.play()
        fun write(chunk: FloatArray) {
          var off = 0
          while (off < chunk.size && !job.cancelled) {
            val n = t.write(chunk, off, minOf(chunk.size - off, RATE / 10), AudioTrack.WRITE_BLOCKING)
            if (n <= 0) break
            off += n
            written += n
            detectPlaybackStart()
          }
        }
        for (c in held) write(c)
        while (!job.cancelled && !ended) {
          val chunk = job.chunks.poll(20, TimeUnit.MILLISECONDS)
          detectPlaybackStart()
          if (chunk == null) continue
          if (chunk.isEmpty()) ended = true else write(chunk)
        }
        // let what was written play out
        val t0 = System.nanoTime()
        while (!job.cancelled && t.playbackHeadPosition < written && System.nanoTime() - t0 < 10_000_000_000L) {
          detectPlaybackStart()
          Thread.sleep(5)
        }
        if (!job.cancelled) detectPlaybackStart()
        out.put("underruns", t.underrunCount)
      } finally {
        track = null
        runCatching { t.pause(); t.flush() }
        t.release()
      }
      out.put("played_s", written / RATE.toDouble())
      out.put("first_sound_ms", if (firstSoundNs < 0) -1.0 else (firstSoundNs - called) / 1e6)
      return out
    }
  }

  private fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
    if (from == to || x.isEmpty()) return x
    val n = (x.size.toLong() * to / from).toInt()
    return FloatArray(n) { i ->
      val p = i.toDouble() * from / to
      val a = p.toInt().coerceAtMost(x.size - 1)
      val b = (a + 1).coerceAtMost(x.size - 1)
      val f = (p - a).toFloat()
      x[a] * (1 - f) + x[b] * f
    }
  }

  private val END = FloatArray(0)
  private const val RATE = Lfm3Engine.SAMPLE_RATE
  /** Speech length guessed from the text, for the hold-back rule. */
  private const val SECONDS_PER_CHAR = 0.065
  private const val MAX_HOLD_S = 12.0
  const val CALIBRATION_TEXT = "Checking how fast this phone can speak."
}
