package dev.hermesvoice.servers

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * DNS-SD service type a Hermes server announces on the LAN. Hermes does not
 * announce itself yet; a server can be made findable with, for example,
 * `avahi-publish-service hermes _hermes._tcp 8642` (see ROADMAP.md).
 */
const val HERMES_SERVICE_TYPE = "_hermes._tcp"

/**
 * Finds Hermes servers on the local network. [found] lists what is announced
 * right now, saved or not; the Servers screen leaves out the saved ones.
 */
interface ServerDiscovery {
    val found: StateFlow<List<DiscoveredServer>>

    /** Starts looking. Calling it while running does nothing. */
    fun start()

    /** Stops looking and clears [found]. */
    fun stop()
}

/** For platforms that cannot look (desktop, iOS for now): nothing is ever found. */
object NoServerDiscovery : ServerDiscovery {
    private val none = MutableStateFlow<List<DiscoveredServer>>(emptyList()).asStateFlow()
    override val found: StateFlow<List<DiscoveredServer>> = none

    override fun start() = Unit

    override fun stop() = Unit
}
