package dev.hermesvoice.models

import kotlinx.coroutines.flow.StateFlow

/** Downloadable on-device models: what exists, and the state of each one. */

/** What a model is used for. */
enum class ModelKind {
    /** Speech to text. */
    stt,

    /** Text to speech. */
    tts,

    /**
     * Unused by catalogue entries: a model that does both jobs is listed as
     * two entries (its recognition part and its voice part, see
     * [ModelSpec.requires]) so each can be downloaded on its own.
     */
    omni,
}

/** The native runtime a model needs. Engines switch on this. */
enum class ModelRuntime {
    /** sherpa-onnx offline TTS, Piper/VITS layout. */
    sherpaPiper,

    /** sherpa-onnx offline TTS, Kokoro layout. */
    sherpaKokoro,

    /** sherpa-onnx offline recogniser, Moonshine layout. */
    sherpaMoonshine,

    /** sherpa-onnx offline recogniser, Whisper layout. */
    sherpaWhisper,

    /** Gemma on LiteRT-LM through the Transcription SDK (Android only). */
    litertGemma,

    /** LFM3 Omni recognition on LiteRT graphs (Android only). */
    litertLfm3,

    /**
     * LFM3 Omni speech output on LiteRT graphs (Android only). Needs the
     * recognition entry's model file too: both share the language model.
     */
    litertLfm3Voice,

    /** No runtime in this build. */
    none,
}

/** One file to fetch for a model. */
data class ModelFile(
    /**
     * Direct download URL. Must support HTTP Range for resume (if the server
     * ignores Range the download restarts from zero, which is also handled).
     */
    val url: String,
    /** Exact size in bytes. */
    val size: Long,
    /** Lower-case hex SHA-256 of the downloaded bytes. */
    val sha256: String,
    /**
     * File name relative to the model's folder (no `..`, no leading `/`).
     * For an archive this is the temporary archive name.
     */
    val path: String,
    /**
     * True for a `.tar.bz2` archive that is unpacked into the model's folder
     * after verification and then deleted.
     */
    val extract: Boolean = false,
)

/** A catalogue entry. */
data class ModelSpec(
    /** Stable id, also the folder name: `[a-z0-9._-]+`. */
    val id: String,
    val name: String,
    val kind: ModelKind,
    val runtime: ModelRuntime,
    /** One line for the Models screen. */
    val summary: String,
    /** Human-readable language coverage. */
    val languages: String = "English",
    val files: List<ModelFile> = emptyList(),
    /**
     * When non-null the model cannot be downloaded or used in this build;
     * the text says why and is shown on the Models screen.
     */
    val unavailableReason: String? = null,
    /**
     * Runtime-specific settings (file names inside the folder, sample rate,
     * speaker id...). Read by the engine for [runtime].
     */
    val params: Map<String, Any> = emptyMap(),
    /**
     * Ids of other models that must be installed before this one can be
     * used (it reads their files). The Models screen offers to fetch them.
     */
    val requires: List<String> = emptyList(),
    /**
     * Extra storage the runtime writes next to the model on first use
     * (unpacked parts, caches), on top of the download.
     */
    val workingBytes: Long = 0,
    /** An honest caveat shown on the Models screen (speed, language limits). */
    val note: String? = null,
    /**
     * For a voice: the two-letter codes of the languages it can pronounce.
     * Empty means unknown.
     */
    val languageCodes: Set<String> = emptySet(),
    /**
     * True for a language model that can also write text, and so can act as
     * the voice companion: word progress updates and turn Hermes's reply
     * into a spoken script.
     */
    val writesText: Boolean = false,
) {
    val available: Boolean get() = unavailableReason == null

    /** Total bytes to download. */
    val downloadBytes: Long get() = files.fold(0L) { sum, f -> sum + f.size }
}

enum class ModelPhase {
    notInstalled,

    /** Bytes are arriving. */
    downloading,

    /** Stopped by the user or by an error with partial data kept; resumable. */
    paused,

    /** Checking checksums. */
    verifying,

    /** Unpacking an archive. */
    unpacking,

    installed,
}

/** The state of one model on this phone. */
data class ModelStatus(
    val phase: ModelPhase = ModelPhase.notInstalled,
    /** Bytes on disk for this model's download so far (all files). */
    val receivedBytes: Long = 0,
    val totalBytes: Long = 0,
    /**
     * Why the last attempt stopped, in words a person can act on. Cleared
     * when a new attempt starts.
     */
    val error: String? = null,
) {
    val progress: Double
        get() = if (totalBytes <= 0) 0.0 else (receivedBytes.toDouble() / totalBytes).coerceIn(0.0, 1.0)

    val busy: Boolean
        get() = phase == ModelPhase.downloading ||
            phase == ModelPhase.verifying ||
            phase == ModelPhase.unpacking
}

/**
 * Downloads, verifies, stores and deletes models.
 *
 * All state lives on disk under one root folder, so it survives restarts:
 * `<root>/<modelId>/` holds the model's files, an `.installed` marker written
 * last, and `<file>.part` for a download in progress.
 */
interface ModelManager {
    /** Every catalogue entry, in display order. */
    val catalog: List<ModelSpec>

    /**
     * Current status of every model, keyed by id. Always has an entry for
     * every catalogue id once [init] has completed. Emits the whole map after
     * every change.
     */
    val statuses: StateFlow<Map<String, ModelStatus>>

    /**
     * Scans the disk: installed models are found, partial downloads show as
     * [ModelPhase.paused] with their byte count. Call once at startup.
     */
    suspend fun init()

    /**
     * Starts or resumes a download. Returns when the model is installed, or
     * when it stops (cancel, error): never throws; the outcome is in
     * [statuses]. No-op when already installed or already running.
     */
    suspend fun download(id: String)

    /** Stops an active download, keeping partial data for resume. */
    suspend fun cancel(id: String)

    /** Removes the model and any partial data. */
    suspend fun delete(id: String)

    /** Absolute folder of an installed model, or null when not installed. */
    fun installedPath(id: String): String?

    fun spec(id: String): ModelSpec?

    suspend fun dispose()
}
