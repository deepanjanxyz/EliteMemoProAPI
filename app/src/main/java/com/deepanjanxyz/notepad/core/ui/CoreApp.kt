package com.deepanjanxyz.notepad.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deepanjanxyz.notepad.core.ProConnectionState
import com.deepanjanxyz.notepad.core.domain.settings.ProviderSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoreApp(viewModel: CoreViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    androidx.compose.material3.Scaffold(
        topBar = { TopAppBar(title = { Text("Elite Memo Core") }) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            state.error?.let { message ->
                item { StatusMessage(message, isError = true) }
            }
            state.notice?.let { message ->
                item { StatusMessage(message, isError = false) }
            }
            item {
                SettingsSection(title = "Elite Memo Pro access") {
                    ConnectionSettings(state.connectionState, viewModel)
                }
            }
            item {
                SettingsSection(
                    title = "AI provider",
                    description = "Core makes provider requests using its own network permission."
                ) {
                    ProviderSettingsEditor(state, viewModel)
                }
            }
            item {
                SettingsSection(
                    title = "Services and Skills",
                    description = "Only AI text generation is currently exposed to Pro. Note, reminder, and other Skills are not yet available through IPC."
                ) {
                    Text(
                        text = when (state.connectionState) {
                            ProConnectionState.APPROVED -> "AI text generation is authorized."
                            ProConnectionState.AWAITING_APPROVAL -> "AI text generation requires your approval."
                            ProConnectionState.UNTRUSTED_OR_NOT_INSTALLED ->
                                "AI text generation is unavailable until Pro is verified and approved."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            item {
                SettingsSection(
                    title = "Memory and data",
                    description = "Memory is stored on this device. It is not shared with Pro or included in provider requests."
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("On-device memory", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = state.memoryEnabled,
                            onCheckedChange = viewModel::setMemoryEnabled
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionSettings(
    connectionState: ProConnectionState,
    viewModel: CoreViewModel
) {
    Text(
        text = when (connectionState) {
            ProConnectionState.UNTRUSTED_OR_NOT_INSTALLED ->
                "Pro is not installed or its signing certificate is not trusted by this Core build."
            ProConnectionState.AWAITING_APPROVAL ->
                "Pro is verified. Approve it to allow the currently supported AI text-generation operation."
            ProConnectionState.APPROVED ->
                "Pro is approved for the currently supported AI text-generation operation."
        },
        style = MaterialTheme.typography.bodyMedium
    )
    when (connectionState) {
        ProConnectionState.AWAITING_APPROVAL -> {
            Button(
                onClick = { viewModel.approveProAccess(true) },
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text("Authorize Elite Memo Pro")
            }
        }
        ProConnectionState.APPROVED -> {
            OutlinedButton(
                onClick = { viewModel.approveProAccess(false) },
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text("Revoke access")
            }
        }
        ProConnectionState.UNTRUSTED_OR_NOT_INSTALLED -> Unit
    }
}

@Composable
private fun ProviderSettingsEditor(state: CoreUiState, viewModel: CoreViewModel) {
    val selected = state.providers.firstOrNull { it.providerId == state.selectedProviderId }
    if (selected == null) {
        Text("Loading provider options…")
        return
    }

    var model by remember(selected.providerId, selected.model) { mutableStateOf(selected.model) }
    var endpoint by remember(selected.providerId, selected.endpoint) {
        mutableStateOf(selected.endpoint)
    }
    val credential = remember(selected.providerId) { TextFieldState() }
    LaunchedEffect(state.notice) {
        if (state.notice == "Provider settings saved.") {
            credential.edit { replace(0, length, "") }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ProviderPicker(state.providers, selected, viewModel)
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Model ID") },
            placeholder = {
                Text(if (selected.providerId == "mock") "local" else "Provider model ID")
            },
            singleLine = true
        )
        OutlinedTextField(
            value = endpoint,
            onValueChange = { endpoint = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("API endpoint") },
            placeholder = { Text("Use provider default") },
            singleLine = true
        )
        OutlinedSecureTextField(
            state = credential,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("API credential") },
            placeholder = {
                Text(
                    if (selected.hasCredential) "Credential saved securely"
                    else "Not required for Local Mock"
                )
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
        Text(
            text = if (selected.hasCredential) {
                "Credentials are encrypted with Android Keystore."
            } else {
                "The local mock works without credentials."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                viewModel.saveProvider(selected.providerId, model, endpoint, credential.text.toString())
            }) {
                Text("Save")
            }
            if (selected.hasCredential) {
                TextButton(onClick = { viewModel.removeCredential(selected.providerId) }) {
                    Text("Remove credential")
                }
            }
        }
    }
}

@Composable
private fun ProviderPicker(
    providers: List<ProviderSettings>,
    selected: ProviderSettings,
    viewModel: CoreViewModel
) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("Provider: ${selected.providerId}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            providers.forEach { provider ->
                DropdownMenuItem(
                    text = { Text(provider.providerId) },
                    onClick = {
                        viewModel.selectProvider(provider.providerId)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    description: String? = null,
    content: @Composable () -> Unit
) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            description?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            content()
        }
    }
}

@Composable
private fun StatusMessage(message: String, isError: Boolean) {
    Text(
        message,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodySmall
    )
}
