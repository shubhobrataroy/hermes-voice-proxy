import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/models/model_catalog.dart';
import 'package:hermes_voice_proxy/models/model_types.dart';

const _lfm3Prefix =
    'https://huggingface.co/litert-community/LFM3-Omni-2B-LiteRT/resolve/'
    '6d95b0222f6724130b7cfdff9e63ed65982bcb77/';

ModelSpec _byId(String id) =>
    defaultModelCatalog.singleWhere((m) => m.id == id);

void main() {
  group('LFM3 Omni catalogue entries', () {
    test('both entries exist, are available, and use the LFM3 runtimes', () {
      final base = _byId(ModelIds.lfm3Omni);
      final voice = _byId(ModelIds.lfm3OmniVoice);

      expect(base.available, isTrue);
      expect(base.unavailableReason, isNull);
      expect(base.runtime, ModelRuntime.litertLfm3);
      expect(base.kind, ModelKind.stt);

      expect(voice.available, isTrue);
      expect(voice.unavailableReason, isNull);
      expect(voice.runtime, ModelRuntime.litertLfm3Voice);
      expect(voice.kind, ModelKind.tts);
    });

    test('the recognition entry is one pinned file with its checksum', () {
      final base = _byId(ModelIds.lfm3Omni);

      expect(base.files, hasLength(1));
      final file = base.files.single;
      expect(file.size, 3226750192);
      expect(
        file.sha256,
        '959617973a7ddcb3d887fa0d9891d79556a266490d5c432b02a18ffcac3124ed',
      );
    });

    test('the voice entry has four files, sized in total, and requires the '
        'recognition entry', () {
      final voice = _byId(ModelIds.lfm3OmniVoice);

      expect(voice.files, hasLength(4));
      expect(voice.downloadBytes, 435046636 + 198281972 + 152370912 + 5248);
      expect(voice.requires, [ModelIds.lfm3Omni]);
    });

    test('every file of both entries is pinned to the revision and well '
        'formed', () {
      final files = [
        ..._byId(ModelIds.lfm3Omni).files,
        ..._byId(ModelIds.lfm3OmniVoice).files,
      ];
      final shaPattern = RegExp(r'^[0-9a-f]{64}$');

      for (final file in files) {
        expect(file.url, startsWith(_lfm3Prefix), reason: file.url);
        expect(file.url, isNot(contains('/main/')), reason: file.url);
        expect(file.sha256, matches(shaPattern), reason: file.path);
        expect(file.size, greaterThan(0), reason: file.path);
        expect(file.path, isNot(contains('/')), reason: file.path);
        expect(file.path, isNot(contains('..')), reason: file.path);
      }
    });

    test('the two entries together download between 3.9 and 4.2 GB', () {
      final total =
          _byId(ModelIds.lfm3Omni).downloadBytes +
          _byId(ModelIds.lfm3OmniVoice).downloadBytes;

      expect(total, greaterThan(3.9e9));
      expect(total, lessThan(4.2e9));
    });
  });

  group('whole catalogue', () {
    test('ids are unique', () {
      final ids = defaultModelCatalog.map((m) => m.id).toList();
      expect(ids.toSet(), hasLength(ids.length));
    });

    test('every id named in requires exists in the catalogue', () {
      final ids = defaultModelCatalog.map((m) => m.id).toSet();
      for (final spec in defaultModelCatalog) {
        for (final required in spec.requires) {
          expect(ids, contains(required), reason: '${spec.id} requires it');
        }
      }
    });
  });
}
