package dev.hermesvoice.chat.a2ui

import kotlinx.serialization.json.*

sealed interface ReplyComponent {
    val id: String
    data class Card(override val id: String, val child: String) : ReplyComponent
    data class Column(override val id: String, val children: List<String>) : ReplyComponent
    data class Text(override val id: String, val text: String) : ReplyComponent
    data class Button(override val id: String, val child: String, val eventName: String, val context: Map<String, String>) : ReplyComponent
}

data class ReplySurface(val id: String, val summary: String, val components: List<ReplyComponent>, val catalogId: String) {
    fun encode(): String {
        val create = buildJsonObject {
            put("version", "1.0")
            putJsonObject("createSurface") {
                put("surfaceId", id)
                put("catalogId", catalogId)
            }
        }
        val update = buildJsonObject {
            put("version", "1.0")
            putJsonObject("updateComponents") {
                put("surfaceId", id)
                put("components", JsonArray(components.map { it.json() }))
            }
        }
        return "$create\n$update"
    }
    fun choiceLabel(componentId: String): String? {
        val nodes = components.associateBy { it.id }
        val button = nodes[componentId] as? ReplyComponent.Button ?: return null
        fun labels(id: String): List<String> = when (val node = nodes[id]) {
            is ReplyComponent.Text -> listOf(node.text)
            is ReplyComponent.Card -> labels(node.child)
            is ReplyComponent.Column -> node.children.flatMap(::labels)
            is ReplyComponent.Button -> labels(node.child)
            null -> emptyList()
        }
        return labels(button.child).filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotBlank() }
    }

    fun action(componentId: String, timestamp: String): String? {
        val button = components.filterIsInstance<ReplyComponent.Button>().firstOrNull { it.id == componentId } ?: return null
        return buildJsonObject {
            put("version", "1.0")
            putJsonObject("action") {
                put("name", button.eventName)
                put("surfaceId", id)
                put("sourceComponentId", button.id)
                put("timestamp", timestamp)
                put("context", JsonObject(button.context.mapValues { JsonPrimitive(it.value) }))
            }
        }.toString()
    }

    companion object {
        const val DISPLAY_CATALOG = "https://hermesvoice.dev/a2ui/display/v1"
        const val CHOICES_CATALOG = "https://hermesvoice.dev/a2ui/choices/v1"
        fun parse(encoded: String): ReplySurface? = try { parseBlock(encoded) } catch (_: Exception) { null }
    }
}

