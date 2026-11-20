part of 'settings_screen.dart';

/// "Hermes on this phone": the switch that lets Hermes set alarms and
/// reminders here, how to connect Hermes, and what is waiting. Renders
/// nothing where the phone side does not exist.
class _PhoneToolsSection extends ConsumerStatefulWidget {
  const _PhoneToolsSection();

  @override
  ConsumerState<_PhoneToolsSection> createState() => _PhoneToolsSectionState();
}

class _PhoneToolsSectionState extends ConsumerState<_PhoneToolsSection> {
  late final AppLifecycleListener _lifecycle;

  @override
  void initState() {
    super.initState();
    // Hermes may have scheduled something while the app was in the background.
    _lifecycle = AppLifecycleListener(
      onResume: () => ref.read(phoneToolsControllerProvider.notifier).refresh(),
    );
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final status = ref.watch(phoneToolsControllerProvider);
    if (!status.supported) return const SizedBox.shrink();
    final controller = ref.read(phoneToolsControllerProvider.notifier);

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const SizedBox(height: 18),
        const SectionLabel('Hermes on this phone'),
        const SizedBox(height: 8),
        _Group(
          children: [
            _SwitchRow(
              title: 'Alarms and reminders',
              caption: _caption(status),
              value: status.enabled,
              onChanged: controller.setEnabled,
            ),
            if (status.enabled) ...[
              _NavRow(
                title: 'Connect Hermes',
                value: status.hostPort ?? 'No Wi-Fi address',
                mono: status.hostPort != null,
                onTap: () => _showSheet(context, const _ConnectSheet()),
              ),
              _NavRow(
                title: 'Scheduled',
                value: status.items.isEmpty
                    ? 'Nothing yet'
                    : '${status.items.length} waiting',
                onTap: () {
                  controller.refresh();
                  _showSheet(context, const _ScheduledSheet());
                },
              ),
            ],
          ],
        ),
      ],
    );
  }

  String _caption(PhoneToolsStatus status) {
    if (!status.enabled) return 'Let Hermes set them on this phone';
    if (!status.running) return status.error ?? 'Starting…';
    if (!status.notificationsAllowed) {
      return 'Notifications are off, so nothing can be shown';
    }
    return 'Hermes can set them while this is on';
  }
}

Future<void> _showSheet(BuildContext context, Widget child) {
  return showModalBottomSheet<void>(
    context: context,
    backgroundColor: AppColors.surface,
    isScrollControlled: true,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
      side: BorderSide(color: AppColors.line),
    ),
    builder: (_) => SafeArea(child: SingleChildScrollView(child: child)),
  );
}

/// What to put in Hermes's config, with the key dotted out on screen.
class _ConnectSheet extends ConsumerStatefulWidget {
  const _ConnectSheet();

  @override
  ConsumerState<_ConnectSheet> createState() => _ConnectSheetState();
}

class _ConnectSheetState extends ConsumerState<_ConnectSheet> {
  bool _copied = false;

  @override
  Widget build(BuildContext context) {
    final status = ref.watch(phoneToolsControllerProvider);
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 20, 20, 16),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const SectionLabel('Connect Hermes'),
          const SizedBox(height: 10),
          Text(
            'Add this to ~/.hermes/config.yaml on the machine that runs '
            'Hermes, then restart Hermes. The phone and Hermes must be on '
            'the same network.',
            style: AppText.bodyMuted.copyWith(fontSize: 13, height: 1.4),
          ),
          const SizedBox(height: 12),
          Container(
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: AppColors.background,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: AppColors.line),
            ),
            child: Text(
              status.hermesConfig(revealKey: false),
              style: AppText.mono(12).copyWith(height: 1.5),
            ),
          ),
          const SizedBox(height: 10),
          Text(
            status.hostPort == null
                ? 'This phone has no Wi-Fi address right now. Connect to '
                      'Wi-Fi to see the address to use.'
                : 'Copying includes the access key. Anyone who has it can '
                      'set alarms on this phone, so keep it to yourself.',
            style: AppText.caption.copyWith(height: 1.4),
          ),
          const SizedBox(height: 14),
          PrimaryButton(
            label: _copied ? 'Copied' : 'Copy setup',
            height: 48,
            onPressed: () async {
              await Clipboard.setData(
                ClipboardData(text: status.hermesConfig(revealKey: true)),
              );
              if (mounted) setState(() => _copied = true);
            },
          ),
          const SizedBox(height: 10),
          OutlineAmberButton(
            label: 'New access key',
            onPressed: () async {
              await ref.read(phoneToolsControllerProvider.notifier).newKey();
              if (mounted) setState(() => _copied = false);
            },
          ),
          const SizedBox(height: 8),
          Text(
            'A new key stops the old one working. Copy the setup again '
            'afterwards.',
            style: AppText.caption.copyWith(height: 1.4),
          ),
        ],
      ),
    );
  }
}

/// The alarms and reminders waiting on the phone, each with a Cancel button.
class _ScheduledSheet extends ConsumerWidget {
  const _ScheduledSheet();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final items = ref.watch(phoneToolsControllerProvider).items;
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 20, 20, 12),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const SectionLabel('Scheduled'),
          const SizedBox(height: 10),
          if (items.isEmpty)
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: Text(
                'Nothing yet. Ask Hermes to set an alarm or to remind you '
                'of something.',
                style: AppText.bodyMuted.copyWith(fontSize: 13, height: 1.4),
              ),
            ),
          for (final item in items)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 8),
              child: Row(
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          _itemTitle(item),
                          style: AppText.body.copyWith(
                            fontSize: 15,
                            fontWeight: FontWeight.w500,
                          ),
                        ),
                        const SizedBox(height: 2),
                        Text(_itemWhen(item), style: AppText.caption),
                      ],
                    ),
                  ),
                  const SizedBox(width: 12),
                  Semantics(
                    button: true,
                    label: 'Cancel ${_itemTitle(item)}',
                    excludeSemantics: true,
                    child: InkWell(
                      borderRadius: BorderRadius.circular(8),
                      onTap: () => ref
                          .read(phoneToolsControllerProvider.notifier)
                          .cancel(item.id),
                      child: ConstrainedBox(
                        constraints: const BoxConstraints(
                          minWidth: 64,
                          minHeight: 44,
                        ),
                        child: Center(
                          child: Text(
                            'Cancel',
                            style: AppText.body.copyWith(
                              color: AppColors.danger,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }
}

String _itemTitle(ScheduledItem item) {
  if (item.text.isNotEmpty) return item.text;
  return item.isAlarm ? 'Alarm' : 'Reminder';
}

const _weekdays = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
const _months = [
  'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', //
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec',
];

/// "Alarm · Sun 22 Nov, 07:30 · every Mon, Tue".
String _itemWhen(ScheduledItem item) {
  final at = item.at;
  String two(int n) => n.toString().padLeft(2, '0');
  final when =
      '${_weekdays[at.weekday - 1]} ${at.day} ${_months[at.month - 1]}, '
      '${two(at.hour)}:${two(at.minute)}';
  final kind = item.isAlarm ? 'Alarm' : 'Reminder';
  if (item.repeatDays.isEmpty) return '$kind · $when';
  final days = item.repeatDays.length == 7
      ? 'day'
      : item.repeatDays.map((d) => _weekdays[d - 1]).join(', ');
  return '$kind · $when · every $days';
}
