import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../../app/providers.dart';
import '../../connection/connection_controller.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/app_icons.dart';
import '../../core/widgets/app_widgets.dart';
import '../../phone_tools/phone_tools.dart';
import '../../routing/app_router.dart';
import '../../settings/app_settings.dart';
import '../../settings/settings_controller.dart';
import '../../voice/voice_session_controller.dart';

part 'phone_tools_section.dart';

/// Spoken-language choices: tag (null = auto-detect) and display name.
const List<(String?, String)> _languages = [
  (null, 'Auto-detect'),
  ('en-US', 'English (US)'),
  ('en-GB', 'English (UK)'),
  ('en-IN', 'English (India)'),
  ('hi-IN', 'Hindi'),
  ('bn-IN', 'Bengali'),
  ('es-ES', 'Spanish'),
  ('fr-FR', 'French'),
  ('de-DE', 'German'),
];

String _languageName(String? tag) {
  for (final (t, name) in _languages) {
    if (t == tag) return name;
  }
  return tag ?? 'Auto-detect';
}

/// Settings tab content. The app shell supplies navigation and safe area.
class SettingsScreen extends ConsumerWidget {
  const SettingsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final settings = ref.watch(settingsControllerProvider);
    final conn = ref.watch(connectionControllerProvider);
    final companion = ref.watch(companionSpecProvider);
    final notifier = ref.read(settingsControllerProvider.notifier);

    void change(AppSettings Function(AppSettings) f) => notifier.update(f);

    return Material(
      type: MaterialType.transparency,
      child: SingleChildScrollView(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 24, 20, 0),
              child: Semantics(
                header: true,
                child: Text('Settings', style: AppText.screenTitle),
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 16, 20, 20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  const SectionLabel('Voice route'),
                  const SizedBox(height: 8),
                  _Group(
                    children: [
                      for (final o in _routeOptions)
                        _RadioRow(
                          title: o.title,
                          caption: o.caption,
                          selected: settings.voiceRoute == o.value,
                          onTap: () =>
                              change((s) => s.copyWith(voiceRoute: o.value)),
                        ),
                    ],
                  ),
                  const SizedBox(height: 18),
                  const SectionLabel('Conversation'),
                  const SizedBox(height: 8),
                  _Group(
                    children: [
                      _SwitchRow(
                        title: 'Hands-free',
                        caption: 'Detect when you start and stop speaking',
                        value: settings.handsFree,
                        onChanged: (v) =>
                            change((s) => s.copyWith(handsFree: v)),
                      ),
                      _SwitchRow(
                        title: 'Interrupt by speaking',
                        caption: 'Not available yet — tap the mic button to interrupt',
                        value: settings.interruptBySpeaking,
                        onChanged: null,
                      ),
                      _SwitchRow(
                        title: 'Keep screen awake',
                        caption: 'During a voice session',
                        value: settings.keepScreenAwake,
                        onChanged: (v) =>
                            change((s) => s.copyWith(keepScreenAwake: v)),
                      ),
                      _SwitchRow(
                        title: 'Keep me company while Hermes works',
                        caption:
                            'Short spoken updates and what the agent is doing',
                        value: settings.narrateThinking,
                        onChanged: (v) =>
                            change((s) => s.copyWith(narrateThinking: v)),
                      ),
                      _SwitchRow(
                        title: 'Rewrite replies for listening',
                        caption: companion == null
                            ? 'Needs Gemma 4 E2B from the Models screen'
                            : 'On-device, by ${companion.name}',
                        value: settings.rewriteReplies && companion != null,
                        onChanged: companion == null
                            ? null
                            : (v) =>
                                  change((s) => s.copyWith(rewriteReplies: v)),
                      ),
                    ],
                  ),
                  const SizedBox(height: 18),
                  const SectionLabel('Server and speech'),
                  const SizedBox(height: 8),
                  _Group(
                    children: [
                      _NavRow(
                        title: 'Hermes server',
                        value: conn.serverUrl == null
                            ? 'Not connected'
                            : conn.hostLabel,
                        mono: conn.serverUrl != null,
                        onTap: () => context.push(AppRoutes.connect),
                      ),
                      _NavRow(
                        title: 'On-device model',
                        value: _speechSummary(ref, settings),
                        onTap: () => context.go(AppRoutes.models),
                      ),
                      _NavRow(
                        title: 'Spoken language',
                        value: _languageName(settings.spokenLanguage),
                        onTap: () => _pickLanguage(
                          context,
                          settings.spokenLanguage,
                          (tag) => change(
                            (s) => tag == null
                                ? s.copyWith(clearSpokenLanguage: true)
                                : s.copyWith(spokenLanguage: tag),
                          ),
                        ),
                      ),
                    ],
                  ),
                  const _PhoneToolsSection(),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  /// "Voice name · recogniser name", using the phone's built-ins when unset.
  String _speechSummary(WidgetRef ref, AppSettings settings) {
    String name(String? id, String fallback) {
      if (id == null) return fallback;
      try {
        return ref.watch(modelManagerProvider).spec(id)?.name ?? fallback;
      } catch (_) {
        return fallback;
      }
    }

    final voice = name(settings.ttsModelId, 'Phone voice');
    final listen = name(settings.sttModelId, 'Phone recogniser');
    return '$voice · $listen';
  }

  Future<void> _pickLanguage(
    BuildContext context,
    String? current,
    ValueChanged<String?> onPicked,
  ) {
    return showModalBottomSheet<void>(
      context: context,
      backgroundColor: AppColors.surface,
      isScrollControlled: true,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
        side: BorderSide(color: AppColors.line),
      ),
      builder: (sheetContext) => SafeArea(
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Padding(
                padding: EdgeInsets.fromLTRB(20, 20, 20, 8),
                child: SectionLabel('Spoken language'),
              ),
              for (final (tag, name) in _languages)
                Semantics(
                  button: true,
                  selected: tag == current,
                  label: name,
                  excludeSemantics: true,
                  onTap: () {
                    onPicked(tag);
                    Navigator.of(sheetContext).pop();
                  },
                  child: InkWell(
                    onTap: () {
                      onPicked(tag);
                      Navigator.of(sheetContext).pop();
                    },
                    child: ConstrainedBox(
                      constraints: const BoxConstraints(minHeight: 50),
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 20),
                        child: Row(
                          children: [
                            Expanded(
                              child: Text(
                                name,
                                style: AppText.body.copyWith(
                                  fontSize: 15,
                                  fontWeight: FontWeight.w500,
                                ),
                              ),
                            ),
                            if (tag == current)
                              const AppIconView(
                                AppIcon.check,
                                size: 18,
                                color: AppColors.amber,
                                strokeWidth: 2.2,
                              ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
              const SizedBox(height: 12),
            ],
          ),
        ),
      ),
    );
  }
}

class _RouteOption {
  const _RouteOption(this.value, this.title, this.caption);
  final VoiceRoutePreference value;
  final String title;
  final String caption;
}

const List<_RouteOption> _routeOptions = [
  _RouteOption(
    VoiceRoutePreference.automatic,
    'Automatic',
    'Hermes voice when the server has it, on-device otherwise',
  ),
  _RouteOption(
    VoiceRoutePreference.onDevice,
    'Always on-device',
    'Audio never leaves the phone; only text is sent',
  ),
  _RouteOption(
    VoiceRoutePreference.hermes,
    'Always Hermes',
    'Fall back to text chat if the server has no voice',
  ),
];

/// Bordered card whose children are separated by 1px lines.
class _Group extends StatelessWidget {
  const _Group({required this.children});
  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    final rows = <Widget>[];
    for (var i = 0; i < children.length; i++) {
      if (i > 0) {
        rows.add(const Divider(height: 1, thickness: 1, color: AppColors.line));
      }
      rows.add(children[i]);
    }
    return Container(
      decoration: BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.line),
      ),
      clipBehavior: Clip.antiAlias,
      child: Column(children: rows),
    );
  }
}

