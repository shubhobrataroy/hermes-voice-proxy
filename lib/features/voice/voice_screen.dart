import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../../connection/connection_controller.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/app_icons.dart';
import '../../core/widgets/app_widgets.dart';
import '../../routing/app_router.dart';
import '../../voice/voice_session.dart';
import '../../voice/voice_session_controller.dart';
import 'widgets/route_card.dart';
import 'widgets/thinking_activity.dart';
import 'widgets/voice_orb.dart';

/// The Voice session screen (content only; the shell provides nav/safe area).
class VoiceScreen extends ConsumerWidget {
  const VoiceScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(voiceSessionControllerProvider);
    final route = ref.watch(activeVoiceRouteProvider);
    final notifier = ref.read(voiceSessionControllerProvider.notifier);

    return ColoredBox(
      color: AppColors.background,
      child: Column(
        children: [
          const Padding(
            padding: EdgeInsets.fromLTRB(20, 20, 20, 0),
            child: _Header(),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 0),
            child: RouteCard(route: route),
          ),
          Expanded(
            child: LayoutBuilder(
              builder: (context, constraints) => Padding(
                padding: const EdgeInsets.symmetric(horizontal: 20),
                child: Center(
                  child: FittedBox(
                    fit: BoxFit.scaleDown,
                    child: SizedBox(
                      width: constraints.maxWidth - 40,
                      child: _Middle(session: session),
                    ),
                  ),
                ),
              ),
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 8, 20, 18),
            child: _Controls(session: session, notifier: notifier),
          ),
        ],
      ),
    );
  }
}

class _Header extends ConsumerWidget {
  const _Header();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final conn = ref.watch(connectionControllerProvider);
    final (dot, word) = switch (conn.status) {
      ConnectionStatus.connected => (AppColors.amber, 'Connected'),
      ConnectionStatus.checking => (AppColors.muted, 'Connecting…'),
      ConnectionStatus.disconnected => (AppColors.danger, 'Not connected'),
      ConnectionStatus.failed => (AppColors.danger, 'Connection failed'),
    };
    final host = conn.hostLabel.isEmpty ? 'No server' : conn.hostLabel;

