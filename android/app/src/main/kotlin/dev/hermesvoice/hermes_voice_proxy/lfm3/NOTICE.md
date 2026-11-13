# LFM3 Omni on LiteRT: where this code comes from

## Code (Apache License 2.0)

`LmRunner.kt`, `SpeechGenerator.kt`, `Parts.kt` and `Lfm3Tokenizer.kt` are copied from Google's
LiteRT sample `samples/litert/photo_voice_chat` (repository `google-ai-edge/litert-samples`,
commit `8630c5bc`, Copyright 2026 The Google AI Edge Authors, Apache-2.0). Each file keeps its
licence header and carries a note of what was changed (the package name; the vision encoder
wrapper removed from `Parts.kt`).

`Lfm3Engine.kt` was written for this app and follows the loading steps of the sample's
`Lfm3OmniEngine.kt`; it carries the same header and a note. `Lfm3Service.kt` and
`../Lfm3Channel.kt` are this app's own.

The licence text: https://www.apache.org/licenses/LICENSE-2.0

## Model (LFM Open License v1.0)

The app does not ship the model. It downloads these files, at a pinned revision
(`6d95b0222f6724130b7cfdff9e63ed65982bcb77`), from
https://huggingface.co/litert-community/LFM3-Omni-2B-LiteRT (converted from
`LiquidAI/LFM3-Omni-2B`). They are under Liquid AI's LFM Open License v1.0:
https://huggingface.co/litert-community/LFM3-Omni-2B-LiteRT/blob/main/LICENSE

What that licence restricts, as read on 2026-11-12:

- Section 5: commercial use is licensed only while you or your legal entity have annual revenue
  under 10 million US dollars. Above that it is not licensed (a qualified non-profit's
  non-commercial or research use is exempt).
- Section 4: anyone who redistributes the model files, or a modified version, must pass on a
  copy of the licence, mark modified files, and keep the notices. Downloading to your own phone
  is not redistribution.
- Section 7: no right to use Liquid AI's trademarks beyond describing where the model comes from.
- Section 11: the licence ends if its terms are broken; copies must then be deleted.

Personal use of the downloaded model in this app is within the licence.
