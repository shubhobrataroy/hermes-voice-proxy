package dev.hermesvoice.chat

/**
 * What the remote agent is doing while a turn is in flight, as reported by
 * the Hermes stream. Feeds the "thinking" narration and the Voice screen.
 */
sealed interface AgentActivity

/**
 * The agent started using a tool. [label] is the server's short preview of
 * the call (a command, a query, a file name) when it sends one.
 */
data class AgentToolStarted(val tool: String, val label: String? = null) : AgentActivity

data class AgentToolFinished(val tool: String) : AgentActivity

/** A piece of the model's reasoning text. */
data class AgentReasoning(val text: String) : AgentActivity

/** The server said why it is quiet (waiting for a provider, retrying...). */
data class AgentStatusNote(val text: String) : AgentActivity
