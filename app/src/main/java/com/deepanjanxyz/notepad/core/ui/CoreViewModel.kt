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
    val isProConnected: Boolean = false
)

class CoreViewModel(container: CoreContainer) : ViewModel() {
    private val _uiState = MutableStateFlow(CoreUiState())
    val uiState: StateFlow<CoreUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            container.bridgeSessions.connected.collect { connected ->
                _uiState.value = CoreUiState(isProConnected = connected)
            }
        }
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
