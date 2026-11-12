/// Microphone capture as a 16 kHz mono PCM16 stream.
library;

import 'dart:async';
import 'dart:typed_data';

import 'package:record/record.dart';

import '../speech_engines.dart';

/// Source of raw microphone audio for PCM-fed speech engines.
abstract class MicSource {
  int get sampleRate;

  /// Starts capture. Little-endian PCM16 mono chunks of arbitrary size.
  /// Cancelling the subscription stops capture.
  Stream<Uint8List> open();
}

/// [MicSource] backed by the `record` plugin.
class RecordMicSource implements MicSource {
  RecordMicSource({this.sampleRate = 16000});

  @override
  final int sampleRate;

  @override
  Stream<Uint8List> open() {
    final recorder = AudioRecorder();
    StreamSubscription<Uint8List>? sub;
    late final StreamController<Uint8List> out;

    Future<void> shutdown() async {
      await sub?.cancel();
      try {
        await recorder.stop();
      } catch (_) {
        // Already stopped.
      }
      await recorder.dispose();
    }

    out = StreamController<Uint8List>(
      onListen: () async {
        try {
          if (!await recorder.hasPermission()) {
            throw const SpeechEngineException(
              'Microphone permission is needed to listen.',
              permissionDenied: true,
            );
          }
          final stream = await recorder.startStream(
            RecordConfig(
              encoder: AudioEncoder.pcm16bits,
              sampleRate: sampleRate,
              numChannels: 1,
              // Same capture path as the Transcription SDK: the phone's
              // voice-recognition source, with no gain riding that would lift
              // room noise up to speech level between words.
              echoCancel: false,
              noiseSuppress: false,
              autoGain: false,
              androidConfig: const AndroidRecordConfig(
                audioSource: AndroidAudioSource.voiceRecognition,
              ),
            ),
          );
          sub = stream.listen(
            out.add,
            onError: out.addError,
            onDone: out.close,
          );
        } catch (e) {
          out.addError(
            e is SpeechEngineException
                ? e
                : SpeechEngineException('Could not open the microphone: $e'),
          );
          await out.close();
        }
      },
      onCancel: shutdown,
    );
    return out.stream;
  }
}