    return Row(
      children: [
        Expanded(
          child: Align(
            alignment: Alignment.centerLeft,
            child: Semantics(
              button: true,
              label: 'Connection: $host, $word. Open connection settings',
              excludeSemantics: true,
              child: GestureDetector(
                key: const Key('voice-connection-chip'),
                behavior: HitTestBehavior.opaque,
                onTap: () => context.push(AppRoutes.connect),
                child: Container(
                  constraints: const BoxConstraints(minHeight: 44),
                  padding: const EdgeInsets.symmetric(horizontal: 14),
                  decoration: BoxDecoration(
                    color: AppColors.surface,
                    borderRadius: BorderRadius.circular(22),
                    border: Border.all(color: AppColors.line),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Container(
                        width: 8,
                        height: 8,
                        decoration: BoxDecoration(
                          shape: BoxShape.circle,
                          color: dot,
                        ),
                      ),
                      const SizedBox(width: 10),
                      Flexible(
                        child: Text(
                          host,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: AppText.mono(13),
                        ),
                      ),
                      const SizedBox(width: 10),
                      ConstrainedBox(
                        constraints: const BoxConstraints(maxWidth: 110),
                        child: Text(
                          word,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: AppText.caption,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ),
        const SizedBox(width: 12),
        CircleIconButton(
          key: const Key('voice-open-transcript'),
          icon: AppIcon.chat,
          semanticLabel: 'Open transcript',
          onPressed: () => context.go(AppRoutes.chat),
        ),
      ],
    );
  }
}

class _Middle extends StatelessWidget {
  const _Middle({required this.session});

  final VoiceSessionState session;

  @override
  Widget build(BuildContext context) {
    final phase = session.phase;
    final thinkingView = session.thinking;
    final (label, hint) = switch (phase) {
      VoicePhase.listening => (
        'Listening',
        'Speak naturally. Pause when you are done.',
      ),
      VoicePhase.thinking => (
        thinkingView.headline.isEmpty ? 'Thinking' : thinkingView.headline,
        'Hermes is working on it.',
      ),
      VoicePhase.speaking => ('Speaking', 'Tap the mic to interrupt.'),
      VoicePhase.idle =>
        session.muted
            ? ('Microphone muted', 'Tap the mic to unmute and talk.')
            : ('Ready', 'Tap the mic to talk.'),
    };
    final userText =
        phase == VoicePhase.listening && session.partialTranscript.isNotEmpty
        ? session.partialTranscript
        : session.lastUserText;

    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Center(
          child: VoiceOrb(phase: phase, level: session.level),
        ),
        const SizedBox(height: 18),
        Semantics(
          liveRegion: true,
          container: true,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                label,
                textAlign: TextAlign.center,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: AppText.h1.copyWith(letterSpacing: -0.3),
              ),
              const SizedBox(height: 4),
              if (phase == VoicePhase.thinking)
                _ThinkingHint(base: hint)
              else
                _HintText(hint),
            ],
          ),
        ),
        const SizedBox(height: 18),
        if (phase == VoicePhase.thinking)
          Padding(
            padding: const EdgeInsets.only(bottom: 14),
            child: ThinkingActivity(
              key: const Key('thinking-activity'),
              view: thinkingView,
              holdingLine: session.holdingLine,
            ),
          ),
        if (userText.isNotEmpty)
          _TranscriptLine(
            name: 'You',
            nameColor: AppColors.text,
            text: userText,
          ),
        if (userText.isNotEmpty &&
            (session.error != null || session.lastReplyText.isNotEmpty))
          const SizedBox(height: 8),
        if (session.error != null)
          Text(
            session.error!,
            maxLines: 4,
            overflow: TextOverflow.ellipsis,
            style: _lineStyle(AppColors.danger),
          )
        else if (session.lastReplyText.isNotEmpty)
          _TranscriptLine(
            name: 'Hermes',
            nameColor: AppColors.amber,
            text: session.lastReplyText,
          ),
      ],
    );
  }
}

TextStyle _lineStyle(Color color) => TextStyle(
  fontFamily: AppFonts.inter,
  fontSize: 14,
  height: 1.45,
  color: color,
);

class _HintText extends StatelessWidget {
  const _HintText(this.text);

  final String text;

  @override
  Widget build(BuildContext context) => Text(
    text,
    textAlign: TextAlign.center,
    style: const TextStyle(
      fontFamily: AppFonts.inter,
      fontSize: 13,
      color: AppColors.muted,
    ),
  );
}

/// Thinking hint with an elapsed-seconds suffix after 8 s. The ticker exists
/// only while this widget is in the tree (the thinking phase).
class _ThinkingHint extends StatefulWidget {
  const _ThinkingHint({required this.base});

  final String base;

  @override
  State<_ThinkingHint> createState() => _ThinkingHintState();
}

class _ThinkingHintState extends State<_ThinkingHint> {
  int _seconds = 0;
  Timer? _timer;

  @override
  void initState() {
    super.initState();
    _timer = Timer.periodic(const Duration(seconds: 1), (_) {
      if (mounted) setState(() => _seconds++);
    });
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return _HintText(
      _seconds >= 8 ? '${widget.base} $_seconds s' : widget.base,
    );
  }
}

String _tail(String text) {
  const max = 160;
  if (text.length <= max) return text;
  return '…${text.substring(text.length - max)}';
}

class _TranscriptLine extends StatelessWidget {
  const _TranscriptLine({
    required this.name,
    required this.nameColor,
    required this.text,
  });

  final String name;
  final Color nameColor;
  final String text;

