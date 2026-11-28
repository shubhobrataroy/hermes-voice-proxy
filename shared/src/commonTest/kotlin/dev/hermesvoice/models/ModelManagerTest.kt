package dev.hermesvoice.models

import dev.hermesvoice.testing.FakeArchiveExtractor
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.ByteString.Companion.toByteString
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private fun bytes(n: Int, seed: Int = 7): ByteArray = ByteArray(n) { ((it * 31 + seed) and 0xff).toByte() }

private fun sha(b: ByteArray): String = b.toByteString().sha256().hex()

private class Behaviour {
    var ignoreRange = false

    /** Drop the connection once after this many body bytes. */
    var dropAfter: Int? = null

    /** Answered, in order, before serving normally. */
    val statuses = ArrayDeque<Int>()
    var badContentRange: String? = null
    var chunk = 16 * 1024
    var delay: Duration = Duration.ZERO

    /** Serve different bytes than the pinned ones. */
    var override: ByteArray? = null
}

private class Server(private val scope: CoroutineScope) {
    val files = HashMap<String, ByteArray>()
    val behaviour = HashMap<String, Behaviour>()
    val ranges = mutableListOf<String?>()
    var requests = 0

    val client = HttpClient(MockEngine { request -> serve(request) })

    fun url(name: String) = "http://127.0.0.1:1/$name"

    fun on(name: String): Behaviour = behaviour.getOrPut(name) { Behaviour() }

