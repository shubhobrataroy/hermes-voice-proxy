import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../../chat/chat_message.dart';
import '../../chat/conversation_controller.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/app_icons.dart';
import '../../core/widgets/app_widgets.dart';
import '../../routing/app_router.dart';
import '../../voice/voice_session.dart';
import '../../voice/voice_session_controller.dart';

/// The text conversation with Hermes: transcript plus composer. The app shell
/// provides the safe area and the bottom navigation.
class ChatScreen extends ConsumerWidget {
  const ChatScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(conversationControllerProvider);
    final controller = ref.read(conversationControllerProvider.notifier);
    return Material(
      type: MaterialType.transparency,
      child: Column(
        children: [
          _Header(
            state: state,
            onNewConversation: state.messages.isEmpty
                ? null
                : () => unawaited(controller.newConversation()),
          ),
          Expanded(
            child: state.messages.isEmpty
                ? const _EmptyState()
                : _MessageList(state: state),
          ),
          _Composer(
            onSend: (text) => controller.send(text),
            onVoice: () => context.go(AppRoutes.voice),
          ),
        ],
      ),
    );
  }
}

// ------------------------------------------------------------------- header

class _Header extends StatelessWidget {
  const _Header({required this.state, required this.onNewConversation});

  final ConversationState state;
  final VoidCallback? onNewConversation;

  String get _subtitle {
    final visible = state.messages.where(
      (m) =>
          m.role != MessageRole.tool &&
          !(m.role == MessageRole.assistant &&
              m.status == MessageStatus.pending &&
              m.text.isEmpty),
    );
    final count = visible.length;
    if (count == 0) return 'No messages yet';
    final origins = {
      for (final m in state.messages)
        if (m.role == MessageRole.user) m.origin,
    };
    final noun = count == 1 ? 'message' : 'messages';
    final kind = origins.length > 1
        ? ' · voice and text'
        : origins.contains(MessageOrigin.spoken)
        ? ' · voice'
        : ' · text';
    return '$count $noun$kind';
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.fromLTRB(20, 24, 20, 14),
      decoration: const BoxDecoration(
        border: Border(bottom: BorderSide(color: AppColors.line)),
      ),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Semantics(
                  header: true,
                  child: Text(
                    state.title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      fontFamily: AppFonts.spaceGrotesk,
                      fontSize: 22,
                      fontWeight: FontWeight.w600,
                      color: AppColors.text,
                    ),
                  ),
                ),
                const SizedBox(height: 2),
                Text(_subtitle, style: AppText.caption),
              ],
            ),
          ),
          const SizedBox(width: 12),
          Opacity(
            opacity: onNewConversation == null ? 0.5 : 1,
            child: CircleIconButton(
              icon: AppIcon.plus,
              semanticLabel: 'New conversation',
              onPressed: onNewConversation,
            ),
          ),
        ],
      ),
    );
  }
}

class _EmptyState extends StatelessWidget {
  const _EmptyState();

  @override
  Widget build(BuildContext context) => const Center(
    child: Padding(
      padding: EdgeInsets.symmetric(horizontal: 40),
      child: Text(
        'Ask Hermes anything. Type below or tap the mic to talk.',
        textAlign: TextAlign.center,
        style: AppText.bodyMuted,
      ),
    ),
  );
}

// ------------------------------------------------------------- message list

class _MessageList extends ConsumerStatefulWidget {
  const _MessageList({required this.state});

  final ConversationState state;

  @override
  ConsumerState<_MessageList> createState() => _MessageListState();
}

class _MessageListState extends ConsumerState<_MessageList> {
  final ScrollController _scroll = ScrollController();
  bool _nearBottom = true;

  @override
  void initState() {
    super.initState();
    _scroll.addListener(_onScroll);
    _scheduleScroll(force: true);
  }

  @override
  void didUpdateWidget(_MessageList old) {
    super.didUpdateWidget(old);
    if (!identical(old.state.messages, widget.state.messages)) {
      _scheduleScroll();
    }
  }

