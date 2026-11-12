import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../../connection/connection_controller.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/app_icons.dart';
import '../../core/widgets/app_widgets.dart';
import '../../hermes/hermes_http_client.dart' show normalizeServerUrl;
import '../../routing/app_router.dart';
import '../../settings/settings_controller.dart';

/// First-run screen: enter the server, test it, then start a voice session.
class ConnectScreen extends ConsumerStatefulWidget {
  const ConnectScreen({super.key});

  @override
  ConsumerState<ConnectScreen> createState() => _ConnectScreenState();
}

class _ConnectScreenState extends ConsumerState<ConnectScreen> {
  late final TextEditingController _url;
  final TextEditingController _key = TextEditingController();

  /// Key used by the last test (or loaded from storage); null = unknown.
  String? _testedKey;
  bool _testedWithKey = false;

  @override
  void initState() {
    super.initState();
    _url = TextEditingController(
      text: ref.read(settingsControllerProvider).serverUrl ?? '',
    );
    _url.addListener(_onEdited);
    _key.addListener(_onEdited);
    _prefillKey();
  }

  Future<void> _prefillKey() async {
    final stored = await ref
        .read(connectionControllerProvider.notifier)
        .storedApiKey();
    if (!mounted || stored == null || _key.text.isNotEmpty) return;
    _key.text = stored;
    _testedKey = stored;
    _testedWithKey = true;
  }

  void _onEdited() => setState(() {});

  @override
  void dispose() {
    _url.dispose();
    _key.dispose();
    super.dispose();
  }

  Future<void> _test() async {
    FocusScope.of(context).unfocus();
    final key = _key.text.trim();
    _testedKey = key;
    _testedWithKey = key.isNotEmpty;
    await ref
        .read(connectionControllerProvider.notifier)
        .connect(url: _url.text, apiKey: key);
  }

  /// True when the connected result still describes what is typed in the form.
  bool _matchesConnected(ServerConnectionState conn) {
    if (conn.status != ConnectionStatus.connected) return false;
    final typed = normalizeServerUrl(_url.text)?.toString();
    return typed != null &&
        typed == conn.serverUrl &&
        _key.text.trim() == (_testedKey ?? '');
  }

