package dev.pclink.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class QualityMode { DATA_SAVER, BALANCED, PERFORMANCE }

enum class MouseButton(val wire: String) { LEFT("left"), RIGHT("right"), MIDDLE("middle") }

/** Messages sent on the `control` data channel (PROTOCOL.md §3). */
sealed interface ControlMessage {
    data class MouseMove(val x: Float, val y: Float) : ControlMessage
    data class MouseDelta(val dx: Float, val dy: Float) : ControlMessage
    data class MouseButtonEvent(val button: MouseButton, val down: Boolean) : ControlMessage
    data class MouseWheel(val dx: Int, val dy: Int) : ControlMessage
    data class KeyVk(val vk: Int, val down: Boolean) : ControlMessage
    data class KeyText(val text: String) : ControlMessage
    data class MonitorSelect(val index: Int) : ControlMessage
    data class QualitySet(val mode: QualityMode) : ControlMessage
    data class AudioSet(val enabled: Boolean) : ControlMessage

    fun toJson(): JsonObject = when (this) {
        is MouseMove -> buildJsonObject {
            put("t", "mouse.move"); put("x", x.coerceIn(0f, 1f)); put("y", y.coerceIn(0f, 1f))
        }
        is MouseDelta -> buildJsonObject { put("t", "mouse.delta"); put("dx", dx); put("dy", dy) }
        is MouseButtonEvent -> buildJsonObject { put("t", "mouse.button"); put("button", button.wire); put("down", down) }
        is MouseWheel -> buildJsonObject { put("t", "mouse.wheel"); put("dx", dx); put("dy", dy) }
        is KeyVk -> buildJsonObject { put("t", "key"); put("vk", vk); put("down", down) }
        is KeyText -> buildJsonObject { put("t", "key"); put("text", text) }
        is MonitorSelect -> buildJsonObject { put("t", "monitor.select"); put("index", index) }
        is QualitySet -> buildJsonObject { put("t", "quality.set"); put("mode", mode.name) }
        is AudioSet -> buildJsonObject { put("t", "audio.set"); put("enabled", enabled) }
    }

    fun encode(): String = toJson().toString()
}
