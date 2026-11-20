/// Phone tools for Hermes: the app runs a small MCP server on the phone so
/// the Hermes agent can set alarms and reminders here. The server, the alarms
/// and the notifications live on the Android side (`android/.../mcp/`); this
/// file is the Dart view of them.
library;

import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

/// One alarm or reminder waiting on the phone.
class ScheduledItem {
  const ScheduledItem({
    required this.id,
    required this.isAlarm,
    required this.text,
    required this.at,
    this.repeatDays = const [],
  });

  final String id;
  final bool isAlarm;

  /// The alarm's label (may be empty) or the reminder's message.
  final String text;

  /// When it next goes off, local time.
  final DateTime at;

  /// ISO week days (1 = Monday … 7 = Sunday); empty for once only.
  final List<int> repeatDays;

  static ScheduledItem fromMap(Map<Object?, Object?> map) => ScheduledItem(
    id: map['id'] as String? ?? '',
    isAlarm: map['kind'] == 'alarm',
    text: map['text'] as String? ?? '',
    at: DateTime.fromMillisecondsSinceEpoch(
      (map['triggerAt'] as num?)?.toInt() ?? 0,
    ),
    repeatDays: [
      for (final d in (map['repeatDays'] as List<Object?>? ?? const []))
        if (d is num) d.toInt(),
    ],
  );
}

class PhoneToolsStatus {
  const PhoneToolsStatus({
    this.supported = false,
    this.enabled = false,
    this.running = false,
    this.error,
    this.port = 8765,
    this.addresses = const [],
    this.accessKey = '',
    this.notificationsAllowed = true,
    this.items = const [],
  });

  /// False where the phone side does not exist (iOS, tests).
  final bool supported;

  /// The user's choice.
  final bool enabled;

  /// The server is actually listening.
  final bool running;

  /// Why it is not listening although [enabled], when known.
  final String? error;
  final int port;

  /// The phone's addresses on the local network, Wi-Fi first.
  final List<String> addresses;

  /// The bearer key Hermes must send.
  final String accessKey;
  final bool notificationsAllowed;
  final List<ScheduledItem> items;

  /// `host:port`, or null when the phone has no local-network address.
  String? get hostPort => addresses.isEmpty ? null : '${addresses.first}:$port';

  /// The block for `~/.hermes/config.yaml`. With [revealKey] false the key
  /// is dotted out, for showing on screen.
  String hermesConfig({required bool revealKey}) {
    final key = revealKey ? accessKey : '••••••••';
    return 'mcp_servers:\n'
        '  phone:\n'
        '    url: http://${hostPort ?? '<phone-address>:$port'}/mcp\n'
        '    headers:\n'
        '      Authorization: "Bearer $key"';
  }

  static PhoneToolsStatus fromMap(Map<Object?, Object?> map) =>
      PhoneToolsStatus(
        supported: true,
        enabled: map['enabled'] as bool? ?? false,
        running: map['running'] as bool? ?? false,
        error: map['error'] as String?,
        port: (map['port'] as num?)?.toInt() ?? 8765,
        addresses: [
          for (final a in (map['addresses'] as List<Object?>? ?? const []))
            if (a is String) a,
        ],
        accessKey: map['key'] as String? ?? '',
        notificationsAllowed: map['notificationsAllowed'] as bool? ?? true,
        items: [
          for (final i in (map['items'] as List<Object?>? ?? const []))
            if (i is Map<Object?, Object?>) ScheduledItem.fromMap(i),
        ],
      );
}

/// The phone side. Every call answers with the status afterwards.
abstract class PhoneToolsBridge {
  /// Fires when something was scheduled, cancelled or went off on the phone.
  Stream<void> get changes;

  Future<PhoneToolsStatus> status();
  Future<PhoneToolsStatus> setEnabled(bool enabled);

  /// Replaces the access key; Hermes must be given the new one.
  Future<PhoneToolsStatus> newKey();

  /// Cancels one alarm or reminder.
  Future<PhoneToolsStatus> cancel(String id);
}

/// For platforms without the phone side: reports "not supported".
class NoPhoneTools implements PhoneToolsBridge {
  const NoPhoneTools();

  @override
  Stream<void> get changes => const Stream.empty();

  @override
  Future<PhoneToolsStatus> status() async => const PhoneToolsStatus();
  @override
  Future<PhoneToolsStatus> setEnabled(bool enabled) => status();
  @override
  Future<PhoneToolsStatus> newKey() => status();
  @override
  Future<PhoneToolsStatus> cancel(String id) => status();
}

/// Android: talks to `McpChannel.kt`.
class ChannelPhoneToolsBridge implements PhoneToolsBridge {
  ChannelPhoneToolsBridge() {
    _channel.setMethodCallHandler((call) async {
      if (call.method == 'changed') _changes.add(null);
    });
  }

  static const _channel = MethodChannel('hermes_voice/mcp');
  final _changes = StreamController<void>.broadcast();

  @override
  Stream<void> get changes => _changes.stream;

  Future<PhoneToolsStatus> _call(String method, [Object? arguments]) async {
    final map = await _channel.invokeMapMethod<Object?, Object?>(
      method,
      arguments,
    );
    return PhoneToolsStatus.fromMap(map ?? const {});
  }

  @override
  Future<PhoneToolsStatus> status() => _call('status');
  @override
  Future<PhoneToolsStatus> setEnabled(bool enabled) =>
      _call('setEnabled', {'enabled': enabled});
  @override
  Future<PhoneToolsStatus> newKey() => _call('newKey');
  @override
  Future<PhoneToolsStatus> cancel(String id) => _call('cancel', {'id': id});
}

/// Override in main on Android.
final phoneToolsBridgeProvider = Provider<PhoneToolsBridge>(
  (ref) => const NoPhoneTools(),
);

/// Asks for what the phone tools need before they are switched on: showing
/// notifications, and staying reachable while the phone sleeps. Override in
/// main; the default asks for nothing.
final phoneToolsPermissionsProvider = Provider<Future<void> Function()>(
  (ref) => () async {},
);

final phoneToolsControllerProvider =
    NotifierProvider<PhoneToolsController, PhoneToolsStatus>(
      PhoneToolsController.new,
    );

class PhoneToolsController extends Notifier<PhoneToolsStatus> {
  @override
  PhoneToolsStatus build() {
    final changes = ref
        .read(phoneToolsBridgeProvider)
        .changes
        .listen((_) => refresh());
    ref.onDispose(changes.cancel);
    unawaited(refresh());
    return const PhoneToolsStatus();
  }

  PhoneToolsBridge get _bridge => ref.read(phoneToolsBridgeProvider);

  Future<void> refresh() => _apply(() => _bridge.status());

  Future<void> setEnabled(bool enabled) async {
    if (enabled) {
      try {
        await ref.read(phoneToolsPermissionsProvider)();
      } catch (_) {
        // A refused or failed prompt must not block the switch; the status
        // says when notifications are off.
      }
    }
    await _apply(() => _bridge.setEnabled(enabled));
  }

  Future<void> newKey() => _apply(() => _bridge.newKey());

  Future<void> cancel(String id) => _apply(() => _bridge.cancel(id));

  Future<void> _apply(Future<PhoneToolsStatus> Function() call) async {
    try {
      final next = await call();
      if (ref.mounted) state = next;
    } catch (_) {
      // The phone side did not answer; keep what is shown.
    }
  }
}