    private fun MockRequestHandleScope.serve(req: HttpRequestData): HttpResponseData {
        requests++
        val name = req.url.encodedPath.removePrefix("/")
        val b = on(name)
        val data = b.override ?: files[name]
        val range = req.headers[HttpHeaders.Range]
        ranges.add(range)
        if (b.statuses.isNotEmpty()) {
            return respond("", HttpStatusCode.fromValue(b.statuses.removeFirst()))
        }
        if (data == null) return respond("", HttpStatusCode.NotFound)
        var start = 0
        var status = HttpStatusCode.OK
        val headers = mutableMapOf<String, List<String>>()
        if (range != null && !b.ignoreRange) {
            start = Regex("""bytes=(\d+)-""").find(range)!!.groupValues[1].toInt()
            status = HttpStatusCode.PartialContent
            headers[HttpHeaders.ContentRange] = listOf(
                b.badContentRange ?: "bytes $start-${data.size - 1}/${data.size}",
            )
        }
        val drop = b.dropAfter
        if (drop == null && b.delay == Duration.ZERO) {
            return respond(ByteReadChannel(data, start, data.size - start), status, headers = io.ktor.http.Headers.build {
                headers.forEach { (k, v) -> appendAll(k, v) }
            })
        }
        // Slow, or a body that promises everything, sends part, then dies.
        b.dropAfter = null
        val channel = ByteChannel()
        val limit = drop?.let { minOf(start + it, data.size) } ?: data.size
        val delayBetween = b.delay
        val chunk = b.chunk
        scope.launch {
            try {
                var at = start
                while (at < limit) {
                    val n = minOf(chunk, limit - at)
                    channel.writeFully(data, at, at + n)
                    channel.flush()
                    at += n
                    if (delayBetween > Duration.ZERO) delay(delayBetween)
                }
                if (drop != null) {
                    delay(100) // let the reader drain what was sent before the line dies
                    channel.cancel(IOException("connection reset"))
                } else {
                    channel.flushAndClose()
                }
            } catch (_: Throwable) {
            }
        }
        return respond(
            channel,
            status,
            headers = io.ktor.http.Headers.build {
                headers.forEach { (k, v) -> appendAll(k, v) }
            },
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private class Env {
    /** One thread for the test and the manager, so the fake disk is never raced. */
    val io = Dispatchers.Default.limitedParallelism(1)
    val scope = CoroutineScope(SupervisorJob())
    val server = Server(scope)
    val fs = FakeFileSystem()
    val root: Path = "/models".toPath()
    val extractor = FakeArchiveExtractor(fs)
    val managers = mutableListOf<FileModelManager>()

    init {
        fs.createDirectories(root)
    }

    fun make(
        catalog: List<ModelSpec>,
        freeSpace: () -> Long? = { null },
        attempts: Int = 4,
        retired: Set<String> = emptySet(),
    ): FileModelManager {
        val m = FileModelManager(
            root = root,
            fileSystem = fs,
            http = server.client,
            extractor = extractor,
            freeSpace = freeSpace,
            catalog = catalog,
            retired = retired,
            scope = scope,
            dispatcher = io,
            attempts = attempts,
            retryDelay = 5.milliseconds,
        )
        managers.add(m)
        return m
    }

    fun fileOf(
        name: String,
        data: ByteArray,
        path: String? = null,
        extract: Boolean = false,
        sha: String? = null,
    ): ModelFile {
        server.files[name] = data
        return ModelFile(
            url = server.url(name),
            size = data.size.toLong(),
            sha256 = sha ?: sha(data),
            path = path ?: name,
            extract = extract,
        )
    }

    fun modelOf(id: String, files: List<ModelFile>, unavailable: String? = null) = ModelSpec(
        id = id,
        name = id,
        kind = ModelKind.tts,
        runtime = ModelRuntime.none,
        summary = "",
        files = files,
        unavailableReason = unavailable,
    )

    fun launch(block: suspend () -> Unit): Job = scope.launch(io) { block() }

    fun <T> async(block: suspend () -> T): Deferred<T> = scope.async(io) { block() }

    suspend fun waitFor(cond: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (!cond()) {
            if (mark.elapsedNow() > 10.seconds) fail("timed out")
            delay(5)
        }
    }

    fun write(path: String, data: ByteArray) {
        val p = path.toPath()
        p.parent?.let { fs.createDirectories(it) }
        fs.write(p) { write(data) }
    }

    fun read(path: String): ByteArray = fs.read(path.toPath()) { readByteArray() }

    fun exists(path: String): Boolean = fs.exists(path.toPath())

    fun sizeOf(path: String): Long = fs.metadataOrNull(path.toPath())?.size ?: -1L

    suspend fun close() {
        for (m in managers) m.dispose()
        server.client.close()
        scope.cancel()
    }
}

private fun test(body: suspend Env.() -> Unit) = runTest(timeout = 60.seconds) {
    val env = Env()
    try {
        withContext(env.io) { env.body() }
    } finally {
        withContext(env.io) { env.close() }
    }
}

private const val SIZE = 300 * 1024

class ModelManagerTest {
    @Test
    fun fullDownloadVerifiesWritesMarkerExposesInstalledPath() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        val m = make(listOf(spec))
        m.init()
        assertEquals(ModelPhase.notInstalled, m.statuses.value.getValue("m").phase)
        assertNull(m.installedPath("m"))
        m.download("m")
        val st = m.statuses.value.getValue("m")
        assertEquals(ModelPhase.installed, st.phase)
        assertNull(st.error)
        assertEquals(SIZE.toLong(), st.receivedBytes)
        val dir = m.installedPath("m")!!
        assertContentEquals(data, read("$dir/a.bin"))
        assertFalse(exists("$dir/a.bin.part"))
        assertTrue(exists("$dir/.installed"))
    }

    @Test
    fun progressIsMonotonicAndEndsInstalled() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        server.on("a.bin").delay = 10.milliseconds
        val m = make(listOf(spec))
        m.init()
        val seen = mutableListOf<ModelStatus>()
        val sub = scope.launch(Dispatchers.Unconfined) {
            m.statuses.collect { seen.add(it.getValue("m")) }
        }
        m.download("m")
        delay(1)
        sub.cancel()
        assertTrue(seen.isNotEmpty())
        var last = 0L
        for (s in seen) {
            assertTrue(s.receivedBytes >= last)
            last = s.receivedBytes
        }
        assertEquals(ModelPhase.installed, seen.last().phase)
        assertTrue(seen.any { it.phase == ModelPhase.verifying })
        assertTrue(seen.size < 40) // throttled, not one per chunk
    }

    @Test
    fun cancelKeepsThePartFileDownloadResumesWithRange() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        server.on("a.bin").delay = 25.milliseconds
        val m = make(listOf(spec))
        m.init()
        val done = launch { m.download("m") }
        val part = "/models/m/a.bin.part"
        waitFor { sizeOf(part) > 40 * 1024 }
        m.cancel("m")
        done.join()
        val st = m.statuses.value.getValue("m")
        assertEquals(ModelPhase.paused, st.phase)
        assertNull(st.error)
        val kept = sizeOf(part)
        assertTrue(kept > 0)
        assertTrue(kept < SIZE)
        assertEquals(kept, st.receivedBytes)

        server.on("a.bin").delay = Duration.ZERO
        server.ranges.clear()
        m.download("m")
        assertEquals(listOf<String?>("bytes=$kept-"), server.ranges)
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
        assertContentEquals(data, read("/models/m/a.bin"))
    }

