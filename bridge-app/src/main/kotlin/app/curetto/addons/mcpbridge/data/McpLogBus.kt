package app.curetto.addons.mcpbridge.data

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BridgeLogEntry(
    val id: Long,
    val timestampMs: Long,
    val toolName: String,
    val summary: String,
    val isError: Boolean,
    val updatedCount: Int?
)

/** Process-local rolling log of the most recent MCP tool calls. */
object McpLogBus {
    private const val MAX_ENTRIES = 20
    private val counter = AtomicLong(0L)
    private val _entries = MutableStateFlow<List<BridgeLogEntry>>(emptyList())
    val entries: StateFlow<List<BridgeLogEntry>> = _entries.asStateFlow()

    fun record(
        toolName: String,
        summary: String,
        isError: Boolean = false,
        updatedCount: Int? = null
    ) {
        val entry = BridgeLogEntry(
            id = counter.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            toolName = toolName,
            summary = summary,
            isError = isError,
            updatedCount = updatedCount
        )
        _entries.update { current -> (listOf(entry) + current).take(MAX_ENTRIES) }
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
