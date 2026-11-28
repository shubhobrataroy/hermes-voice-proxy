package dev.hermesvoice.testing

import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.platform.ArchiveExtractor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.FileSystem
import okio.Path

/** Id of [testVoice]. */
const val TEST_VOICE_ID = "test-voice"

/**
 * A second downloadable voice that exists only in tests, so a test can switch
 * between two installed voices. The catalogue has one (Kokoro) since Piper
 * Lessac was retired.
 */
val testVoice: ModelSpec = defaultModelCatalog.first { it.id == ModelIds.kokoro }
    .copy(id = TEST_VOICE_ID, name = "Test Voice")

/** [defaultModelCatalog] plus [testVoice]. */
val catalogWithTestVoice: List<ModelSpec> = defaultModelCatalog + testVoice

/**
 * In-memory [ModelManager] that records calls. Tests script it with
 * [setStatus]; [onDownload] and [onCancel] let a test react to a call (for
 * instance to move the model through phases while "downloading").
 */
class FakeModelManager(
    override val catalog: List<ModelSpec>,
    initial: Map<String, ModelStatus> = emptyMap(),
) : ModelManager {
    private val state = MutableStateFlow(
        catalog.associate { it.id to ModelStatus() } + initial,
    )

    val downloads = mutableListOf<String>()
    val cancels = mutableListOf<String>()
    val deletes = mutableListOf<String>()

    /** Runs inside [download] after the call is recorded. */
    var onDownload: (suspend (String) -> Unit)? = null

    /** Runs inside [cancel] after the call is recorded. */
    var onCancel: (suspend (String) -> Unit)? = null

    override val statuses: StateFlow<Map<String, ModelStatus>> = state.asStateFlow()

    fun setStatus(id: String, status: ModelStatus) {
        state.value = state.value + (id to status)
    }

    override suspend fun init() {}

    override suspend fun download(id: String) {
        downloads.add(id)
        onDownload?.invoke(id)
    }

    override suspend fun cancel(id: String) {
        cancels.add(id)
        onCancel?.invoke(id)
    }

    override suspend fun delete(id: String) {
        deletes.add(id)
        setStatus(id, ModelStatus())
    }

    override fun installedPath(id: String): String? =
        if (state.value[id]?.phase == ModelPhase.installed) "/fake/$id" else null

    override fun spec(id: String): ModelSpec? = catalog.firstOrNull { it.id == id }

    override suspend fun dispose() {}
}

/**
 * [ArchiveExtractor] that records its calls and writes a scripted set of
 * files instead of unpacking: [entries] maps a path relative to the output
 * folder to its bytes. Set [failure] to make it throw.
 */
class FakeArchiveExtractor(
    private val fileSystem: FileSystem,
    var entries: Map<String, ByteArray> = emptyMap(),
    var failure: Exception? = null,
) : ArchiveExtractor {
    /** Archive and output folder of each call, in order. */
    val calls = mutableListOf<Pair<Path, Path>>()

    override suspend fun extractTarBz2(archive: Path, outDir: Path) {
        calls.add(archive to outDir)
        failure?.let { throw it }
        for ((name, bytes) in entries) {
            val target = outDir / name
            target.parent?.let { fileSystem.createDirectories(it) }
            fileSystem.write(target) { write(bytes) }
        }
    }
}
