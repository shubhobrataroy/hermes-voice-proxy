package dev.hermesvoice.models

import dev.hermesvoice.platform.ArchiveExtractor
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.Buffer
import okio.FileSystem
import okio.HashingSource
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val MB = 1024L * 1024L
private const val STORAGE_HEADROOM = 128L * MB
private val STALL_TIMEOUT = 30.seconds
private val PROGRESS_INTERVAL = 250.milliseconds
private const val MARKER_NAME = ".installed"
private const val CHECKSUM_MESSAGE = "Checksum failed. Retry to download a fresh copy."
private const val CHUNK_BYTES = 64 * 1024

/**
 * Disk-backed [ModelManager]: resumable single-connection downloads with
 * SHA-256 verification and `.tar.bz2` unpacking.
 *
 * Layout: `<root>/<id>/<file.path>` final files, `<file.path>.part` while a
 * file is arriving (its length is the resume offset), `.installed` marker
 * written last.
 *
 * Every download runs as one coroutine in [scope]; the manager's state is
 * confined to a single-threaded view of [dispatcher], so downloads of
 * different models interleave but never race.
 *
 * @param freeSpace free bytes on the volume holding [root], or null when the
 *   platform cannot tell (which never blocks a download).
 * @param attempts consecutive transient failures tolerated per file.
 * @param retryDelay base of the back-off: the n-th failure in a row waits
 *   `retryDelay * n`.
 * @param retired ids of models no longer offered; [init] deletes their
 *   folders under [root].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FileModelManager(
    private val root: Path,
    private val fileSystem: FileSystem,
    private val http: HttpClient,
    private val extractor: ArchiveExtractor,
    private val freeSpace: () -> Long?,
    catalog: List<ModelSpec> = defaultModelCatalog,
    private val retired: Set<String> = retiredModelIds,
    private val scope: CoroutineScope,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val attempts: Int = 4,
    private val retryDelay: Duration = 1.seconds,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : ModelManager {
    private val serial: CoroutineDispatcher = dispatcher.limitedParallelism(1)

    override val catalog: List<ModelSpec> = catalog.toList()

    /** Always current; [published] follows it, throttled. */
    private val latest = HashMap<String, ModelStatus>()
    private val published = MutableStateFlow<Map<String, ModelStatus>>(emptyMap())
    private val jobs = HashMap<String, Job>()
    private val lastEmit = HashMap<String, TimeMark>()
    private var disposed = false

    init {
        for (s in this.catalog) latest[s.id] = ModelStatus(totalBytes = s.downloadBytes)
        published.value = latest.toMap()
    }

    override val statuses: StateFlow<Map<String, ModelStatus>> = published.asStateFlow()

    override fun spec(id: String): ModelSpec? = catalog.firstOrNull { it.id == id }

    private fun dir(s: ModelSpec): Path = root / s.id

    override fun installedPath(id: String): String? {
        val s = spec(id) ?: return null
        if (statuses.value[id]?.phase != ModelPhase.installed) return null
        return dir(s).toString()
    }

    // ------------------------------------------------------------------ init

    override suspend fun init() = withContext(serial) {
        removeRetired()
        for (s in catalog) {
            if (jobs.containsKey(s.id)) continue
            latest[s.id] = statusFromDisk(s)
        }
        emit()
    }

    private fun removeRetired() {
        val known = catalog.map { it.id }.toSet()
        for (id in retired) {
            if (id in known || !safeRelativePath(id)) continue
            val dir = root / id
            try {
                if (fileSystem.exists(dir)) fileSystem.deleteRecursively(dir)
            } catch (_: IOException) {
                // Left for the next start; it never blocks the others.
            }
        }
    }

    private fun statusFromDisk(s: ModelSpec): ModelStatus {
        val total = s.downloadBytes
        if (!s.available || s.files.isEmpty()) return ModelStatus(totalBytes = total)
        if (markerValid(s)) {
            return ModelStatus(
                phase = ModelPhase.installed,
                receivedBytes = total,
                totalBytes = total,
            )
        }
        if (fileSystem.exists(dir(s) / MARKER_NAME)) {
            return ModelStatus(totalBytes = total) // installed under an old pin
        }
        val bytes = try {
            bytesOnDisk(s)
        } catch (_: IOException) {
            0L
        }
        if (bytes > 0) {
            return ModelStatus(
                phase = ModelPhase.paused,
                receivedBytes = bytes.coerceIn(0L, total),
                totalBytes = total,
            )
        }
        return ModelStatus(totalBytes = total)
    }

    private fun bytesOnDisk(s: ModelSpec): Long {
        var sum = 0L
        for (f in s.files) {
            val fin = dir(s) / f.path
            if (fileSystem.exists(fin)) {
                val len = fileSystem.metadata(fin).size ?: 0L
                if (len == f.size) {
                    sum += len
                    continue
                }
            }
            val part = partOf(fin)
            if (fileSystem.exists(part)) {
                sum += (fileSystem.metadata(part).size ?: 0L).coerceIn(0L, f.size)
            }
        }
        return sum
    }

    private fun partOf(path: Path): Path = "$path.part".toPath()

    private fun markerBody(s: ModelSpec): JsonObject = JsonObject(
        mapOf(
            "total" to JsonPrimitive(s.downloadBytes),
            "extracted" to JsonPrimitive(true),
            "files" to JsonArray(
                s.files.map {
                    JsonObject(
                        mapOf(
                            "path" to JsonPrimitive(it.path),
                            "sha256" to JsonPrimitive(it.sha256),
                        ),
                    )
                },
            ),
        ),
    )

    private fun markerValid(s: ModelSpec): Boolean = try {
        val file = dir(s) / MARKER_NAME
        if (!fileSystem.exists(file)) {
            false
        } else {
            val got: JsonElement = Json.parseToJsonElement(fileSystem.read(file) { readUtf8() })
            got == markerBody(s)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private fun writeMarker(s: ModelSpec) {
        val dir = dir(s)
        val tmp = dir / "$MARKER_NAME.tmp"
        fileSystem.write(tmp) {
            writeUtf8(markerBody(s).toString())
            flush()
        }
        fileSystem.atomicMove(tmp, dir / MARKER_NAME)
    }

    // -------------------------------------------------------------- download

    override suspend fun download(id: String) {
        val job = withContext(serial) {
            val s = spec(id)
            if (s == null || disposed) return@withContext null
            val running = jobs[id]?.takeIf { it.isActive }
            if (running != null) return@withContext running
            if (latest[id]?.phase == ModelPhase.installed) return@withContext null
            val started = scope.launch(serial) {
                val self = currentCoroutineContext()[Job]
                try {
                    runDownload(s)
                } finally {
                    withContext(NonCancellable) {
                        if (jobs[id] === self) jobs.remove(id)
                    }
                }
            }
            jobs[id] = started
            started
        }
        job?.join()
    }

    private suspend fun runDownload(s: ModelSpec) {
        val progress = Progress()
        try {
            if (!s.available) {
                set(s.id, latest.getValue(s.id).copy(error = s.unavailableReason))
                return
            }
            if (s.files.isEmpty()) {
                set(s.id, latest.getValue(s.id).copy(error = "Nothing to download."))
                return
            }
            for (f in s.files) {
                if (!safeRelativePath(f.path)) throw Fail("The model's file list is invalid.")
            }
            val dir = dir(s)
            fileSystem.createDirectories(dir)
            if (markerValid(s)) {
                set(
                    s.id,
                    ModelStatus(
                        phase = ModelPhase.installed,
                        receivedBytes = s.downloadBytes,
                        totalBytes = s.downloadBytes,
                    ),
                )
                return
            }
            // A stale marker (changed pin) means every file in the folder was
            // verified against the old pin: start over.
            if (fileSystem.exists(dir / MARKER_NAME)) {
                fileSystem.deleteRecursively(dir)
                fileSystem.createDirectories(dir)
            }

            val onDisk = bytesOnDisk(s)
            set(
                s.id,
                ModelStatus(
                    phase = ModelPhase.downloading,
                    receivedBytes = onDisk,
                    totalBytes = s.downloadBytes,
                ),
                force = true,
            )
            checkSpace(s, dir, onDisk)

            for (f in s.files) {
                check()
                fetchFile(s, f, dir, progress)
            }
            for (f in s.files.filter { it.extract }) {
                check()
                unpack(s, f, dir)
            }
            check()
            writeMarker(s)
            set(
                s.id,
                ModelStatus(
                    phase = ModelPhase.installed,
                    receivedBytes = s.downloadBytes,
                    totalBytes = s.downloadBytes,
                ),
                force = true,
            )
        } catch (e: CancellationException) {
            withContext(NonCancellable) { settle(s, null) }
        } catch (e: Fail) {
            withContext(NonCancellable) { settle(s, e.message) }
        } catch (e: IOException) {
            withContext(NonCancellable) { settle(s, "Storage error: ${e.message ?: "unknown"}.") }
        } catch (e: Exception) {
            withContext(NonCancellable) { settle(s, "Download failed: $e") }
        }
    }

    /** Throws when the job was cancelled: the check points of a download. */
    private suspend fun check() {
        currentCoroutineContext().ensureActive()
    }

    /** True for a plain relative path that stays inside the model's folder. */
    private fun safeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith("/") || path.startsWith("\\")) return false
        if (path.contains('\u0000') || path.contains(':')) return false
        return path.split('/', '\\').none { it == ".." || it.isEmpty() }
    }

    /** Ends an attempt: paused when partial data remains, else not installed. */
    private fun settle(s: ModelSpec, error: String?) {
        val bytes = try {
            bytesOnDisk(s)
        } catch (_: Exception) {
            0L
        }
        set(
            s.id,
            ModelStatus(
                phase = if (bytes > 0) ModelPhase.paused else ModelPhase.notInstalled,
                receivedBytes = bytes,
                totalBytes = s.downloadBytes,
                error = error,
            ),
            force = true,
        )
    }

    private fun checkSpace(s: ModelSpec, dir: Path, onDisk: Long) {
        // An unknown amount of free space never blocks a download.
        val have = freeSpace() ?: return
        var need = s.downloadBytes - onDisk + s.workingBytes + STORAGE_HEADROOM
        for (f in s.files.filter { it.extract }) {
            val done = fileSystem.exists(dir / f.path)
            if (!done) need += 2 * f.size
        }
        if (have < need) {
            val mb = (need - have + MB - 1) / MB
            throw Fail("Not enough storage. Free at least $mb MB and retry.")
        }
    }

    private suspend fun fetchFile(s: ModelSpec, f: ModelFile, dir: Path, progress: Progress) {
        val path = dir / f.path
        val part = partOf(path)
        if (fileSystem.exists(path)) {
            if ((fileSystem.metadata(path).size ?: -1L) == f.size) {
                progress.done += f.size
                progress.current = 0
                return
            }
            fileSystem.delete(path)
        }
        path.parent?.let { fileSystem.createDirectories(it) }

        var failures = 0
        while (true) {
            check()
            var offset = if (fileSystem.exists(part)) fileSystem.metadata(part).size ?: 0L else 0L
            if (offset > f.size) {
                fileSystem.delete(part)
                offset = 0
            }
            progress.current = offset
            if (offset == f.size) break
            var retryMessage: String? = null
            try {
                attempt(s, f, part, offset, progress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Fail) {
                throw e
            } catch (e: Retry) {
                retryMessage = e.message
            } catch (e: Exception) {
                retryMessage = "Connection lost (${e.message})."
            }
            if (retryMessage == null) {
                val got = if (fileSystem.exists(part)) fileSystem.metadata(part).size ?: 0L else 0L
                if (got == f.size) break
                retryMessage = "The connection ended early."
            }
            failures = retryOrFail(retryMessage, part, offset, failures)
        }

        // Fully received: verify.
        check()
        set(s.id, latest.getValue(s.id).copy(phase = ModelPhase.verifying), force = true)
        val digest = sha256Of(part)
        check()
        if (digest != f.sha256.lowercase()) {
            fileSystem.delete(part)
            throw Fail(CHECKSUM_MESSAGE)
        }
        fileSystem.atomicMove(part, path)
        progress.done += f.size
        progress.current = 0
        set(
            s.id,
            latest.getValue(s.id).copy(phase = ModelPhase.downloading, receivedBytes = progress.done),
            force = true,
        )
    }

    private fun progressed(part: Path, offset: Long): Boolean =
        fileSystem.exists(part) && (fileSystem.metadata(part).size ?: 0L) > offset

    /**
     * Counts a transient failure; fails once [attempts] is used up, else waits
     * `retryDelay * failures`. Progress since the attempt began resets the
     * count. Returns the new failure count.
     */
    private suspend fun retryOrFail(message: String, part: Path, offset: Long, failures: Int): Int {
        var n = failures + 1
        if (progressed(part, offset)) n = 1
        if (n >= attempts) throw Fail("$message Check your connection and retry.")
        delay(retryDelay * n)
        check()
        return n
    }

    /** One HTTP request, streaming the body into [part]. */
    private suspend fun attempt(
        s: ModelSpec,
        f: ModelFile,
        part: Path,
        offset: Long,
        progress: Progress,
    ) = coroutineScope {
        // The server gets STALL_TIMEOUT to answer; afterwards the body reads
        // are timed individually (see readChunk).
        val answered = CompletableDeferred<Unit>()
        val request = async {
            http.prepareGet(f.url) {
                if (offset > 0) header(HttpHeaders.Range, "bytes=$offset-")
            }.execute { resp ->
                answered.complete(Unit)
                receive(s, f, part, offset, progress, resp)
            }
        }
        request.invokeOnCompletion { answered.complete(Unit) }
        if (withTimeoutOrNull(STALL_TIMEOUT) { answered.await() } == null) {
            request.cancelAndJoin()
            throw Retry("The server stopped responding.")
        }
        request.await()
    }

    private suspend fun receive(
        s: ModelSpec,
        f: ModelFile,
        part: Path,
        requestedOffset: Long,
        progress: Progress,
        resp: HttpResponse,
    ) {
        check()
        var offset = requestedOffset
        var append = true
        when (val code = resp.status.value) {
            206 -> {
                val range = Regex("""^\s*bytes\s+(\d+)-""")
                    .find(resp.headers[HttpHeaders.ContentRange] ?: "")
                if (range == null || range.groupValues[1].toLongOrNull() != offset) {
                    if (fileSystem.exists(part)) fileSystem.delete(part)
                    throw Fail(
                        "The server sent the wrong part of the file. " +
                            "Retry to download a fresh copy.",
                    )
                }
            }
            200 -> {
                // Range ignored: restart this file from zero on the same response.
                append = false
                offset = 0
            }
            416 -> {
                if (fileSystem.exists(part)) fileSystem.delete(part)
                throw Fail("The partial download was rejected. Retry to download a fresh copy.")
            }
            408, 429 -> throw Retry("The server is busy (HTTP $code).")
            in 500..Int.MAX_VALUE -> throw Retry("The server had a problem (HTTP $code).")
            404 -> throw Fail("The model file was not found on the server.")
            else -> throw Fail("Download failed (HTTP $code).")
        }

        val channel = resp.bodyAsChannel()
        val sink = try {
            if (append) fileSystem.appendingSink(part) else fileSystem.sink(part)
        } catch (e: IOException) {
            throw Fail("Storage error: ${e.message ?: "unknown"}.")
        }
        var written = offset
        progress.current = offset
        try {
            val bytes = ByteArray(CHUNK_BYTES)
            val buffer = Buffer()
            while (true) {
                val n = withTimeoutOrNull(STALL_TIMEOUT) { channel.readAvailable(bytes, 0, bytes.size) }
                    ?: throw Retry("The server stopped responding.")
                if (n < 0) break
                if (n == 0) continue
                if (written + n > f.size) {
                    closeQuietly(sink)
                    if (fileSystem.exists(part)) fileSystem.delete(part)
                    throw Fail("The download exceeds expected size. Retry to download a fresh copy.")
                }
                try {
                    buffer.write(bytes, 0, n)
                    sink.write(buffer, n.toLong())
                } catch (e: IOException) {
                    throw Fail("Storage error: ${e.message ?: "unknown"}.")
                }
                written += n
                progress.current = written
                progress(s.id, progress)
                check()
            }
        } finally {
            closeQuietly(sink)
        }
        check()
    }

    private fun closeQuietly(sink: okio.Sink) {
        try {
            sink.close()
        } catch (_: Exception) {
        }
    }

    private suspend fun sha256Of(path: Path): String {
        val source = HashingSource.sha256(fileSystem.source(path))
        val buffered = source.buffer()
        try {
            val sink = Buffer()
            while (buffered.read(sink, CHUNK_BYTES.toLong()) != -1L) {
                sink.clear()
                // Hashing a multi-gigabyte file must not starve other downloads
                // sharing this thread, and must notice a cancel.
                yield()
            }
        } finally {
            buffered.close()
        }
        return source.hash.hex()
    }

    private suspend fun unpack(s: ModelSpec, f: ModelFile, dir: Path) {
        set(
            s.id,
            latest.getValue(s.id).copy(phase = ModelPhase.unpacking, receivedBytes = s.downloadBytes),
            force = true,
        )
        val archive = dir / f.path
        if (!fileSystem.exists(archive)) {
            throw Fail("The downloaded archive is missing. Retry.")
        }
        try {
            extractor.extractTarBz2(archive, dir)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            // A damaged archive passed its checksum only if the pin is wrong.
            fileSystem.delete(archive)
            throw Fail("Could not unpack the model ($e). Retry to download again.")
        }
        fileSystem.delete(archive)
    }

    // --------------------------------------------------------- cancel/delete

    override suspend fun cancel(id: String) {
        withContext(serial) {
            val job = jobs[id] ?: return@withContext
            job.cancelAndJoin()
            if (jobs[id] === job) jobs.remove(id)
        }
    }

    override suspend fun delete(id: String) {
        val s = spec(id) ?: return
        cancel(id)
        withContext(serial) {
            val dir = dir(s)
            if (fileSystem.exists(dir)) fileSystem.deleteRecursively(dir)
            set(id, ModelStatus(totalBytes = s.downloadBytes), force = true)
        }
    }

    override suspend fun dispose() {
        withContext(serial) {
            val running = jobs.values.toList()
            for (j in running) j.cancel()
            running.joinAll()
            disposed = true
        }
    }

    // -------------------------------------------------------------- statuses

    private fun progress(id: String, progress: Progress) {
        val cur = latest.getValue(id)
        set(id, cur.copy(receivedBytes = progress.done + progress.current))
    }

    /** Stores [status]; publishes at most every 250 ms unless [force]. */
    private fun set(id: String, status: ModelStatus, force: Boolean = false) {
        latest[id] = status
        val mark = lastEmit[id]
        if (!force && mark != null && mark.elapsedNow() < PROGRESS_INTERVAL) return
        lastEmit[id] = timeSource.markNow()
        emit()
    }

    private fun emit() {
        if (disposed) return
        published.value = latest.toMap()
    }

    /** Bytes of fully received files, and of the file in flight. */
    private class Progress {
        var done = 0L
        var current = 0L
    }

    private class Fail(override val message: String) : Exception(message)

    private class Retry(override val message: String) : Exception(message)
}
