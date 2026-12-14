package com.deepanjanxyz.notepad.core.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.deepanjanxyz.notepad.core.CoreContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CoreUiState(
    val isProConnected: Boolean = false,
    val installAllowed: Boolean = true
)

class CoreViewModel(private val container: CoreContainer) : ViewModel() {
    private val _uiState = MutableStateFlow(CoreUiState())
    val uiState: StateFlow<CoreUiState> = _uiState.asStateFlow()

    init {
        refreshPermissions()
        viewModelScope.launch {
            container.bridgeSessions.connected.collect { connected ->
                _uiState.value = _uiState.value.copy(isProConnected = connected)
            }
        }
    }

    /** Re-reads the "install unknown apps" grant, e.g. after returning from system settings. */
    fun refreshPermissions() {
        _uiState.value = _uiState.value.copy(
            installAllowed = container.releaseInstaller.isInstallAllowed()
        )
    }

    class Factory(
        private val container: CoreContainer
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (!modelClass.isAssignableFrom(CoreViewModel::class.java)) {
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
            @Suppress("UNCHECKED_CAST")
            return CoreViewModel(container) as T
        }
    }
}
