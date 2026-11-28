package dev.hermesvoice.servers

import dev.hermesvoice.hermes.HermesCapabilities
import kotlinx.serialization.Serializable

/** What a server could do the last time it was checked. */
@Serializable
data class ServerCapabilities(
    /** It answered an authenticated call: chat with the agent works. */
    val agentChat: Boolean = false,
    /** Replies stream (SSE). */
    val streaming: Boolean = false,
    /** It has a voice of its own; otherwise this phone listens and speaks. */
    val serverVoice: Boolean = false,
) {
    companion object {
        fun from(caps: HermesCapabilities): ServerCapabilities = ServerCapabilities(
            agentChat = true,
            streaming = caps.chatStreaming,
            serverVoice = caps.hasNativeVoice,
        )
    }
}

/** A profile route on a saved server. The empty route is its root. */
@Serializable
data class HermesProfile(
    val route: String = "",
    val label: String = "Default",
    val hasApiKey: Boolean = false,
    val lastSeen: Long? = null,
    val capabilities: ServerCapabilities? = null,
)

/**
 * One saved Hermes server. The API key is never part of this: it lives in
 * [ServerKeyStore] (secure storage); [hasApiKey] only says whether one is kept.
 */
@Serializable
data class ServerProfile(
    val id: String,
    val name: String,
    /** Normalised, e.g. `http://192.168.1.10:8642`. */
    val baseUrl: String,
    val hasApiKey: Boolean = false,
    /** When it last passed a check, in epoch milliseconds; null when never. */
    val lastSeen: Long? = null,
    val capabilities: ServerCapabilities? = null,
    val profiles: List<HermesProfile> = listOf(HermesProfile()),
    val lastProfileRoute: String = "",
    val dashboardUrl: String = "",
) {
    fun profile(route: String): HermesProfile? = profiles.firstOrNull { it.route == route }
}

/** The saved servers, in the order the user sees them, and which one is in use. */
@Serializable
data class ServerList(
    val servers: List<ServerProfile> = emptyList(),
    val activeId: String? = null,
    /** Move to the next online server when the one in use drops. */
    val autoSwitch: Boolean = false,
) {
    val activeRoute: String get() = active?.lastProfileRoute ?: ""
    val active: ServerProfile? get() = servers.firstOrNull { it.id == activeId }

    fun byId(id: String): ServerProfile? = servers.firstOrNull { it.id == id }

    fun byUrl(baseUrl: String): ServerProfile? = servers.firstOrNull { it.baseUrl == baseUrl }
}

/** A Hermes server announced on the local network. */
data class DiscoveredServer(
    /** The announced service name, e.g. `hermes-pi`. */
    val name: String,
    /** e.g. `http://hermes-pi.local:8642`. */
    val baseUrl: String,
)