  @override
  void dispose() {
    _scroll.dispose();
    super.dispose();
  }

  void _onScroll() {
    if (_scroll.hasClients) {
      _nearBottom = _scroll.position.extentAfter < 120;
    }
  }

  void _scheduleScroll({bool force = false}) {
    if (!force && !_nearBottom) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !_scroll.hasClients) return;
      _scroll.jumpTo(_scroll.position.maxScrollExtent);
    });
  }

  @override
  Widget build(BuildContext context) {
    final messages = widget.state.messages;
    final speaking = ref.watch(
      voiceSessionControllerProvider.select(
        (s) => s.phase == VoicePhase.speaking,
      ),
    );
    final actions = ref.read(conversationControllerProvider.notifier);
    final voice = ref.read(voiceSessionControllerProvider.notifier);
    return ListView.separated(
      controller: _scroll,
      padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 18),
      itemCount: messages.length,
      separatorBuilder: (_, _) => const SizedBox(height: 14),
      itemBuilder: (context, i) {
        final m = messages[i];
        return switch (m.role) {
          MessageRole.user => _UserBubble(message: m),
          MessageRole.tool => _ToolRow(name: m.toolName ?? 'tool'),
          MessageRole.assistant => _AssistantMessage(
            message: m,
            isLast: i == messages.length - 1,
            speaking: speaking,
            onPlay: () => unawaited(voice.speakOnce(m.text)),
            onStopSpeaking: () => unawaited(voice.end()),
            onCancel: () => unawaited(actions.cancel()),
            onRetry: () => actions.retryLast(),
          ),
        };
      },
    );
  }
}

class _UserBubble extends StatelessWidget {
  const _UserBubble({required this.message});

  final ChatMessage message;

  @override
  Widget build(BuildContext context) {
    final spoken = message.origin == MessageOrigin.spoken;
    return Align(
      alignment: Alignment.centerRight,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 280),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.end,
          mainAxisSize: MainAxisSize.min,
          children: [
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
              decoration: const BoxDecoration(
                color: AppColors.surface2,
                borderRadius: BorderRadius.only(
                  topLeft: Radius.circular(16),
                  topRight: Radius.circular(16),
                  bottomRight: Radius.circular(4),
                  bottomLeft: Radius.circular(16),
                ),
              ),
              child: SelectableText(
                message.text,
                style: const TextStyle(
                  fontFamily: AppFonts.inter,
                  fontSize: 15,
                  height: 1.45,
                  color: AppColors.text,
                ),
              ),
            ),
            const SizedBox(height: 4),
            if (spoken)
              const Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  AppIconView(AppIcon.mic, size: 12, color: AppColors.teal),
                  SizedBox(width: 5),
                  Flexible(
                    child: Text(
                      'Spoken · transcribed on device',
                      style: TextStyle(
                        fontFamily: AppFonts.inter,
                        fontSize: 11,
                        color: AppColors.teal,
                      ),
                    ),
                  ),
                ],
              )
            else
              const Text(
                'Typed',
                style: TextStyle(
                  fontFamily: AppFonts.inter,
                  fontSize: 11,
                  color: AppColors.muted,
                ),
              ),
          ],
        ),
      ),
    );
  }
}

class _ToolRow extends StatelessWidget {
  const _ToolRow({required this.name});

  final String name;

