/// CONTRACT FILE — owned by the orchestrator.
library;

/// The user's choice on the Settings screen ("Voice route").
enum VoiceRoutePreference {
  /// Hermes voice when the server has it, on-device otherwise.
  automatic,

  /// Audio never leaves the phone; only text is sent.
  onDevice,

  /// Hermes voice only; fall back to text chat if the server has none.
  hermes,
}

/// Everything persisted in plain preferences. The API key is NOT here; it
/// lives in [ApiKeyStore] (secure storage).
class AppSettings {
  const AppSettings({
    this.serverUrl,
    this.voiceRoute = VoiceRoutePreference.automatic,
    this.handsFree = true,
    this.interruptBySpeaking = true,
    this.keepScreenAwake = false,
    this.spokenLanguage,
    this.sttModelId,
    this.ttsModelId,
    this.narrateThinking = true,
    this.rewriteReplies = true,
  });

  /// Let the on-device language model (when one is installed) word the
  /// spoken updates and rewrite Hermes's replies for listening. Off: replies
  /// are read as written and the updates are stock lines.
  final bool rewriteReplies;

  /// Normalised base URL such as `http://192.168.20.166:8642`, or null when
  /// the user has never connected.
  final String? serverUrl;
  final VoiceRoutePreference voiceRoute;

  /// After Hermes finishes speaking, start listening again automatically.
  final bool handsFree;

  /// Talking over Hermes stops the reply (not implemented in milestone 1;
  /// tap-to-interrupt always works).
  final bool interruptBySpeaking;

  /// Hold a wakelock while a voice session is active.
  final bool keepScreenAwake;

  /// BCP-47 tag such as `en-US`, or null for "Auto-detect" (system default).
  final String? spokenLanguage;

  /// Catalogue id of the downloaded model used for speech recognition, or
  /// null for the phone's built-in recogniser.
  final String? sttModelId;

  /// Catalogue id of the downloaded voice, or null for the phone's built-in
  /// text-to-speech.
  final String? ttsModelId;

  /// While Hermes is working, say short holding lines and what it is doing.
  final bool narrateThinking;

  AppSettings copyWith({
    String? serverUrl,
    bool clearServerUrl = false,
    VoiceRoutePreference? voiceRoute,
    bool? handsFree,
    bool? interruptBySpeaking,
    bool? keepScreenAwake,
    String? spokenLanguage,
    bool clearSpokenLanguage = false,
    String? sttModelId,
    bool clearSttModelId = false,
    String? ttsModelId,
    bool clearTtsModelId = false,
    bool? narrateThinking,
    bool? rewriteReplies,
  }) {
    return AppSettings(
      serverUrl: clearServerUrl ? null : (serverUrl ?? this.serverUrl),
      voiceRoute: voiceRoute ?? this.voiceRoute,
      handsFree: handsFree ?? this.handsFree,
      interruptBySpeaking: interruptBySpeaking ?? this.interruptBySpeaking,
      keepScreenAwake: keepScreenAwake ?? this.keepScreenAwake,
      spokenLanguage: clearSpokenLanguage
          ? null
          : (spokenLanguage ?? this.spokenLanguage),
      sttModelId: clearSttModelId ? null : (sttModelId ?? this.sttModelId),
      ttsModelId: clearTtsModelId ? null : (ttsModelId ?? this.ttsModelId),
      narrateThinking: narrateThinking ?? this.narrateThinking,
      rewriteReplies: rewriteReplies ?? this.rewriteReplies,
    );
  }

  Map<String, dynamic> toJson() => {
    'serverUrl': serverUrl,
    'voiceRoute': voiceRoute.name,
    'handsFree': handsFree,
    'interruptBySpeaking': interruptBySpeaking,
    'keepScreenAwake': keepScreenAwake,
    'spokenLanguage': spokenLanguage,
    'sttModelId': sttModelId,
    'ttsModelId': ttsModelId,
    'narrateThinking': narrateThinking,
    'rewriteReplies': rewriteReplies,
  };

  factory AppSettings.fromJson(Map<String, dynamic> json) {
    return AppSettings(
      serverUrl: json['serverUrl'] as String?,
      voiceRoute: VoiceRoutePreference.values.firstWhere(
        (v) => v.name == json['voiceRoute'],
        orElse: () => VoiceRoutePreference.automatic,
      ),
      handsFree: json['handsFree'] as bool? ?? true,
      interruptBySpeaking: json['interruptBySpeaking'] as bool? ?? true,
      keepScreenAwake: json['keepScreenAwake'] as bool? ?? false,
      spokenLanguage: json['spokenLanguage'] as String?,
      sttModelId: json['sttModelId'] as String?,
      ttsModelId: json['ttsModelId'] as String?,
      narrateThinking: json['narrateThinking'] as bool? ?? true,
      rewriteReplies: json['rewriteReplies'] as bool? ?? true,
    );
  }
}

/// Plain-preferences persistence for [AppSettings].
abstract class SettingsStore {
  Future<AppSettings> load();
  Future<void> save(AppSettings settings);
}

/// Secure persistence for the Hermes API key.
abstract class ApiKeyStore {
  Future<String?> read();

  /// Null or empty deletes the stored key.
  Future<void> write(String? key);
}
