/// The on-device language model that sits between Hermes and the voice.
///
/// It is the same model that listens (Gemma on LiteRT-LM today; any omni
/// model such as LFM later): besides transcribing the user it writes the
/// short spoken updates while Hermes works, and turns Hermes's written reply
/// into a script a voice can read.
///
/// This file is the contract; `gemma_companion.dart` is the Android engine.
library;

class CompanionRequest {
  const CompanionRequest({
    required this.prompt,
    this.system,
    this.maxTokens = 256,
    this.temperature = 0.4,
  });

  /// Standing instructions for this one request.
  final String? system;
  final String prompt;
  final int maxTokens;
  final double temperature;
}

class CompanionException implements Exception {
  const CompanionException(this.message);
  final String message;

  @override
  String toString() => 'CompanionException: $message';
}

/// A small text-generating model running on the phone.
///
/// One request runs at a time: starting a new one cancels the one in flight,
/// because the newest question (the reply is ready) always matters more than
/// the older one (a progress update).
abstract class CompanionModel {
  /// Stable id, e.g. `gemma-4-e2b`.
  String get id;

  /// Label for UI.
  String get label;

  /// Loads the model. Returns false when it cannot run on this device. Safe
  /// to call repeatedly; cheap once loaded.
  Future<bool> prepare();

  /// Generates text for [request] as deltas. Errors are stream errors of
  /// type [CompanionException]. Cancelling the subscription stops generation.
  Stream<String> generate(CompanionRequest request);

  /// Stops any generation in flight.
  Future<void> cancel();

  Future<void> dispose();
}
