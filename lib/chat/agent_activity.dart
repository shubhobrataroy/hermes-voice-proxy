/// What the remote agent is doing while a turn is in flight, as reported by
/// the Hermes stream. Feeds the "thinking" narration and the Voice screen.
library;

sealed class AgentActivity {
  const AgentActivity();
}

/// The agent started using a tool. [label] is the server's short preview of
/// the call (a command, a query, a file name) when it sends one.
class AgentToolStarted extends AgentActivity {
  const AgentToolStarted({required this.tool, this.label});
  final String tool;
  final String? label;
}

class AgentToolFinished extends AgentActivity {
  const AgentToolFinished({required this.tool});
  final String tool;
}

/// A piece of the model's reasoning text.
class AgentReasoning extends AgentActivity {
  const AgentReasoning(this.text);
  final String text;
}

/// The server said why it is quiet (waiting for a provider, retrying...).
class AgentStatusNote extends AgentActivity {
  const AgentStatusNote(this.text);
  final String text;
}