  @override
  Widget build(BuildContext context) {
    return Align(
      alignment: Alignment.centerLeft,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
        decoration: BoxDecoration(
          border: Border.all(color: AppColors.line),
          borderRadius: BorderRadius.circular(10),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            const AppIconView(
              AppIcon.check,
              size: 14,
              color: AppColors.amber,
              strokeWidth: 2.2,
            ),
            const SizedBox(width: 10),
            const Text('Hermes used a tool', style: AppText.caption),
            const SizedBox(width: 10),
            Flexible(
              child: Text(
                name,
                overflow: TextOverflow.ellipsis,
                style: AppText.mono(12),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _AssistantMessage extends StatelessWidget {
  const _AssistantMessage({
    required this.message,
    required this.isLast,
    required this.speaking,
    required this.onPlay,
    required this.onStopSpeaking,
    required this.onCancel,
    required this.onRetry,
  });

  final ChatMessage message;
  final bool isLast;
  final bool speaking;
  final VoidCallback onPlay;
  final VoidCallback onStopSpeaking;
  final VoidCallback onCancel;
  final VoidCallback onRetry;

  static const TextStyle _bodyStyle = TextStyle(
    fontFamily: AppFonts.inter,
    fontSize: 15,
    height: 1.5,
    color: AppColors.text,
  );

  @override
  Widget build(BuildContext context) {
    final m = message;
    final hasText = m.text.isNotEmpty;
    final pending = m.status == MessageStatus.pending;
    final children = <Widget>[
      const Text(
        'Hermes',
        style: TextStyle(
          fontFamily: AppFonts.inter,
          fontSize: 12,
          fontWeight: FontWeight.w600,
          color: AppColors.amber,
        ),
      ),
    ];

    if (pending && !hasText) {
      children.add(_WorkingIndicator(startedAt: m.createdAt));
      children.add(
        _TextAction(
          label: 'Stop',
          icon: AppIcon.stop,
          color: AppColors.danger,
          onTap: onCancel,
        ),
      );
    } else {
      if (hasText) {
        children.add(SelectableText(m.text, style: _bodyStyle));
      }
      switch (m.status) {
        case MessageStatus.pending:
          children.add(
            _TextAction(
              label: 'Stop',
              icon: AppIcon.stop,
              color: AppColors.danger,
              onTap: onCancel,
            ),
          );
        case MessageStatus.complete:
          if (hasText) {
            children.add(
              speaking
                  ? _TextAction(
                      label: 'Stop',
                      icon: AppIcon.stop,
                      color: AppColors.muted,
                      onTap: onStopSpeaking,
                    )
                  : _TextAction(
                      label: 'Play again',
                      icon: AppIcon.play,
                      color: AppColors.muted,
                      onTap: onPlay,
                    ),
            );
          }
        case MessageStatus.failed:
          children.add(
            Text(
              m.error ?? 'Something went wrong.',
              style: const TextStyle(
                fontFamily: AppFonts.inter,
                fontSize: 13,
                color: AppColors.danger,
              ),
            ),
          );
          if (isLast) {
            children.add(
              _TextAction(
                label: 'Retry',
                color: AppColors.danger,
                onTap: onRetry,
              ),
            );
          }
        case MessageStatus.cancelled:
          children.add(const Text('Stopped', style: AppText.caption));
      }
    }

    return Align(
      alignment: Alignment.centerLeft,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 300),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            for (var i = 0; i < children.length; i++) ...[
              if (i > 0)
                SizedBox(height: i == 1 && pending && !hasText ? 6 : 4),
              children[i],
            ],
          ],
        ),
      ),
    );
  }
}

/// Borderless text button with an optional leading icon and a 44px target.
class _TextAction extends StatelessWidget {
  const _TextAction({
    required this.label,
    required this.color,
    required this.onTap,
    this.icon,
  });

  final String label;
  final AppIcon? icon;
  final Color color;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    label: label,
    excludeSemantics: true,
    child: GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: ConstrainedBox(
        constraints: const BoxConstraints(minHeight: 44, minWidth: 44),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 2),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              if (icon != null) ...[
                AppIconView(icon!, size: 14, color: color, strokeWidth: 2),
                const SizedBox(width: 6),
              ],
              Text(
                label,
                style: TextStyle(
                  fontFamily: AppFonts.inter,
                  fontSize: 12,
                  color: color,
                ),
              ),
            ],
          ),
        ),
      ),
    ),
  );
}

/// Three cycling dots plus "Working…" and, after 5 seconds, the elapsed time.
class _WorkingIndicator extends StatefulWidget {
  const _WorkingIndicator({required this.startedAt});

  final DateTime startedAt;

