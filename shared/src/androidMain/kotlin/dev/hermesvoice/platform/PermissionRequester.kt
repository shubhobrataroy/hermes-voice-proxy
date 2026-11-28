package dev.hermesvoice.platform

import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Asks for one runtime [permission]. Owned by the Activity: construct it in `onCreate` (before
 * the activity is STARTED) because it registers an activity-result launcher. [request] may be
 * called from any thread; the dialog is shown from the main thread.
 */
class PermissionRequester(private val activity: ComponentActivity, private val permission: String) {
    // Main thread only.
    private var pending: CompletableDeferred<Boolean>? = null

    private val launcher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val waiting = pending
        pending = null
        waiting?.complete(granted)
    }

    /** Answers a waiting [request] with false: its Activity is going away. Main thread only. */
    fun cancel() {
        pending?.complete(false)
        pending = null
    }

    /**
     * True when the permission is (or becomes) granted. Returns at once when already granted;
     * concurrent calls share one dialog.
     */
    suspend fun request(): Boolean = withContext(Dispatchers.Main.immediate) {
        if (granted()) return@withContext true
        val existing = pending
        if (existing != null) return@withContext existing.await()
        val waiting = CompletableDeferred<Boolean>()
        pending = waiting
        launcher.launch(permission)
        waiting.await()
    }

    private fun granted(): Boolean =
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
