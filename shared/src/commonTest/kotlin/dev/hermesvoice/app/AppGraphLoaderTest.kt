package dev.hermesvoice.app

import dev.hermesvoice.testing.FakePlatformServices
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class AppGraphLoaderTest {
    private val main = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(main)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun closingTheScreenWhileLoadingDoesNotBuildTheAppTwice() = runTest(main) {
        val gate = CompletableDeferred<Unit>()
        var builds = 0
        val loader = AppGraphLoader(
            FakePlatformServices(
                onPrepare = {
                    builds++
                    gate.await()
                },
            ),
        )
        val closedScreen = launch { loader.get() }
        runCurrent()
        closedScreen.cancel()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        val graph = loader.get()
        assertSame(graph, loader.get())
        assertEquals(1, builds)
        graph.scope.cancel()
    }

    @Test
    fun aServerAddedAfterStartUpOpensTheNextScreenOnVoice() = runTest(main) {
        val graph = AppGraphLoader(FakePlatformServices()).get()
        assertFalse(graph.startConnected)

        graph.settings.update { it.copy(serverUrl = "http://hermes.test:8642") }
        assertTrue(graph.startConnected)
        graph.scope.cancel()
    }
}
