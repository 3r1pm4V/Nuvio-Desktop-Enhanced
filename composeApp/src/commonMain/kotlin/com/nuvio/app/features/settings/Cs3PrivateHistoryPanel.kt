package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.LocalContentColor
import com.nuvio.app.core.ui.NuvioSurfaceCard
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.cloudstream.Cs3HistorySync
import com.nuvio.app.features.cloudstream.Cs3HistoryConfigs
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import kotlinx.coroutines.launch

@Composable
internal fun Cs3PrivateHistoryPanel(profileId: Int?, enabled: Boolean, upload: Boolean) {
    val sync by Cs3HistorySync.state.collectAsState()
    val authState by AuthRepository.state.collectAsState()
    val configScope = if (authState is AuthState.Authenticated) profileId?.let(Cs3HistorySync::activeScope) else null
    val saved = remember(configScope) { configScope?.let(Cs3HistoryConfigs::load) }
    var url by remember(configScope) { mutableStateOf(saved?.url.orEmpty()) }
    var key by remember(configScope) { mutableStateOf(saved?.key.orEmpty()) }
    var email by remember(configScope) { mutableStateOf(saved?.email.orEmpty()) }
    var password by remember(configScope) { mutableStateOf("") }
    var busy by remember(configScope) { mutableStateOf(false) }
    var configStatus by remember(configScope) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val valid = Cs3HistoryConfigs.validate(url, key, email)
    val connected = sync.connected && configScope != null && sync.scopeKey == configScope
    suspend fun saveConfiguration(): Boolean {
        val id = configScope ?: return false
        val config = valid ?: return false
        if (profileId == null || Cs3HistorySync.activeScope(profileId) != id) return false
        val success = Cs3HistorySync.saveConfiguration(profileId, config)
        configStatus = if (success) "Configuration saved on this device." else "Could not save configuration on this device."
        return success
    }
    val colors = MaterialTheme.colorScheme
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.onSurface,
        unfocusedTextColor = colors.onSurface,
        disabledTextColor = colors.onSurfaceVariant,
        focusedLabelColor = colors.onSurface,
        unfocusedLabelColor = colors.onSurfaceVariant,
        disabledLabelColor = colors.onSurfaceVariant,
        focusedBorderColor = colors.primary,
        unfocusedBorderColor = colors.onSurfaceVariant.copy(alpha = 0.65f),
        cursorColor = colors.onSurface,
    )
    NuvioSurfaceCard {
        CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Private CS3 history sync", color = colors.onSurface, style = MaterialTheme.typography.titleMedium)
                Text("Connect your separate Supabase project. Your Nuvio account and backend stay unchanged.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Text("Syncs every minute while connected. Private sessions restore automatically on supported devices. Passwords are never saved.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                if (!connected) {
                    OutlinedTextField(url, { url = it }, modifier = Modifier.fillMaxWidth(), colors = fieldColors, label = { Text("Private project HTTPS URL") }, singleLine = true, enabled = !busy)
                    OutlinedTextField(key, { key = it }, modifier = Modifier.fillMaxWidth(), colors = fieldColors, label = { Text("Public publishable key") }, singleLine = true, enabled = !busy)
                    OutlinedTextField(email, { email = it }, modifier = Modifier.fillMaxWidth(), colors = fieldColors, label = { Text("Private sync account email") }, singleLine = true, enabled = !busy)
                    OutlinedTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(), colors = fieldColors, label = { Text("Private sync account password") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation())
                    TextButton(enabled = configScope != null && valid != null && !busy, onClick = { scope.launch { saveConfiguration() } }) { Text("Save configuration") }
                    TextButton(enabled = configScope != null && !busy, onClick = {
                        val id = profileId ?: return@TextButton
                        scope.launch {
                            if (Cs3HistorySync.disconnect(id, forgetConfig = true)) {
                                url = ""; key = ""; email = ""; password = ""
                                configStatus = "Saved configuration cleared."
                            } else configStatus = "Could not clear saved configuration."
                        }
                    }) { Text("Forget saved configuration") }
                    TextButton(enabled = configScope != null && !busy && saved != null, onClick = {
                        val id = profileId ?: return@TextButton
                        scope.launch { Cs3HistorySync.disconnect(id) }
                    }) { Text("Disconnect saved session") }
                    Button(enabled = enabled && configScope != null && valid != null && !busy && password.isNotBlank(), onClick = {
                        val id = profileId ?: return@Button
                        val enteredConfig = valid ?: return@Button
                        val enteredPassword = password
                        password = ""
                        busy = true
                        scope.launch {
                            try { Cs3HistorySync.connect(enteredConfig.url, enteredConfig.key, enteredConfig.email, enteredPassword, id, upload) }
                            finally { busy = false }
                        }
                    }) { Text(if (busy) "Connecting…" else "Connect private sync") }
                } else {
                    Button(onClick = { val id = profileId ?: return@Button; scope.launch { Cs3HistorySync.disconnect(id) } }) { Text("Disconnect private sync") }
                }
                if (configStatus.isNotEmpty()) Text(configStatus, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Text(if (sync.scopeKey != null && sync.scopeKey != configScope) "Not connected" else sync.status, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
                if (!upload) Text("Windows can update an existing Android episode after you confirm the matching title and play it. New episodes without a confirmed Android identity stay local.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
