/// Voice router: decides who does the speech work for a session.
library;

import '../hermes/hermes_models.dart';
import '../settings/app_settings.dart';

/// The route actually in effect.
enum ActiveVoiceRoute {
  /// Speech is recognised and spoken on the phone; only text goes to Hermes.
  onDevice,

  /// Audio streams straight to the server's voice model.
  hermesNative,

  /// "Always Hermes" was chosen but the server has no voice: text chat only.
  textOnly,
}

/// Pure function of the user's preference and the probed capability flags.
///
/// [caps] is null while the server has not been probed; that is treated as
/// "no native voice".
ActiveVoiceRoute resolveVoiceRoute(
  VoiceRoutePreference preference,
  HermesCapabilities? caps,
) {
  final native = caps?.hasNativeVoice ?? false;
  switch (preference) {
    case VoiceRoutePreference.automatic:
      return native ? ActiveVoiceRoute.hermesNative : ActiveVoiceRoute.onDevice;
    case VoiceRoutePreference.onDevice:
      return ActiveVoiceRoute.onDevice;
    case VoiceRoutePreference.hermes:
      return native ? ActiveVoiceRoute.hermesNative : ActiveVoiceRoute.textOnly;
  }
}
