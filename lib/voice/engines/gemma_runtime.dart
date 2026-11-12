/// The one Gemma engine on the phone (Android, LiteRT-LM), shared by the
/// recogniser and the voice companion so the 2.6 GB model is loaded once.
library;

import 'dart:async';

import 'package:flutter/services.dart';

import '../companion/companion_model.dart';
import '../speech_engines.dart';

class GemmaRuntime {
  GemmaRuntime({MethodChannel? channel})
    : _channel = channel ?? const MethodChannel('hermes_voice/gemma');

  static final GemmaRuntime instance = GemmaRuntime();

  final MethodChannel _channel;
  bool _listening = false;
  final Set<Object> _users = {};
  String? _path;
  Future<void>? _loading;
  int _nextId = 0;
  final Map<int, StreamController<String>> _generations = {};

  /// Loads the model at [modelPath] for [user] (once, however many users).
  Future<void> acquire(Object user, String modelPath) {
    _users.add(user);
    final loading = _loading;
    if (loading != null && _path == modelPath) return loading;
    _path = modelPath;
    return _loading = _load(modelPath);
  }

  Future<void> _load(String modelPath) async {
    try {
      await _channel.invokeMethod<String>('load', {'modelPath': modelPath});
    } on PlatformException catch (e) {
      _forget(modelPath);
      throw SpeechEngineException(e.message ?? 'Could not load the model.');
    } on MissingPluginException {
      _forget(modelPath);
      throw const SpeechEngineException('This model only runs on Android.');
    }
  }

  void _forget(String modelPath) {
    if (_path != modelPath) return;
    _path = null;
    _loading = null;
  }

  /// [user] no longer needs the model; it is unloaded when nobody does.
  Future<void> release(Object user) async {
    if (!_users.remove(user) || _users.isNotEmpty) return;
    _path = null;
    _loading = null;
    try {
      await _channel.invokeMethod<void>('unload');
    } catch (_) {
      // Not loaded.
    }
  }

  Future<String> transcribe(Uint8List wav, List<String> languages) async {
    try {
      final text = await _channel.invokeMethod<String>('transcribe', {
        'wav': wav,
        'languages': languages,
      });
      return text ?? '';
    } on PlatformException catch (e) {
      throw SpeechEngineException(e.message ?? 'Transcription failed.');
    }
  }

  /// Text generation as deltas. Starting one ends the one before it.
  Stream<String> generate(CompanionRequest request) {
    if (!_listening) {
      _listening = true;
      _channel.setMethodCallHandler(_onNativeCall);
    }
    final id = ++_nextId;
    late final StreamController<String> controller;
    controller = StreamController<String>(
      onListen: () async {
        // The engine runs one generation at a time and drops the older one.
        for (final other in _generations.keys.toList()) {
          if (other != id) _end(other);
        }
        try {
          await _channel.invokeMethod<void>('generate', {
            'id': id,
            'system': request.system,
            'prompt': request.prompt,
            'maxTokens': request.maxTokens,
            'temperature': request.temperature,
          });
        } on PlatformException catch (e) {
          if (!controller.isClosed) {
            controller.addError(
              CompanionException(e.message ?? 'The model could not answer.'),
            );
          }
        } on MissingPluginException {
          if (!controller.isClosed) {
            controller.addError(
              const CompanionException('This model only runs on Android.'),
            );
          }
        }
        _end(id);
      },
      onCancel: () {
        if (_generations.remove(id) != null) unawaited(cancelGenerate());
      },
    );
    _generations[id] = controller;
    return controller.stream;
  }

  Future<void> cancelGenerate() async {
    try {
      await _channel.invokeMethod<void>('cancelGenerate');
    } catch (_) {
      // Nothing was running.
    }
  }

  void _end(int id) {
    final controller = _generations.remove(id);
    if (controller != null && !controller.isClosed) {
      unawaited(controller.close());
    }
  }

  Future<dynamic> _onNativeCall(MethodCall call) async {
    if (call.method != 'chunk') return null;
    final args = (call.arguments as Map).cast<String, dynamic>();
    final controller = _generations[args['id'] as int];
    final text = args['text'] as String? ?? '';
    if (controller != null && !controller.isClosed && text.isNotEmpty) {
      controller.add(text);
    }
    return null;
  }
}

/// Gemma as the voice companion: writes progress updates and spoken scripts.
class GemmaCompanion implements CompanionModel {
  GemmaCompanion({
    required this.id,
    required this.label,
    required this.modelPath,
    GemmaRuntime? runtime,
  }) : _runtime = runtime ?? GemmaRuntime.instance;

  final GemmaRuntime _runtime;
  final String modelPath;

  @override
  final String id;

  @override
  final String label;

  @override
  Future<bool> prepare() async {
    try {
      await _runtime.acquire(this, modelPath);
      return true;
    } catch (_) {
      return false;
    }
  }

  @override
  Stream<String> generate(CompanionRequest request) =>
      _runtime.generate(request);

  @override
  Future<void> cancel() => _runtime.cancelGenerate();

  @override
  Future<void> dispose() => _runtime.release(this);
}
