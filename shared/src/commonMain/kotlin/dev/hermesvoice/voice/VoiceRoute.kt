package dev.hermesvoice.voice

import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.settings.VoiceRoutePreference

/** The route actually in effect. */
enum class ActiveVoiceRoute {
    /** Speech is recognised and spoken on the phone; only text goes to Hermes. */
    onDevice,

    /** Audio streams straight to the server's voice model. */
    hermesNative,

    /** "Always Hermes" was chosen but the server has no voice: text chat only. */
    textOnly,
}

/**
 * Voice router: decides who does the speech work for a session. Pure
 * function of the user's preference and the probed capability flags.
 *
 * [caps] is null while the server has not been probed; that is treated as
 * "no native voice". With [phoneOnly] there is no server tier at all, so the phone does
 * everything whatever the preference says.
 */
fun resolveVoiceRoute(
    preference: VoiceRoutePreference,
    caps: HermesCapabilities?,
    phoneOnly: Boolean = false,
): ActiveVoiceRoute {
    if (phoneOnly) return ActiveVoiceRoute.onDevice
    val native = caps?.hasNativeVoice ?: false
    return when (preference) {
        VoiceRoutePreference.automatic ->
            if (native) ActiveVoiceRoute.hermesNative else ActiveVoiceRoute.onDevice
        VoiceRoutePreference.onDevice -> ActiveVoiceRoute.onDevice
        VoiceRoutePreference.hermes ->
            if (native) ActiveVoiceRoute.hermesNative else ActiveVoiceRoute.textOnly
    }
}
