package dev.hermesvoice.testing

import dev.hermesvoice.voice.companion.CompanionModel
import dev.hermesvoice.voice.companion.CompanionRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** An on-device model whose answers the test scripts. */
class FakeCompanionModel(
    var respond: ((CompanionRequest) -> Flow<String>)? = null,
) : CompanionModel {
    val requests = mutableListOf<CompanionRequest>()
    var ready = true
    var cancels = 0

    override val id: String = "fake-lm"
    override val label: String = "Fake LM"

    override suspend fun prepare(): Boolean = ready

    override fun generate(request: CompanionRequest): Flow<String> {
        requests.add(request)
        return respond?.invoke(request) ?: emptyFlow()
    }

    override suspend fun cancel() {
        cancels++
    }

    override suspend fun dispose() {}
}