    @Test
    fun aFreshManagerAfterRestartSeesPausedAndInstalled() = test {
        val a = bytes(SIZE)
        val b = bytes(SIZE, 9)
        val partial = modelOf("p", listOf(fileOf("p.bin", a)))
        val whole = modelOf("w", listOf(fileOf("w.bin", b)))
        val first = make(listOf(partial, whole))
        first.init()
        first.download("w")
        write("/models/p/p.bin.part", a.copyOfRange(0, 1000))

        val second = make(listOf(partial, whole))
        second.init()
        assertEquals(ModelPhase.paused, second.statuses.value.getValue("p").phase)
        assertEquals(1000L, second.statuses.value.getValue("p").receivedBytes)
        assertEquals(SIZE.toLong(), second.statuses.value.getValue("p").totalBytes)
        assertEquals(ModelPhase.installed, second.statuses.value.getValue("w").phase)
        assertNotNull(second.installedPath("w"))
        second.download("p")
        assertContentEquals(a, read("/models/p/p.bin"))
    }

    @Test
    fun aRetiredModelsFolderIsDeletedOnStartAndOthersAreKept() = test {
        val data = bytes(SIZE)
        val kept = modelOf("kept", listOf(fileOf("k.bin", data)))
        make(listOf(kept)).apply { init(); download("kept") }
        write("/models/old/voice.onnx", bytes(1000))
        write("/models/old/.installed", bytes(10))
        write("/models/unknown/x.bin", bytes(10))

        val m = make(listOf(kept), retired = setOf("old", "kept", "../escape"))
        m.init()
        assertFalse(exists("/models/old"))
        assertTrue(exists("/models/unknown/x.bin"))
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("kept").phase)
        assertContentEquals(data, read("/models/kept/k.bin"))
    }

    @Test
    fun theDefaultCatalogueOffersNoRetiredModel() {
        val ids = defaultModelCatalog.map { it.id }.toSet()
        assertTrue(retiredModelIds.none { it in ids })
        assertFalse("piper-en-us-lessac-medium" in ids)
    }

    @Test
    fun aChangedCataloguePinInvalidatesAnOldInstall() = test {
        val data = bytes(SIZE)
        val first = make(listOf(modelOf("m", listOf(fileOf("a.bin", data)))))
        first.init()
        first.download("m")
        val other = bytes(SIZE, 99)
        val changed = make(listOf(modelOf("m", listOf(fileOf("a.bin", other)))))
        changed.init()
        assertNotEquals(ModelPhase.installed, changed.statuses.value.getValue("m").phase)
        changed.download("m")
        assertEquals(ModelPhase.installed, changed.statuses.value.getValue("m").phase)
        assertContentEquals(other, read("/models/m/a.bin"))
    }

    @Test
    fun serverIgnoringRangeStillYieldsACorrectFile() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        write("/models/m/a.bin.part", bytes(5000, 1))
        server.on("a.bin").ignoreRange = true
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
        assertContentEquals(data, read("/models/m/a.bin"))
        assertEquals("bytes=5000-", server.ranges.first())
    }

    @Test
    fun wrongChecksumGivesErrorAndPartialRemoved() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data, sha = sha(bytes(10)))))
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        val st = m.statuses.value.getValue("m")
        assertEquals(ModelPhase.notInstalled, st.phase)
        assertEquals("Checksum failed. Retry to download a fresh copy.", st.error)
        assertFalse(exists("/models/m/a.bin.part"))
        assertFalse(exists("/models/m/a.bin"))
    }

    @Test
    fun aDroppedConnectionIsRetriedAndResumes() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        server.on("a.bin").dropAfter = 100 * 1024
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
        assertContentEquals(data, read("/models/m/a.bin"))
        assertEquals(2, server.ranges.size)
        assertTrue(server.ranges.last()!!.startsWith("bytes="))
        assertNotEquals("bytes=0-", server.ranges.last())
    }

    @Test
    fun a500ThenSuccess() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        server.on("a.bin").statuses.addAll(listOf(500, 503))
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
        assertEquals(3, server.requests)
    }

    @Test
    fun persistent500GivesUpAfterTheAttempts() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(1000))))
        server.on("a.bin").statuses.addAll(List(10) { 500 })
        val m = make(listOf(spec), attempts = 3)
        m.init()
        m.download("m")
        assertEquals(ModelPhase.notInstalled, m.statuses.value.getValue("m").phase)
        assertNotNull(m.statuses.value.getValue("m").error)
        assertEquals(3, server.requests)
    }

    @Test
    fun a404GivesErrorNotInstalled() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(1000))))
        server.files.remove("a.bin")
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        assertEquals(ModelPhase.notInstalled, m.statuses.value.getValue("m").phase)
        assertContains(m.statuses.value.getValue("m").error!!, "not found")
        assertEquals(1, server.requests)
    }

    @Test
    fun mismatchedContentRangeIsRejectedAndPartialDiscarded() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        write("/models/m/a.bin.part", data.copyOfRange(0, 2000))
        server.on("a.bin").badContentRange = "bytes 0-${SIZE - 1}/$SIZE"
        val m = make(listOf(spec))
        m.init()
        assertEquals(2000L, m.statuses.value.getValue("m").receivedBytes)
        m.download("m")
        val st = m.statuses.value.getValue("m")
        assertEquals(ModelPhase.notInstalled, st.phase)
        assertNotNull(st.error)
        assertFalse(exists("/models/m/a.bin.part"))
    }

    @Test
    fun a416DeletesThePartialAndAsksForAFreshRetry() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        write("/models/m/a.bin.part", data.copyOfRange(0, 2000))
        server.on("a.bin").statuses.add(416)
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        assertContains(m.statuses.value.getValue("m").error!!, "fresh copy")
        assertFalse(exists("/models/m/a.bin.part"))
        m.download("m")
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
        assertNull(m.statuses.value.getValue("m").error)
    }

    @Test
    fun aBodyLongerThanThePinnedSizeIsRefused() = test {
        val data = bytes(SIZE)
        val spec = modelOf("m", listOf(fileOf("a.bin", data)))
        server.on("a.bin").override = bytes(SIZE + 5000)
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        assertContains(m.statuses.value.getValue("m").error!!, "exceeds expected size")
        assertEquals(ModelPhase.notInstalled, m.statuses.value.getValue("m").phase)
    }

    @Test
    fun deleteRemovesEverything() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(SIZE))))
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        m.delete("m")
        assertFalse(exists("/models/m"))
        assertEquals(ModelPhase.notInstalled, m.statuses.value.getValue("m").phase)
        assertNull(m.installedPath("m"))
    }

    @Test
    fun deleteDuringADownloadCancelsAndClears() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(SIZE))))
        server.on("a.bin").delay = 25.milliseconds
        val m = make(listOf(spec))
        m.init()
        val f = launch { m.download("m") }
        waitFor { sizeOf("/models/m/a.bin.part") > 0 }
        m.delete("m")
        f.join()
        assertFalse(exists("/models/m"))
        assertEquals(ModelPhase.notInstalled, m.statuses.value.getValue("m").phase)
    }

    @Test
    fun unavailableModelCannotBeDownloaded() = test {
        val spec = modelOf(
            "m",
            listOf(fileOf("a.bin", bytes(1000))),
            unavailable = "Not in this build",
        )
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        assertEquals(ModelPhase.notInstalled, m.statuses.value.getValue("m").phase)
        assertEquals("Not in this build", m.statuses.value.getValue("m").error)
        assertEquals(0, server.requests)
    }

    @Test
    fun concurrentDownloadCallsShareOneJob() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(SIZE))))
        val m = make(listOf(spec))
        m.init()
        val a = async { m.download("m") }
        val b = async { m.download("m") }
        awaitAll(a, b)
        assertEquals(1, server.requests)
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
    }

    @Test
    fun aMultiFileModelResumesAtTheRightFile() = test {
        val a = bytes(SIZE)
        val b = bytes(SIZE, 3)
        val spec = modelOf("m", listOf(fileOf("a.bin", a), fileOf("b.bin", b)))
        write("/models/m/a.bin", a)
        write("/models/m/b.bin.part", b.copyOfRange(0, 4096))
        val m = make(listOf(spec))
        m.init()
        assertEquals(SIZE + 4096L, m.statuses.value.getValue("m").receivedBytes)
        assertEquals(ModelPhase.paused, m.statuses.value.getValue("m").phase)
        m.download("m")
        assertEquals(listOf<String?>("bytes=4096-"), server.ranges)
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
        assertContentEquals(b, read("/models/m/b.bin"))
    }

    // The traversal block lives in each platform's
    // ArchiveExtractor; here the manager's own part is checked.
    @Test
    fun tarBz2IsExtractedAndArchiveRemoved() = test {
        val data = bytes(50000)
        val spec = modelOf("m", listOf(fileOf("model.tar.bz2", data, extract = true)))
        val payload = bytes(2000, 5)
        extractor.entries = mapOf(
            "pkg/model.onnx" to payload,
            "pkg/data/tokens.txt" to "hello".encodeToByteArray(),
        )
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        assertNull(m.statuses.value.getValue("m").error)
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
        val dir = m.installedPath("m")!!
        assertContentEquals(payload, read("$dir/pkg/model.onnx"))
        assertEquals("hello", read("$dir/pkg/data/tokens.txt").decodeToString())
        assertFalse(exists("$dir/model.tar.bz2"))
        assertEquals(listOf("/models/m/model.tar.bz2".toPath() to "/models/m".toPath()), extractor.calls)
    }

    @Test
    fun reExtractsWhenTheAppDiedAfterTheArchiveWasVerified() = test {
        val data = bytes(2000)
        val spec = modelOf("m", listOf(fileOf("model.tar.bz2", data, extract = true)))
        extractor.entries = mapOf("pkg/a.txt" to "x".encodeToByteArray())
        write("/models/m/model.tar.bz2", data)
        val m = make(listOf(spec))
        m.init()
        assertEquals(ModelPhase.paused, m.statuses.value.getValue("m").phase)
        m.download("m")
        assertEquals(0, server.requests)
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
        assertEquals("x", read("/models/m/pkg/a.txt").decodeToString())
    }

    @Test
    fun insufficientStorageIsReportedBeforeDownloading() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(SIZE))))
        val m = make(listOf(spec), freeSpace = { 10L * 1024 * 1024 })
        m.init()
        m.download("m")
        val st = m.statuses.value.getValue("m")
        assertEquals(ModelPhase.notInstalled, st.phase)
        assertTrue(st.error!!.startsWith("Not enough storage. Free at least "))
        assertTrue(st.error!!.endsWith(" MB and retry."))
        assertEquals(0, server.requests)
    }

    @Test
    fun enoughStorageLetsTheDownloadProceed() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(SIZE))))
        val m = make(listOf(spec), freeSpace = { 1L shl 40 })
        m.init()
        m.download("m")
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
    }

    // ----- more cases -----

    @Test
    fun unknownFreeSpaceNeverBlocksADownload() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(SIZE))))
        val m = make(listOf(spec), freeSpace = { null })
        m.init()
        m.download("m")
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
    }

    @Test
    fun storageNeededCountsWorkingBytesAndTheMessageNamesTheShortfall() = test {
        val file = fileOf("a.bin", bytes(1000))
        val spec = modelOf("m", listOf(file)).copy(workingBytes = 500L * 1024 * 1024)
        // needs 1000 + 500 MB + 128 MB headroom; offer 100 MB: short by
        // 528 MB (the 1000 bytes round up).
        val m = make(listOf(spec), freeSpace = { 100L * 1024 * 1024 })
        m.init()
        m.download("m")
        assertEquals("Not enough storage. Free at least 529 MB and retry.", m.statuses.value.getValue("m").error)
    }

    @Test
    fun anArchiveNeedsRoomToUnpack() = test {
        val file = fileOf("model.tar.bz2", bytes(1000), extract = true)
        val spec = modelOf("m", listOf(file))
        // 1000 + 128 MB headroom + 2 * 1000 for the unpack.
        val m = make(listOf(spec), freeSpace = { 128L * 1024 * 1024 + 2999 })
        m.init()
        m.download("m")
        assertContains(m.statuses.value.getValue("m").error!!, "Not enough storage")
        assertEquals(0, server.requests)
    }

    @Test
    fun statusesHaveAnEntryForEveryCatalogueId() = test {
        val a = modelOf("a", listOf(fileOf("a.bin", bytes(1000))))
        val b = modelOf("b", listOf(fileOf("b.bin", bytes(1000))))
        val m = make(listOf(a, b))
        assertEquals(setOf("a", "b"), m.statuses.value.keys)
        m.init()
        assertEquals(setOf("a", "b"), m.statuses.value.keys)
    }

    @Test
    fun aDamagedArchiveIsDeletedAndReported() = test {
        val data = bytes(2000)
        val spec = modelOf("m", listOf(fileOf("model.tar.bz2", data, extract = true)))
        extractor.failure = IllegalStateException("bad bz2")
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        val st = m.statuses.value.getValue("m")
        assertEquals(ModelPhase.notInstalled, st.phase)
        assertTrue(st.error!!.startsWith("Could not unpack the model ("))
        assertTrue(st.error!!.endsWith(" Retry to download again."))
        assertFalse(exists("/models/m/model.tar.bz2"))
    }

    @Test
    fun unsafeFilePathsAreRefusedBeforeAnyRequest() = test {
        for (bad in listOf("../evil.bin", "/abs.bin", "a/../../evil.bin", "a\\..\\evil.bin", "")) {
            val data = bytes(1000)
            server.files["x.bin"] = data
            val file = ModelFile(url = server.url("x.bin"), size = 1000, sha256 = sha(data), path = bad)
            val m = make(listOf(modelOf("m", listOf(file))))
            m.init()
            m.download("m")
            assertEquals("The model's file list is invalid.", m.statuses.value.getValue("m").error, bad)
            assertEquals(ModelPhase.notInstalled, m.statuses.value.getValue("m").phase)
        }
        assertEquals(0, server.requests)
        assertFalse(exists("/evil.bin"))
    }

    @Test
    fun downloadingAnInstalledModelIsANoOp() = test {
        val spec = modelOf("m", listOf(fileOf("a.bin", bytes(1000))))
        val m = make(listOf(spec))
        m.init()
        m.download("m")
        val before = server.requests
        m.download("m")
        assertEquals(before, server.requests)
        assertEquals(ModelPhase.installed, m.statuses.value.getValue("m").phase)
    }
}
