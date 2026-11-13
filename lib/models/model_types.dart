/// Downloadable on-device models: what exists, and the state of each one.
///
/// CONTRACT FILE — owned by the orchestrator. The catalogue itself is in
/// `model_catalog.dart`; the implementation of [ModelManager] is in
/// `model_manager_impl.dart`.
library;

import 'dart:async';

/// What a model is used for.
enum ModelKind {
  /// Speech to text.
  stt,

  /// Text to speech.
  tts,

  /// Unused by catalogue entries: a model that does both jobs is listed as
  /// two entries (its recognition part and its voice part, see
  /// [ModelSpec.requires]) so each can be downloaded on its own.
  omni,
}

/// The native runtime a model needs. Engines switch on this.
enum ModelRuntime {
  /// sherpa-onnx offline TTS, Piper/VITS layout.
  sherpaPiper,

  /// sherpa-onnx offline TTS, Kokoro layout.
  sherpaKokoro,

  /// sherpa-onnx offline recogniser, Moonshine layout.
  sherpaMoonshine,

  /// sherpa-onnx offline recogniser, Whisper layout.
  sherpaWhisper,

  /// Gemma on LiteRT-LM through the Transcription SDK (Android only).
  litertGemma,

  /// LFM3 Omni recognition on LiteRT graphs (Android only).
  litertLfm3,

  /// LFM3 Omni speech output on LiteRT graphs (Android only). Needs the
  /// recognition entry's model file too: both share the language model.
  litertLfm3Voice,

  /// No runtime in this build.
  none,
}

/// One file to fetch for a model.
class ModelFile {
  const ModelFile({
    required this.url,
    required this.size,
    required this.sha256,
    required this.path,
    this.extract = false,
  });

  /// Direct download URL. Must support HTTP Range for resume (if the server
  /// ignores Range the download restarts from zero, which is also handled).
  final String url;

  /// Exact size in bytes.
  final int size;

  /// Lower-case hex SHA-256 of the downloaded bytes.
  final String sha256;

  /// File name relative to the model's folder (no `..`, no leading `/`).
  /// For an archive this is the temporary archive name.
  final String path;

  /// True for a `.tar.bz2` archive that is unpacked into the model's folder
  /// after verification and then deleted.
  final bool extract;
}

/// A catalogue entry.
class ModelSpec {
  const ModelSpec({
    required this.id,
    required this.name,
    required this.kind,
    required this.runtime,
    required this.summary,
    this.languages = 'English',
    this.files = const [],
    this.unavailableReason,
    this.params = const {},
    this.requires = const [],
    this.workingBytes = 0,
    this.note,
    this.languageCodes = const {},
    this.writesText = false,
  });

  /// For a voice: the two-letter codes of the languages it can pronounce.
  /// Empty means unknown.
  final Set<String> languageCodes;

  /// True for a language model that can also write text, and so can act as
  /// the voice companion: word progress updates and turn Hermes's reply
  /// into a spoken script.
  final bool writesText;

  /// Stable id, also the folder name: `[a-z0-9._-]+`.
  final String id;
  final String name;
  final ModelKind kind;
  final ModelRuntime runtime;

  /// One line for the Models screen.
  final String summary;

  /// Human-readable language coverage.
  final String languages;
  final List<ModelFile> files;

  /// When non-null the model cannot be downloaded or used in this build;
  /// the text says why and is shown on the Models screen.
  final String? unavailableReason;

  /// Runtime-specific settings (file names inside the folder, sample rate,
  /// speaker id...). Read by the engine for [runtime].
  final Map<String, Object> params;

  /// Ids of other models that must be installed before this one can be
  /// used (it reads their files). The Models screen offers to fetch them.
  final List<String> requires;

  /// Extra storage the runtime writes next to the model on first use
  /// (unpacked parts, caches), on top of the download.
  final int workingBytes;

  /// An honest caveat shown on the Models screen (speed, language limits).
  final String? note;

  bool get available => unavailableReason == null;

  /// Total bytes to download.
  int get downloadBytes => files.fold(0, (sum, f) => sum + f.size);
}

enum ModelPhase {
  notInstalled,

  /// Bytes are arriving.
  downloading,

  /// Stopped by the user or by an error with partial data kept; resumable.
  paused,

  /// Checking checksums.
  verifying,

  /// Unpacking an archive.
  unpacking,

  installed,
}

/// The state of one model on this phone.
class ModelStatus {
  const ModelStatus({
    this.phase = ModelPhase.notInstalled,
    this.receivedBytes = 0,
    this.totalBytes = 0,
    this.error,
  });

  final ModelPhase phase;

  /// Bytes on disk for this model's download so far (all files).
  final int receivedBytes;
  final int totalBytes;

  /// Why the last attempt stopped, in words a person can act on. Cleared
  /// when a new attempt starts.
  final String? error;

  double get progress =>
      totalBytes <= 0 ? 0 : (receivedBytes / totalBytes).clamp(0.0, 1.0);

  bool get busy =>
      phase == ModelPhase.downloading ||
      phase == ModelPhase.verifying ||
      phase == ModelPhase.unpacking;

  ModelStatus copyWith({
    ModelPhase? phase,
    int? receivedBytes,
    int? totalBytes,
    String? error,
    bool clearError = false,
  }) => ModelStatus(
    phase: phase ?? this.phase,
    receivedBytes: receivedBytes ?? this.receivedBytes,
    totalBytes: totalBytes ?? this.totalBytes,
    error: clearError ? null : (error ?? this.error),
  );
}

/// Downloads, verifies, stores and deletes models.
///
/// All state lives on disk under one root folder, so it survives restarts:
/// `<root>/<modelId>/` holds the model's files, an `.installed` marker written
/// last, and `<file>.part` for a download in progress.
abstract class ModelManager {
  /// Every catalogue entry, in display order.
  List<ModelSpec> get catalog;

  /// Current status of every model, keyed by id. Always has an entry for
  /// every catalogue id once [init] has completed.
  Map<String, ModelStatus> get statuses;

  /// Emits the whole status map after every change (broadcast).
  Stream<Map<String, ModelStatus>> get changes;

  /// Scans the disk: installed models are found, partial downloads show as
  /// [ModelPhase.paused] with their byte count. Call once at startup.
  Future<void> init();

  /// Starts or resumes a download. Completes when the model is installed, or
  /// when it stops (cancel, error): never throws; the outcome is in
  /// [statuses]. No-op when already installed or already running.
  Future<void> download(String id);

  /// Stops an active download, keeping partial data for resume.
  Future<void> cancel(String id);

  /// Removes the model and any partial data.
  Future<void> delete(String id);

  /// Absolute folder of an installed model, or null when not installed.
  String? installedPath(String id);

  ModelSpec? spec(String id);

  Future<void> dispose();
}