  @override
  Widget build(BuildContext context) {
    final conn = ref.watch(connectionControllerProvider);
    final checking = conn.status == ConnectionStatus.checking;
    final canStart = _matchesConnected(conn);

    return Scaffold(
      backgroundColor: AppColors.background,
      body: SafeArea(
        child: LayoutBuilder(
          builder: (context, constraints) => SingleChildScrollView(
            keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
            padding: const EdgeInsets.fromLTRB(20, 36, 20, 24),
            child: ConstrainedBox(
              constraints: BoxConstraints(
                minHeight: constraints.maxHeight - 36 - 24,
              ),
              child: IntrinsicHeight(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    const _Header(),
                    const SizedBox(height: 22),
                    _field(
                      label: 'Server URL',
                      controller: _url,
                      hint: 'http://192.168.1.10:8642',
                      semanticLabel: 'Server URL',
                      keyboardType: TextInputType.url,
                      obscure: false,
                    ),
                    const SizedBox(height: 14),
                    _field(
                      label: 'API key',
                      optional: true,
                      controller: _key,
                      hint: 'Paste key',
                      semanticLabel: 'API key, optional',
                      keyboardType: TextInputType.visiblePassword,
                      obscure: true,
                      helper: "Stored in the phone's secure keystore.",
                    ),
                    const SizedBox(height: 14),
                    OutlineAmberButton(
                      label: 'Test connection',
                      busy: checking,
                      onPressed: checking ? null : _test,
                    ),
                    const SizedBox(height: 22),
                    _ServerCheckCard(conn: conn, keyEntered: _testedWithKey),
                    const Spacer(),
                    const SizedBox(height: 22),
                    PrimaryButton(
                      label: 'Start voice session',
                      trailingIcon: AppIcon.arrowRight,
                      onPressed: canStart
                          ? () => context.go(AppRoutes.voice)
                          : null,
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _field({
    required String label,
    required TextEditingController controller,
    required String hint,
    required String semanticLabel,
    required TextInputType keyboardType,
    required bool obscure,
    bool optional = false,
    String? helper,
  }) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text.rich(
          TextSpan(
            text: label,
            style: const TextStyle(
              fontFamily: AppFonts.inter,
              fontSize: 13,
              fontWeight: FontWeight.w500,
              color: AppColors.text,
            ),
            children: [
              if (optional)
                const TextSpan(
                  text: ' (optional)',
                  style: TextStyle(
                    fontWeight: FontWeight.w400,
                    color: AppColors.muted,
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: 6),
        Semantics(
          label: semanticLabel,
          textField: true,
          child: ExcludeSemantics(
            child: SizedBox(
              height: 48,
              child: TextField(
                controller: controller,
                obscureText: obscure,
                enableSuggestions: !obscure,
                autocorrect: false,
                keyboardType: keyboardType,
                textInputAction: obscure
                    ? TextInputAction.done
                    : TextInputAction.next,
                style: AppText.mono(14),
                cursorColor: AppColors.amber,
                decoration: InputDecoration(
                  hintText: hint,
                  hintStyle: AppText.mono(14, color: AppColors.muted),
                  filled: true,
                  fillColor: AppColors.surface,
                  contentPadding: const EdgeInsets.symmetric(horizontal: 14),
                  enabledBorder: _border(AppColors.line),
                  focusedBorder: _border(AppColors.amber),
                  border: _border(AppColors.line),
                ),
              ),
            ),
          ),
        ),
        if (helper != null) ...[
          const SizedBox(height: 6),
          Text(helper, style: AppText.caption),
        ],
      ],
    );
  }

  OutlineInputBorder _border(Color color) => OutlineInputBorder(
    borderRadius: BorderRadius.circular(12),
    borderSide: BorderSide(color: color),
  );
}

class _Header extends StatelessWidget {
  const _Header();

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(
        'HERMES VOICE PROXY',
        style: AppText.eyebrow.copyWith(color: AppColors.amber),
      ),
      const SizedBox(height: 8),
      Semantics(
        header: true,
        child: Text(
          'Connect to your Hermes server',
          style: AppText.h1.copyWith(height: 1.15),
        ),
      ),
      const SizedBox(height: 8),
      Text(
        'The app checks what the server can do, then picks the voice route '
        'for you.',
        style: AppText.bodyMuted.copyWith(height: 1.5),
      ),
    ],
  );
}

enum _RowTone { good, neutral, bad }

class _ServerCheckCard extends StatelessWidget {
  const _ServerCheckCard({required this.conn, required this.keyEntered});

  final ServerConnectionState conn;
  final bool keyEntered;

  @override
  Widget build(BuildContext context) {
    final caps = conn.capabilities;
    final checked =
        conn.status == ConnectionStatus.connected ||
        conn.status == ConnectionStatus.failed;

    final (reachTone, reachText) = switch (conn.reachable) {
      true => (_RowTone.good, 'Yes'),
      false => (_RowTone.bad, 'No'),
      null => (_RowTone.neutral, '—'),
    };

    final (chatTone, chatText) = conn.authorized == false
        ? (_RowTone.bad, keyEntered ? 'Key rejected' : 'Key required')
        : caps == null
        ? (_RowTone.neutral, '—')
        : caps.chatStreaming
        ? (_RowTone.good, 'Streaming')
        : (_RowTone.neutral, 'No streaming');

    final (voiceTone, voiceText) = caps == null
        ? (_RowTone.neutral, '—')
        : caps.hasNativeVoice
        ? (_RowTone.good, 'Available')
        : (_RowTone.neutral, 'Not found');

    return Container(
      decoration: BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: AppColors.line),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Padding(
            padding: EdgeInsets.fromLTRB(16, 14, 16, 6),
            child: SectionLabel('Server check'),
          ),
          _CheckRow(label: 'Reachable', value: reachText, tone: reachTone),
          _CheckRow(label: 'Agent chat', value: chatText, tone: chatTone),
          _CheckRow(
            label: 'Native voice model',
            value: voiceText,
            tone: voiceTone,
          ),
          if (checked) _Outcome(conn: conn) else const SizedBox(height: 6),
        ],
      ),
    );
  }
}

class _CheckRow extends StatelessWidget {
  const _CheckRow({
    required this.label,
    required this.value,
    required this.tone,
  });

  final String label;
  final String value;
  final _RowTone tone;

  @override
  Widget build(BuildContext context) {
    final (icon, color) = switch (tone) {
      _RowTone.good => (AppIcon.check, AppColors.amber),
      _RowTone.neutral => (AppIcon.dash, AppColors.muted),
      _RowTone.bad => (AppIcon.close, AppColors.danger),
    };
    return Semantics(
      container: true,
      label: '$label: $value',
      excludeSemantics: true,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
        child: Row(
          children: [
            AppIconView(icon, size: 18, color: color, strokeWidth: 2.2),
            const SizedBox(width: 12),
            Expanded(child: Text(label, style: AppText.body)),
            Text(
              value,
              style: TextStyle(
                fontFamily: AppFonts.inter,
                fontSize: 13,
                color: tone == _RowTone.bad
                    ? AppColors.danger
                    : AppColors.muted,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _Outcome extends StatelessWidget {
  const _Outcome({required this.conn});

  final ServerConnectionState conn;

  @override
  Widget build(BuildContext context) {
    final failed = conn.status == ConnectionStatus.failed;
    final native = conn.capabilities?.hasNativeVoice ?? false;

    final Color color;
    final String title;
    final String caption;
    if (failed) {
      color = AppColors.danger;
      title = 'Could not connect';
      caption = conn.error ?? 'Something went wrong.';
    } else if (native) {
      color = AppColors.amber;
      title = 'Hermes native voice is available';
      caption = "Audio can stream straight to the server's voice model.";
    } else {
      color = AppColors.teal;
      title = 'On-device voice will be used';
      caption = 'Speech recognition and speech output run on this phone.';
    }

    return Container(
      margin: const EdgeInsets.fromLTRB(12, 6, 12, 12),
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: color),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Semantics(
            liveRegion: true,
            child: Text(
              title,
              style: TextStyle(
                fontFamily: AppFonts.inter,
                fontSize: 13,
                fontWeight: FontWeight.w600,
                color: color,
              ),
            ),
          ),
          const SizedBox(height: 4),
          Text(caption, style: AppText.caption.copyWith(height: 1.45)),
          if (!failed && !native)
            Semantics(
              link: true,
              button: true,
              label: 'Choose models',
              excludeSemantics: true,
              child: GestureDetector(
                behavior: HitTestBehavior.opaque,
                onTap: () => context.go(AppRoutes.models),
                child: const SizedBox(
                  height: 44,
                  child: Align(
                    alignment: Alignment.centerLeft,
                    child: Text(
                      'Choose models',
                      style: TextStyle(
                        fontFamily: AppFonts.inter,
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: AppColors.amber,
                      ),
                    ),
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}
