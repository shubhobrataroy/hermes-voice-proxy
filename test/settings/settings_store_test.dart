import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';
import 'package:hermes_voice_proxy/settings/settings_store.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  test('round trips every field', () async {
    SharedPreferences.setMockInitialValues({});
    final store = SharedPrefsSettingsStore(
      await SharedPreferences.getInstance(),
    );
    const saved = AppSettings(
      serverUrl: 'http://10.0.0.2:8642',
      voiceRoute: VoiceRoutePreference.hermes,
      handsFree: false,
      interruptBySpeaking: false,
      keepScreenAwake: true,
      spokenLanguage: 'hi-IN',
    );
    await store.save(saved);
    final loaded = await store.load();
    expect(loaded.serverUrl, 'http://10.0.0.2:8642');
    expect(loaded.voiceRoute, VoiceRoutePreference.hermes);
    expect(loaded.handsFree, isFalse);
    expect(loaded.interruptBySpeaking, isFalse);
    expect(loaded.keepScreenAwake, isTrue);
    expect(loaded.spokenLanguage, 'hi-IN');
  });

  test('missing data gives defaults', () async {
    SharedPreferences.setMockInitialValues({});
    final store = SharedPrefsSettingsStore(
      await SharedPreferences.getInstance(),
    );
    final s = await store.load();
    expect(s.serverUrl, isNull);
    expect(s.voiceRoute, VoiceRoutePreference.automatic);
    expect(s.handsFree, isTrue);
  });

  for (final bad in ['{not json', '[1,2]', '"text"', '']) {
    test('corrupt data "$bad" gives defaults', () async {
      SharedPreferences.setMockInitialValues({'app_settings_v1': bad});
      final store = SharedPrefsSettingsStore(
        await SharedPreferences.getInstance(),
      );
      final s = await store.load();
      expect(s.serverUrl, isNull);
      expect(s.voiceRoute, VoiceRoutePreference.automatic);
    });
  }

  test('wrongly typed fields give defaults instead of throwing', () async {
    SharedPreferences.setMockInitialValues({
      'app_settings_v1': '{"handsFree": "yes", "voiceRoute": 7}',
    });
    final store = SharedPrefsSettingsStore(
      await SharedPreferences.getInstance(),
    );
    final s = await store.load();
    expect(s.handsFree, isTrue);
    expect(s.voiceRoute, VoiceRoutePreference.automatic);
  });
}
