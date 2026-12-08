package com.deepanjanxyz.notepad.core

import android.app.Application
import com.deepanjanxyz.notepad.core.data.memory.MemoryRepositoryProvider
import com.deepanjanxyz.notepad.core.data.settings.IpcAccessRepositoryImpl
import com.deepanjanxyz.notepad.core.data.settings.MemoryConsentRepository
import com.deepanjanxyz.notepad.core.data.settings.ProviderSettingsRepositoryImpl
import com.deepanjanxyz.notepad.core.domain.ai.AiProviderException
import com.deepanjanxyz.notepad.core.domain.ai.AiProviderRegistry
import com.deepanjanxyz.notepad.core.domain.ai.AiRequest
import com.deepanjanxyz.notepad.core.domain.ai.ChatMessage
import com.deepanjanxyz.notepad.core.domain.ai.MessageRole
import com.deepanjanxyz.notepad.core.domain.ai.ProviderConfiguration
import com.deepanjanxyz.notepad.core.domain.ai.ProviderFailureKind
import com.deepanjanxyz.notepad.core.domain.ipc.IpcAccessRepository
import com.deepanjanxyz.notepad.core.domain.ipc.TrustedCallerIdentity
import com.deepanjanxyz.notepad.core.domain.memory.AuthorizedMemory
import com.deepanjanxyz.notepad.core.domain.settings.ProviderSettings
import com.deepanjanxyz.notepad.core.providers.AnthropicProvider
import com.deepanjanxyz.notepad.core.providers.MockAiProvider
import com.deepanjanxyz.notepad.core.providers.OpenAiProvider
import com.deepanjanxyz.notepad.core.providers.createAiProviderRegistry
import kotlinx.coroutines.flow.first

class CoreApplication : Application() {
    val container: CoreContainer by lazy { CoreContainer(this) }
}

class CoreContainer(application: Application) {
    private val appContext = application.applicationContext
    val providerSettingsRepository = ProviderSettingsRepositoryImpl(appContext)
    val ipcAccessRepository: IpcAccessRepository = IpcAccessRepositoryImpl(appContext)
    val providerRegistry: AiProviderRegistry = createAiProviderRegistry()
    val callerCertificateVerifier = com.deepanjanxyz.notepad.core.ipc.CallerCertificateVerifier(
        appContext,
        com.deepanjanxyz.notepad.core.BuildConfig.TRUSTED_CALLER_CERTIFICATES
            .split(",")
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()
    )

    val memoryConsent = MemoryConsentRepository(appContext)
    val memory by lazy {
        AuthorizedMemory(MemoryRepositoryProvider.create(appContext), memoryConsent)
    }

    suspend fun generateText(prompt: String, providerId: String? = null): String {
        val savedSettings = providerSettingsRepository.settings.first()
        val selected = savedSettings.firstOrNull { it.enabled }
        val id = providerId ?: selected?.providerId ?: MockAiProvider.ID
        val providerConfiguration = savedSettings.firstOrNull { it.providerId == id }
            ?: defaultProviderSettings(id)
        val model = providerConfiguration.model.takeIf(String::isNotBlank)
            ?: if (id == MockAiProvider.ID) {
                DEFAULT_MOCK_MODEL
            } else {
                throw AiProviderException(
                    ProviderFailureKind.INVALID_CONFIGURATION,
                    "Choose a model for this provider before sending a request."
                )
            }
        val endpoint = providerConfiguration.endpoint
        val credential = providerSettingsRepository.getCredential(id)
        val configuration = ProviderConfiguration(
            providerId = id,
            model = model,
            endpoint = endpoint
        )
        val response = providerRegistry.get(id).complete(
            configuration = configuration,
            apiKey = credential,
            request = AiRequest(
                messages = listOf(ChatMessage(MessageRole.USER, prompt))
            )
        )
        if (response.message.toolCalls.isNotEmpty()) {
            return response.message.toolCalls.joinToString("\n") { call ->
                "Requested skill ${call.name}: ${call.arguments}"
            }
        }
        return response.message.content
    }

    suspend fun proConnectionState(): ProConnectionState {
        val identity = callerCertificateVerifier.inspectSupportedPackage()
            ?: return ProConnectionState.UNTRUSTED_OR_NOT_INSTALLED
        return if (ipcAccessRepository.isApproved(identity)) {
            ProConnectionState.APPROVED
        } else {
            ProConnectionState.AWAITING_APPROVAL
        }
    }

    suspend fun setProAccess(approved: Boolean): Boolean {
        val identity: TrustedCallerIdentity =
            callerCertificateVerifier.inspectSupportedPackage() ?: return false
        ipcAccessRepository.setApproved(identity, approved)
        return true
    }

    private companion object {
        const val DEFAULT_MOCK_MODEL = "local"
    }
}

enum class ProConnectionState {
    UNTRUSTED_OR_NOT_INSTALLED,
    AWAITING_APPROVAL,
    APPROVED
}

fun defaultProviderSettings(id: String): ProviderSettings = ProviderSettings(
    providerId = id,
    model = if (id == MockAiProvider.ID) "local" else "",
    endpoint = when (id) {
        OpenAiProvider.ID -> OpenAiProvider.DEFAULT_ENDPOINT
        AnthropicProvider.ID -> AnthropicProvider.DEFAULT_ENDPOINT
        else -> ""
    },
    enabled = id == MockAiProvider.ID,
    hasCredential = false
)