  @override
  State<_WorkingIndicator> createState() => _WorkingIndicatorState();
}

class _WorkingIndicatorState extends State<_WorkingIndicator> {
  static const List<Color> _cycle = [
    AppColors.amber,
    AppColors.muted,
    AppColors.line,
  ];

  Timer? _timer;
  int _step = 0;

  @override
  void initState() {
    super.initState();
    _timer = Timer.periodic(const Duration(milliseconds: 400), (_) {
      if (mounted) setState(() => _step++);
    });
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final elapsed = DateTime.now().difference(widget.startedAt).inSeconds;
    final label = elapsed >= 5 ? 'Working… $elapsed s' : 'Working…';
    return Semantics(
      liveRegion: true,
      label: label,
      excludeSemantics: true,
      child: SizedBox(
        height: 24,
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            for (var i = 0; i < 3; i++) ...[
              if (i > 0) const SizedBox(width: 5),
              Container(
                width: 6,
                height: 6,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  color: _cycle[(i + _step) % 3],
                ),
              ),
            ],
            const SizedBox(width: 6),
            Text(
              label,
              style: const TextStyle(
                fontFamily: AppFonts.inter,
                fontSize: 13,
                color: AppColors.muted,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

// ----------------------------------------------------------------- composer

class _Composer extends StatefulWidget {
  const _Composer({required this.onSend, required this.onVoice});

  final void Function(String text) onSend;
  final VoidCallback onVoice;

  @override
  State<_Composer> createState() => _ComposerState();
}

class _ComposerState extends State<_Composer> {
  final TextEditingController _text = TextEditingController();
  final FocusNode _focus = FocusNode();

  @override
  void initState() {
    super.initState();
    _text.addListener(() => setState(() {}));
  }

  @override
  void dispose() {
    _text.dispose();
    _focus.dispose();
    super.dispose();
  }

  bool get _hasText => _text.text.trim().isNotEmpty;

  void _send() {
    final value = _text.text.trim();
    if (value.isEmpty) return;
    widget.onSend(value);
    _text.clear();
    _focus.requestFocus();
  }

  @override
  Widget build(BuildContext context) {
    const border = OutlineInputBorder(
      borderRadius: BorderRadius.all(Radius.circular(24)),
      borderSide: BorderSide(color: AppColors.line),
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 10, 20, 14),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.end,
        children: [
          Expanded(
            child: TextField(
              controller: _text,
              focusNode: _focus,
              minLines: 1,
              maxLines: 4,
              keyboardType: TextInputType.multiline,
              textInputAction: TextInputAction.send,
              textCapitalization: TextCapitalization.sentences,
              cursorColor: AppColors.amber,
              onSubmitted: (_) => _send(),
              style: const TextStyle(
                fontFamily: AppFonts.inter,
                fontSize: 15,
                color: AppColors.text,
              ),
              decoration: const InputDecoration(
                hintText: 'Message Hermes',
                hintStyle: TextStyle(
                  fontFamily: AppFonts.inter,
                  fontSize: 15,
                  color: AppColors.muted,
                ),
                filled: true,
                fillColor: AppColors.surface,
                isDense: true,
                constraints: BoxConstraints(minHeight: 48),
                contentPadding: EdgeInsets.symmetric(
                  horizontal: 16,
                  vertical: 14,
                ),
                border: border,
                enabledBorder: border,
                focusedBorder: border,
              ),
            ),
          ),
          const SizedBox(width: 10),
          _hasText
              ? CircleIconButton(
                  icon: AppIcon.send,
                  semanticLabel: 'Send message',
                  size: 48,
                  background: AppColors.amber,
                  iconColor: AppColors.onAmber,
                  bordered: false,
                  onPressed: _send,
                )
              : CircleIconButton(
                  icon: AppIcon.mic,
                  semanticLabel: 'Switch to voice',
                  size: 48,
                  background: AppColors.amber,
                  iconColor: AppColors.onAmber,
                  bordered: false,
                  onPressed: widget.onVoice,
                ),
        ],
      ),
    );
  }
}
