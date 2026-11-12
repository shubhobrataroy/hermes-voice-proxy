/// The models this build knows about. Sizes and SHA-256 values are pinned;
/// a download that does not match is rejected.
library;

import 'model_types.dart';

const _sherpaTts =
    'https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models';
const _moonshineRev = 'bf2b762c076d8ea61e2af0b3851c9564fb77552e';
const _moonshine =
    'https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/$_moonshineRev';

/// Ids referenced from code.
abstract final class ModelIds {
  static const piperLessac = 'piper-en-us-lessac-medium';
  static const kokoro = 'kokoro-multi-lang-v1-0';
  static const moonshineTiny = 'moonshine-tiny-en';
  static const gemmaE2b = 'gemma-4-e2b';
  static const lfm3Omni = 'lfm3-omni-2b';
}

const List<ModelSpec> defaultModelCatalog = [
  // ------------------------------------------------------------- voices
  ModelSpec(
    id: ModelIds.piperLessac,
    name: 'Piper · Lessac',
    kind: ModelKind.tts,
    runtime: ModelRuntime.sherpaPiper,
    summary: 'Natural neural voice. Small and fast on any recent phone.',
    languages: 'English (US)',
    languageCodes: {'en'},
    files: [
      ModelFile(
        url: '$_sherpaTts/vits-piper-en_US-lessac-medium-int8.tar.bz2',
        size: 20969179,
        sha256:
            'f1c6d0295cf16087b05f80fdca5b44daca5cd78e2c425d419a42ba34929805f9',
        path: 'model.tar.bz2',
        extract: true,
      ),
    ],
    params: {
      'dir': 'vits-piper-en_US-lessac-medium-int8',
      'model': 'en_US-lessac-medium.onnx',
      'tokens': 'tokens.txt',
      'dataDir': 'espeak-ng-data',
    },
  ),
  ModelSpec(
    id: ModelIds.kokoro,
    name: 'Kokoro',
    kind: ModelKind.tts,
    runtime: ModelRuntime.sherpaKokoro,
    summary:
        'The most natural voice here. Larger, and slower to start each '
        'sentence on mid-range phones.',
    languages: 'English (US, UK)',
    // Only the US English lexicon is loaded (see `params`), so English is
    // all it reads here.
    languageCodes: {'en'},
    files: [
      ModelFile(
        url: '$_sherpaTts/kokoro-int8-multi-lang-v1_0.tar.bz2',
        size: 132353410,
        sha256:
            '72c347230107ef8a31098ec4d468a605244beef5f1ed00db97efa13518800653',
        path: 'model.tar.bz2',
        extract: true,
      ),
    ],
    params: {
      'dir': 'kokoro-int8-multi-lang-v1_0',
      'model': 'model.int8.onnx',
      'voices': 'voices.bin',
      'tokens': 'tokens.txt',
      'dataDir': 'espeak-ng-data',
      'lexicon': 'lexicon-us-en.txt',
      'sid': 3,
    },
  ),
  // -------------------------------------------------------- recognition
  ModelSpec(
    id: ModelIds.moonshineTiny,
    name: 'Moonshine Tiny',
    kind: ModelKind.stt,
    runtime: ModelRuntime.sherpaMoonshine,
    summary:
        'Fast on-device transcription with the app\'s own phrase detection.',
    languages: 'English',
    files: [
      ModelFile(
        url: '$_moonshine/preprocess.onnx',
        size: 6800738,
        sha256:
            'f33addce61a143460fe753b5ee5b7db255e5140b5b779c065b94f6c83ff0bf4e',
        path: 'preprocess.onnx',
      ),
      ModelFile(
        url: '$_moonshine/encode.int8.onnx',
        size: 18249187,
        sha256:
            '8774dfba578de027ec6595c2c654a0836434489bc963a0db124a7f181f571acb',
        path: 'encode.int8.onnx',
      ),
      ModelFile(
        url: '$_moonshine/uncached_decode.int8.onnx',
        size: 53216096,
        sha256:
            '216737000dd5881a17aa043f6bbd286add33e4c3b0ae257153e2ec15438bdc41',
        path: 'uncached_decode.int8.onnx',
      ),
      ModelFile(
        url: '$_moonshine/cached_decode.int8.onnx',
        size: 45264830,
        sha256:
            '2aff28bba6a03d8dcf5c9feac45462629bae37317442299f28115ad09da773f6',
        path: 'cached_decode.int8.onnx',
      ),
      ModelFile(
        url: '$_moonshine/tokens.txt',
        size: 436688,
        sha256:
            '1165c2aeb9f72f457a83be2d459a09054f27490acd9b41bd43794dfd25e296ea',
        path: 'tokens.txt',
      ),
    ],
    params: {
      'preprocessor': 'preprocess.onnx',
      'encoder': 'encode.int8.onnx',
      'uncachedDecoder': 'uncached_decode.int8.onnx',
      'cachedDecoder': 'cached_decode.int8.onnx',
      'tokens': 'tokens.txt',
    },
  ),
  ModelSpec(
    id: ModelIds.gemmaE2b,
    name: 'Gemma 4 E2B',
    kind: ModelKind.stt,
    runtime: ModelRuntime.litertGemma,
    summary:
        'Multilingual transcription (Bangla, English and more) with the '
        'Transcription SDK engine. Accurate but slow: about three times '
        'the length of what you say on a OnePlus 11-class phone. Once '
        'installed it also words the spoken updates while Hermes works and '
        'rewrites replies for listening.',
    languages: 'Multilingual',
    writesText: true,
    files: [
      ModelFile(
        url: 'https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it.litertlm',
        size: 2588147712,
        sha256:
            '181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c',
        path: 'gemma-4-E2B-it.litertlm',
      ),
    ],
    params: {'model': 'gemma-4-E2B-it.litertlm'},
  ),
  // --------------------------------------------------------------- omni
  ModelSpec(
    id: ModelIds.lfm3Omni,
    name: 'LFM3 Omni 2B',
    kind: ModelKind.omni,
    runtime: ModelRuntime.none,
    summary: 'Liquid AI speech-in, speech-out model.',
    languages: 'Multilingual',
    unavailableReason:
        'Not available on the phone yet. The model has llama.cpp and ONNX '
        'builds, but no Android or Flutter runtime exposes its audio input '
        'and output, and no phone speed has been measured.',
  ),
];
