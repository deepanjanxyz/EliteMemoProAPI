package com.deepanjanxyz.notepad.core.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.deepanjanxyz.notepad.core.CoreContainer
import com.deepanjanxyz.notepad.core.ProConnectionState
import com.deepanjanxyz.notepad.core.defaultProviderSettings
import com.deepanjanxyz.notepad.core.domain.settings.ProviderSettings
import com.deepanjanxyz.notepad.core.providers.MockAiProvider
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CoreUiState(
    val providers: List<ProviderSettings> = emptyList(),
    val selectedProviderId: String = MockAiProvider.ID,
    val error: String? = null,
    val notice: String? = null,
    val memoryEnabled: Boolean = false,
    val connectionState: ProConnectionState = ProConnectionState.UNTRUSTED_OR_NOT_INSTALLED
)

class CoreViewModel(
    private val container: CoreContainer
) : ViewModel() {
    private val _uiState = MutableStateFlow(CoreUiState())
    val uiState: StateFlow<CoreUiState> = _uiState.asStateFlow()

    init {
        observeProviders()
        loadMemoryConsent()
        refreshConnectionState()
    }

    fun selectProvider(providerId: String) {
        if (container.providerRegistry.all().none { it.id == providerId }) return
        _uiState.update {
            it.copy(selectedProviderId = providerId, error = null, notice = null)
        }
    }

    fun saveProvider(
        providerId: String,
        model: String,
        endpoint: String,
        credential: String
    ) {
        viewModelScope.launch {
            try {
                if (providerId != MockAiProvider.ID && model.isBlank()) {
                    throw IllegalArgumentException("Enter a model ID to configure this provider.")
                }
                container.providerSettingsRepository.update(
                    providerId = providerId,
                    model = model,
                    endpoint = endpoint,
                    enabled = providerId == _uiState.value.selectedProviderId
                )
                container.providerRegistry.all()
                    .filter { it.id != providerId }
                    .forEach { descriptor ->
                        val existing = _uiState.value.providers.firstOrNull {
                            it.providerId == descriptor.id
                        } ?: defaultProviderSettings(descriptor.id)
                        container.providerSettingsRepository.update(
                            providerId = descriptor.id,
                            model = existing.model,
                            endpoint = existing.endpoint,
                            enabled = false
                        )
                    }
                if (credential.isNotBlank()) {
                    container.providerSettingsRepository.saveCredential(providerId, credential)
                }
                _uiState.update { it.copy(notice = "Provider settings saved.", error = null) }
            } catch (exception: IllegalArgumentException) {
                _uiState.update { it.copy(error = exception.message, notice = null) }
            } catch (exception: IOException) {
                _uiState.update {
                    it.copy(error = "Provider settings could not be saved.", notice = null)
                }
            }
        }
    }

    fun removeCredential(providerId: String) {
        viewModelScope.launch {
            try {
                container.providerSettingsRepository.clearCredential(providerId)
                _uiState.update { it.copy(notice = "Saved credential removed.", error = null) }
            } catch (exception: IOException) {
                _uiState.update { it.copy(error = "Credential could not be removed.", notice = null) }
            }
        }
    }

    fun setMemoryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            try {
                container.memoryConsent.setEnabled(enabled)
                _uiState.update { it.copy(memoryEnabled = enabled, notice = null, error = null) }
            } catch (exception: IOException) {
                _uiState.update {
                    it.copy(error = "Memory preference could not be saved.", notice = null)
                }
            }
        }
    }

    fun approveProAccess(approved: Boolean) {
        viewModelScope.launch {
            val saved = container.setProAccess(approved)
            if (!saved) {
                _uiState.update {
                    it.copy(
                        error = "Pro is not installed with a certificate pinned by this Core build.",
                        notice = null
                    )
                }
            }
            refreshConnectionState()
        }
    }

    private fun observeProviders() {
        viewModelScope.launch {
            val descriptors = container.providerRegistry.all()
            container.providerSettingsRepository.settings.collect { saved ->
                val savedById = saved.associateBy { it.providerId }
                val providers = descriptors.map { descriptor ->
                    savedById[descriptor.id] ?: defaultProviderSettings(descriptor.id)
                }
                val currentState = _uiState.value
                val currentSelection = currentState.selectedProviderId
                val selectionExists = providers.any { it.providerId == currentSelection }
                val active = providers.firstOrNull { it.enabled }?.providerId
                    ?: MockAiProvider.ID
                _uiState.update {
                    it.copy(
                        providers = providers,
                        selectedProviderId = if (currentState.providers.isEmpty()) {
                            active
                        } else if (selectionExists) {
                            currentSelection
                        } else {
                            active
                        }
                    )
                }
            }
        }
    }

    private fun loadMemoryConsent() {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(memoryEnabled = container.memoryConsent.isEnabled()) }
            } catch (exception: IOException) {
                _uiState.update { it.copy(error = "Memory preference could not be read.", notice = null) }
            }
        }
    }

    private fun refreshConnectionState() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(connectionState = container.proConnectionState())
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