private fun ReplyComponent.json(): JsonObject {
    val fields = mutableMapOf<String, JsonElement>("id" to JsonPrimitive(id))
    when (this) {
        is ReplyComponent.Card -> {
            fields["component"] = JsonPrimitive("Card")
            fields["child"] = JsonPrimitive(child)
        }
        is ReplyComponent.Column -> {
            fields["component"] = JsonPrimitive("Column")
            fields["children"] = JsonArray(children.map(::JsonPrimitive))
        }
        is ReplyComponent.Text -> {
            fields["component"] = JsonPrimitive("Text")
            fields["text"] = JsonPrimitive(text)
        }
        is ReplyComponent.Button -> {
            fields["component"] = JsonPrimitive("Button")
            fields["child"] = JsonPrimitive(child)
            fields["action"] = buildJsonObject {
                putJsonObject("event") {
                    put("name", eventName)
                    put("context", JsonObject(context.mapValues { JsonPrimitive(it.value) }))
                }
            }
        }
    }
    return JsonObject(fields)
}
private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.only(vararg keys: String) = this.keys.all { it in keys }
private fun parseBlock(raw: String): ReplySurface? {
    if (raw.length > 32768 || raw.encodeToByteArray().size > 32768 || !hasSafeJsonDepth(raw)) return null
    val lines = raw.lines().filter { it.isNotBlank() }
    if (lines.size != 2) return null
    val a = Json.parseToJsonElement(lines[0]) as? JsonObject ?: return null
    val b = Json.parseToJsonElement(lines[1]) as? JsonObject ?: return null
    if (!a.only("version", "createSurface") || !b.only("version", "updateComponents") || a.string("version") != "1.0" || b.string("version") != "1.0") return null
    val create = a["createSurface"] as? JsonObject ?: return null
    val update = b["updateComponents"] as? JsonObject ?: return null
    if (!create.only("surfaceId", "catalogId") || !update.only("surfaceId", "components")) return null
    val id = create.string("surfaceId")?.takeIf { it.isNotBlank() } ?: return null
    val catalog = create.string("catalogId")?.takeIf { it == ReplySurface.DISPLAY_CATALOG || it == ReplySurface.CHOICES_CATALOG } ?: return null
    if (update.string("surfaceId") != id) return null
    val entries = update["components"] as? JsonArray ?: return null
    if (entries.isEmpty() || entries.size > 64) return null
    val components = entries.map { element ->
        val o = element as? JsonObject ?: return null
        val cid = o.string("id")?.takeIf { it.isNotBlank() } ?: return null
        when (o.string("component")) {
            "Card" -> {
                if (!o.only("id", "component", "child")) return null
                ReplyComponent.Card(cid, o.string("child") ?: return null)
            }
            "Column" -> {
                if (!o.only("id", "component", "children")) return null
                val children = o["children"] as? JsonArray ?: return null
                ReplyComponent.Column(cid, children.map {
                    (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content ?: return null
                })
            }
            "Text" -> {
                if (!o.only("id", "component", "text")) return null
                ReplyComponent.Text(cid, o.string("text") ?: return null)
            }
            "Button" -> {
                if (catalog != ReplySurface.CHOICES_CATALOG || !o.only("id", "component", "child", "action")) return null
                val action = o["action"] as? JsonObject ?: return null
                val event = action["event"] as? JsonObject ?: return null
                if (!action.only("event") || !event.only("name", "context") || event.string("name") != "select") return null
                val context = event["context"] as? JsonObject ?: return null
                val values = context.mapValues { (_, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
                ReplyComponent.Button(cid, o.string("child") ?: return null, "select", values)
            }
            else -> return null
        }
    }
    val byId = components.associateBy { it.id }
    if (byId.size != components.size || "root" !in byId) return null
    val visiting = mutableSetOf<String>()
    val visited = mutableSetOf<String>()
    val labels = mutableListOf<String>()
    fun visit(key: String, depth: Int, insideButton: Boolean = false): Boolean {
        if (depth > 8 || key in visiting) return false
        val node = byId[key] ?: return false
        if (key in visited) return false
        visiting.add(key)
        val valid = when (node) {
            is ReplyComponent.Card -> visit(node.child, depth + 1, insideButton)
            is ReplyComponent.Column -> node.children.all { visit(it, depth + 1, insideButton) }
            is ReplyComponent.Button -> !insideButton && visit(node.child, depth + 1, true)
            is ReplyComponent.Text -> { if (node.text.isNotBlank()) labels.add(node.text); true }
        }
        visiting.remove(key)
        visited.add(key)
        return valid
    }
    if (!visit("root", 1) || visited.size != components.size || labels.isEmpty()) return null
    val surface = ReplySurface(id, labels.joinToString(". "), components, catalog)
    if (components.filterIsInstance<ReplyComponent.Button>().any { surface.choiceLabel(it.id) == null }) return null
    return surface
}


// Reject deeply nested JSON before the platform parser can recurse into it.
private fun hasSafeJsonDepth(input: String): Boolean {
    var depth = 0
    var quoted = false
    var escaped = false
    for (char in input) {
        if (quoted) {
            if (escaped) escaped = false
            else if (char == '\\') escaped = true
            else if (char == '"') quoted = false
        } else when (char) {
            '"' -> quoted = true
            '{', '[' -> { depth++; if (depth > 16) return false }
            '}', ']' -> { depth--; if (depth < 0) return false }
        }
    }
    return depth == 0 && !quoted
}
