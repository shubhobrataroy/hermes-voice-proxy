/// Concrete persistence for [AppSettings] and the API key.
library;

import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'app_settings.dart';

/// Stores [AppSettings] as one JSON string in [SharedPreferences].
class SharedPrefsSettingsStore implements SettingsStore {
  /// [prefs] is injectable for tests; by default the shared instance is used.
  SharedPrefsSettingsStore([SharedPreferences? prefs]) : _prefs = prefs;

  final SharedPreferences? _prefs;

  Future<SharedPreferences> _instance() async =>
      _prefs ?? await SharedPreferences.getInstance();

  static const String storageKey = 'app_settings_v1';

  @override
  Future<AppSettings> load() async {
    final raw = (await _instance()).getString(storageKey);
    if (raw == null || raw.isEmpty) return const AppSettings();
    try {
      final decoded = jsonDecode(raw);
      if (decoded is! Map) return const AppSettings();
      return AppSettings.fromJson(Map<String, dynamic>.from(decoded));
    } catch (_) {
      return const AppSettings();
    }
  }

  @override
  Future<void> save(AppSettings settings) async {
    await (await _instance()).setString(
      storageKey,
      jsonEncode(settings.toJson()),
    );
  }
}

/// Stores the Hermes API key in the platform keystore.
class SecureApiKeyStore implements ApiKeyStore {
  SecureApiKeyStore([FlutterSecureStorage? storage])
    : _storage = storage ?? const FlutterSecureStorage();

  final FlutterSecureStorage _storage;

  static const String storageKey = 'hermes_api_key';

  @override
  Future<String?> read() async {
    try {
      final value = await _storage.read(key: storageKey);
      return (value == null || value.isEmpty) ? null : value;
    } catch (_) {
      return null;
    }
  }

  @override
  Future<void> write(String? key) async {
    if (key == null || key.isEmpty) {
      await _storage.delete(key: storageKey);
    } else {
      await _storage.write(key: storageKey, value: key);
    }
  }
}