class _RadioRow extends StatelessWidget {
  const _RadioRow({
    required this.title,
    required this.caption,
    required this.selected,
    required this.onTap,
  });

  final String title;
  final String caption;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Semantics(
    inMutuallyExclusiveGroup: true,
    checked: selected,
    button: true,
    label: '$title. $caption',
    onTap: onTap,
    excludeSemantics: true,
    child: InkWell(
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 13),
        child: Row(
          children: [
            Container(
              width: 20,
              height: 20,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: selected ? AppColors.background : null,
                border: Border.all(
                  color: selected ? AppColors.amber : AppColors.muted,
                  width: selected ? 6 : 2,
                ),
              ),
            ),
            const SizedBox(width: 12),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    title,
                    style: AppText.body.copyWith(
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(height: 2),
                  Text(caption, style: AppText.caption),
                ],
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

class _SwitchRow extends StatelessWidget {
  const _SwitchRow({
    required this.title,
    required this.caption,
    required this.value,
    required this.onChanged,
  });

  final String title;
  final String caption;
  final bool value;
  final ValueChanged<bool>? onChanged;

  @override
  Widget build(BuildContext context) => Opacity(
    opacity: onChanged == null ? 0.5 : 1,
    child: Padding(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      child: Row(
        children: [
          Expanded(
            child: ExcludeSemantics(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    title,
                    style: AppText.body.copyWith(
                      fontSize: 15,
                      fontWeight: FontWeight.w500,
                    ),
                  ),
                  const SizedBox(height: 2),
                  Text(caption, style: AppText.caption),
                ],
              ),
            ),
          ),
          const SizedBox(width: 12),
          AppSwitch(
            value: value,
            onChanged: onChanged,
            semanticLabel: onChanged == null ? '$title. $caption' : title,
          ),
        ],
      ),
    ),
  );
}

class _NavRow extends StatelessWidget {
  const _NavRow({
    required this.title,
    required this.value,
    required this.onTap,
    this.mono = false,
  });

  final String title;
  final String value;
  final bool mono;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    label: '$title, $value',
    onTap: onTap,
    excludeSemantics: true,
    child: InkWell(
      onTap: onTap,
      child: ConstrainedBox(
        constraints: const BoxConstraints(minHeight: 50),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14),
          child: Row(
            children: [
              Expanded(
                child: Text(
                  title,
                  style: AppText.body.copyWith(
                    fontSize: 15,
                    fontWeight: FontWeight.w500,
                  ),
                ),
              ),
              const SizedBox(width: 12),
              Flexible(
                child: Text(
                  value,
                  overflow: TextOverflow.ellipsis,
                  style: mono
                      ? AppText.mono(12, color: AppColors.muted)
                      : AppText.bodyMuted.copyWith(fontSize: 13),
                ),
              ),
              const SizedBox(width: 12),
              const AppIconView(
                AppIcon.chevronRight,
                size: 16,
                color: AppColors.muted,
                strokeWidth: 2,
              ),
            ],
          ),
        ),
      ),
    ),
  );
}