  @override
  Widget build(BuildContext context) => Text.rich(
    TextSpan(
      children: [
        TextSpan(
          text: name,
          style: TextStyle(fontWeight: FontWeight.w600, color: nameColor),
        ),
        TextSpan(text: '  ${_tail(text)}'),
      ],
    ),
    maxLines: 3,
    overflow: TextOverflow.ellipsis,
    textAlign: TextAlign.start,
    style: _lineStyle(AppColors.muted),
  );
}

class _Controls extends StatelessWidget {
  const _Controls({required this.session, required this.notifier});

  final VoiceSessionState session;
  final VoiceSessionController notifier;

  @override
  Widget build(BuildContext context) {
    final phase = session.phase;
    final busy = phase == VoicePhase.thinking || phase == VoicePhase.speaking;
    final talkLabel = switch (phase) {
      VoicePhase.idle => 'Start talking',
      VoicePhase.listening => 'Done talking',
      VoicePhase.thinking || VoicePhase.speaking => 'Interrupt Hermes',
    };
    final muted = session.muted;
    final idle = phase == VoicePhase.idle;

    return Row(
      mainAxisAlignment: MainAxisAlignment.center,
      children: [
        _RoundButton(
          key: const Key('voice-mute'),
          size: 52,
          label: muted ? 'Unmute microphone' : 'Mute microphone',
          icon: AppIcon.micOff,
          iconColor: muted ? AppColors.danger : AppColors.text,
          borderColor: muted ? AppColors.danger : AppColors.line,
          onTap: () => unawaited(notifier.toggleMute()),
        ),
        const SizedBox(width: 28),
        _RoundButton(
          key: const Key('voice-talk'),
          size: 76,
          label: talkLabel,
          icon: busy ? AppIcon.stop : AppIcon.mic,
          iconSize: 30,
          iconColor: AppColors.onAmber,
          fill: AppColors.amber,
          borderColor: null,
          scaleOnPress: true,
          onTap: () => unawaited(notifier.talkPressed()),
        ),
        const SizedBox(width: 28),
        Opacity(
          opacity: idle ? 0.4 : 1,
          child: _RoundButton(
            key: const Key('voice-end'),
            size: 52,
            label: 'End session',
            icon: AppIcon.close,
            iconColor: AppColors.danger,
            borderColor: AppColors.line,
            onTap: idle ? null : () => unawaited(notifier.end()),
          ),
        ),
      ],
    );
  }
}

class _RoundButton extends StatefulWidget {
  const _RoundButton({
    required this.size,
    required this.label,
    required this.icon,
    required this.iconColor,
    required this.borderColor,
    required this.onTap,
    this.iconSize = 22,
    this.fill = AppColors.surface,
    this.scaleOnPress = false,
    super.key,
  });

  final double size;
  final String label;
  final AppIcon icon;
  final double iconSize;
  final Color iconColor;
  final Color fill;
  final Color? borderColor;
  final bool scaleOnPress;
  final VoidCallback? onTap;

  @override
  State<_RoundButton> createState() => _RoundButtonState();
}

class _RoundButtonState extends State<_RoundButton> {
  bool _down = false;

  void _setDown(bool v) {
    if (widget.scaleOnPress && _down != v) setState(() => _down = v);
  }

  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    enabled: widget.onTap != null,
    label: widget.label,
    excludeSemantics: true,
    child: GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: widget.onTap,
      onTapDown: (_) => _setDown(true),
      onTapUp: (_) => _setDown(false),
      onTapCancel: () => _setDown(false),
      child: AnimatedScale(
        scale: _down ? 0.96 : 1,
        duration: const Duration(milliseconds: 90),
        child: Container(
          width: widget.size,
          height: widget.size,
          alignment: Alignment.center,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            color: widget.fill,
            border: widget.borderColor == null
                ? null
                : Border.all(color: widget.borderColor!),
          ),
          child: AppIconView(
            widget.icon,
            size: widget.iconSize,
            color: widget.iconColor,
          ),
        ),
      ),
    ),
  );
}
