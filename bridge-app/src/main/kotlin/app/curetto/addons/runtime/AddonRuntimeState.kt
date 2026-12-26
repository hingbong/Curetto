package app.curetto.addons.runtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide runtime flags shared by the provider, service, and permission activity. */
object AddonRuntimeState {
    private val _dataSyncQuotaExhausted = MutableStateFlow(false)
    val dataSyncQuotaExhausted: StateFlow<Boolean> = _dataSyncQuotaExhausted.asStateFlow()

    @Volatile
    var lastQuotaError: String? = null
        private set

    fun markQuotaExhausted(message: String) {
        lastQuotaError = message
        _dataSyncQuotaExhausted.value = true
    }

    fun clearQuotaExhausted() {
        lastQuotaError = null
        _dataSyncQuotaExhausted.value = false
    }
}
