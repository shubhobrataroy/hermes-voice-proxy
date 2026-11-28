package dev.hermesvoice.models

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Starts model downloads that should keep going without the screen that asked for them. The
 * work itself is always [ModelManager.download], so progress shows in
 * [ModelManager.statuses] whichever scheduler runs it.
 *
 * On Android this is WorkManager: downloads go on in the background, come back after the app is
 * killed or the phone restarts, and wait for Wi‑Fi when [enqueue] is told to. Elsewhere they run
 * in the app process ([InProcessDownloadScheduler]).
 */
interface ModelDownloadScheduler {
    /** Queues [ids] in order. With [wifiOnly], a download waits for an unmetered network. */
    fun enqueue(ids: List<String>, wifiOnly: Boolean)

    /** Stops [id], keeping what was fetched so far. */
    fun cancel(id: String)
}

/** Runs downloads on [scope], one after another. They stop with the process. */
class InProcessDownloadScheduler(
    private val manager: ModelManager,
    private val scope: CoroutineScope,
) : ModelDownloadScheduler {
    override fun enqueue(ids: List<String>, wifiOnly: Boolean) {
        if (ids.isEmpty()) return
        scope.launch { for (id in ids) manager.download(id) }
    }

    override fun cancel(id: String) {
        scope.launch { manager.cancel(id) }
    }
}
