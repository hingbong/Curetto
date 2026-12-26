package app.curetto.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.model.AddonGateway
import app.curetto.player.core.model.InstalledAddon
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class AddonsViewModel @Inject constructor(
    private val addonGateway: AddonGateway
) : ViewModel() {

    val addons: StateFlow<List<InstalledAddon>> = addonGateway.addons

    fun refresh() {
        viewModelScope.launch {
            try {
                addonGateway.refreshAddons()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Ignore transient refresh failures; the StateFlow keeps the last known list.
            }
        }
    }
}
