package dev.hermesvoice.models

/**
 * The models this build knows about. Sizes and SHA-256 values are pinned;
 * a download that does not match is rejected.
 */

private const val SHERPA_TTS =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"
private const val MOONSHINE_REV = "bf2b762c076d8ea61e2af0b3851c9564fb77552e"
private const val LFM3_REV = "6d95b0222f6724130b7cfdff9e63ed65982bcb77"
private const val LFM3 =
    "https://huggingface.co/litert-community/LFM3-Omni-2B-LiteRT/resolve/$LFM3_REV"
private const val MOONSHINE =
    "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/$MOONSHINE_REV"

/** Ids referenced from code. */
object ModelIds {
    const val piperLessac = "piper-en-us-lessac-medium"
    const val kokoro = "kokoro-multi-lang-v1-0"
    const val moonshineTiny = "moonshine-tiny-en"
    const val gemmaE2b = "gemma-4-e2b"
    const val lfm3Omni = "lfm3-omni-2b"
    const val lfm3OmniVoice = "lfm3-omni-2b-voice"
}

val defaultModelCatalog: List<ModelSpec> = listOf(
    // ------------------------------------------------------------- voices
    ModelSpec(
        id = ModelIds.piperLessac,
        name = "Piper · Lessac",
        kind = ModelKind.tts,
        runtime = ModelRuntime.sherpaPiper,
        summary = "Natural neural voice. Small and fast on any recent phone.",
        languages = "English (US)",
        languageCodes = setOf("en"),
        files = listOf(
            ModelFile(
                url = "$SHERPA_TTS/vits-piper-en_US-lessac-medium-int8.tar.bz2",
                size = 20969179L,
                sha256 = "f1c6d0295cf16087b05f80fdca5b44daca5cd78e2c425d419a42ba34929805f9",
                path = "model.tar.bz2",
                extract = true,
            ),
        ),
        params = mapOf(
            "dir" to "vits-piper-en_US-lessac-medium-int8",
            "model" to "en_US-lessac-medium.onnx",
            "tokens" to "tokens.txt",
            "dataDir" to "espeak-ng-data",
        ),
    ),
    ModelSpec(
        id = ModelIds.kokoro,
        name = "Kokoro",
        kind = ModelKind.tts,
        runtime = ModelRuntime.sherpaKokoro,
        summary = "The most natural voice here. Larger, and on mid-range phones " +
            "it waits a moment before it starts talking so it does not pause " +
            "between sentences.",
        languages = "English (US, UK)",
        // Only the US English lexicon is loaded (see `params`), so English is
        // all it reads here.
        languageCodes = setOf("en"),
        files = listOf(
            ModelFile(
                url = "$SHERPA_TTS/kokoro-int8-multi-lang-v1_0.tar.bz2",
                size = 132353410L,
                sha256 = "72c347230107ef8a31098ec4d468a605244beef5f1ed00db97efa13518800653",
                path = "model.tar.bz2",
                extract = true,
            ),
        ),
        params = mapOf(
            "dir" to "kokoro-int8-multi-lang-v1_0",
            "model" to "model.int8.onnx",
            "voices" to "voices.bin",
            "tokens" to "tokens.txt",
            "dataDir" to "espeak-ng-data",
            "lexicon" to "lexicon-us-en.txt",
            "sid" to 3,
        ),
    ),
    // -------------------------------------------------------- recognition
    ModelSpec(
        id = ModelIds.moonshineTiny,
        name = "Moonshine Tiny",
        kind = ModelKind.stt,
        runtime = ModelRuntime.sherpaMoonshine,
        summary = "Fast on-device transcription with the app's own phrase detection.",
        languages = "English",
        files = listOf(
            ModelFile(
                url = "$MOONSHINE/preprocess.onnx",
                size = 6800738L,
                sha256 = "f33addce61a143460fe753b5ee5b7db255e5140b5b779c065b94f6c83ff0bf4e",
                path = "preprocess.onnx",
            ),
            ModelFile(
                url = "$MOONSHINE/encode.int8.onnx",
                size = 18249187L,
                sha256 = "8774dfba578de027ec6595c2c654a0836434489bc963a0db124a7f181f571acb",
                path = "encode.int8.onnx",
            ),
            ModelFile(
                url = "$MOONSHINE/uncached_decode.int8.onnx",
                size = 53216096L,
                sha256 = "216737000dd5881a17aa043f6bbd286add33e4c3b0ae257153e2ec15438bdc41",
                path = "uncached_decode.int8.onnx",
            ),
            ModelFile(
                url = "$MOONSHINE/cached_decode.int8.onnx",
                size = 45264830L,
                sha256 = "2aff28bba6a03d8dcf5c9feac45462629bae37317442299f28115ad09da773f6",
                path = "cached_decode.int8.onnx",
            ),
            ModelFile(
                url = "$MOONSHINE/tokens.txt",
                size = 436688L,
                sha256 = "1165c2aeb9f72f457a83be2d459a09054f27490acd9b41bd43794dfd25e296ea",
                path = "tokens.txt",
            ),
        ),
        params = mapOf(
            "preprocessor" to "preprocess.onnx",
            "encoder" to "encode.int8.onnx",
            "uncachedDecoder" to "uncached_decode.int8.onnx",
            "cachedDecoder" to "cached_decode.int8.onnx",
            "tokens" to "tokens.txt",
        ),
    ),
    ModelSpec(
        id = ModelIds.gemmaE2b,
        name = "Gemma 4 E2B",
        kind = ModelKind.stt,
        runtime = ModelRuntime.litertGemma,
        summary = "Multilingual transcription (Bangla, English and more) with the " +
            "Transcription SDK engine. Accurate but slow: about three times " +
            "the length of what you say on a OnePlus 11-class phone. Once " +
            "installed it also words the spoken updates while Hermes works and " +
            "rewrites replies for listening.",
        languages = "Multilingual",
        writesText = true,
        files = listOf(
            ModelFile(
                url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it.litertlm",
                size = 2588147712L,
                sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
                path = "gemma-4-E2B-it.litertlm",
            ),
        ),
        params = mapOf("model" to "gemma-4-E2B-it.litertlm"),
    ),
    // --------------------------------------------------------------- omni
    // LFM3 Omni does both jobs. Its two parts are separate downloads; the
    // voice part reads the recognition part's file as well.
    ModelSpec(
        id = ModelIds.lfm3Omni,
        name = "LFM3 Omni 2B",
        kind = ModelKind.stt,
        runtime = ModelRuntime.litertLfm3,
        summary = "Liquid AI's speech-in, speech-out model, listening. Runs on the " +
            "phone's processor with the app's own phrase detection.",
        languages = "English",
        files = listOf(
            ModelFile(
                url = "$LFM3/LFM3-Omni-2B_int8.litertlm",
                size = 3226750192L,
                sha256 = "959617973a7ddcb3d887fa0d9891d79556a266490d5c432b02a18ffcac3124ed",
                path = "LFM3-Omni-2B_int8.litertlm",
            ),
        ),
        params = mapOf("model" to "LFM3-Omni-2B_int8.litertlm", "work" to "work"),
        // Parts copied out of the file for LiteRT (2.5 GB) and its weight caches.
        workingBytes = 5200000000L,
        note = "The model card lists English only. Needs about 5 GB of extra " +
            "storage the first time it loads, and the first load takes a few " +
            "minutes.",
    ),
    ModelSpec(
        id = ModelIds.lfm3OmniVoice,
        name = "LFM3 Omni 2B voice",
        kind = ModelKind.tts,
        runtime = ModelRuntime.litertLfm3Voice,
        summary = "The same model, speaking. Sound starts while the rest of the " +
            "sentence is still being made.",
        languages = "English",
        languageCodes = setOf("en"),
        files = listOf(
            ModelFile(
                url = "$LFM3/speech/LFM3-Omni-2B_depth_frame2_f32.tflite",
                size = 435046636L,
                sha256 = "19646b570f453711a60add2523febb4884e3214e8c3b7f5ca898dc29dae3d60a",
                path = "LFM3-Omni-2B_depth_frame2_f32.tflite",
            ),
            ModelFile(
                url = "$LFM3/speech/LFM3-Omni-2B_frame_embed_f32.tflite",
                size = 198281972L,
                sha256 = "71b68529124ef770a495554ea6928f42a66c8c0f2756df2452b15b22bdbc707d",
                path = "LFM3-Omni-2B_frame_embed_f32.tflite",
            ),
            ModelFile(
                url = "$LFM3/speech/LFM3-Omni-2B_codec_decoder_f12_f32.tflite",
                size = 152370912L,
                sha256 = "7134523fb54c2fd9b31697373b37e1a5bd1669c3a432ab7896a8a7d070f38ed3",
                path = "LFM3-Omni-2B_codec_decoder_f12_f32.tflite",
            ),
            ModelFile(
                url = "$LFM3/speech/codec_window_f32.npy",
                size = 5248L,
                sha256 = "e83a39f565c8edd9d516989d4998631bac2d257734ea11166a407959440591b6",
                path = "codec_window_f32.npy",
            ),
        ),
        requires = listOf(ModelIds.lfm3Omni),
        workingBytes = 900000000L,
    ),
)
