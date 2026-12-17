package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.cloudstream.Cs3HistorySync
import kotlinx.coroutines.launch

@Composable
internal fun Cs3PrivateHistoryPanel(profileId: Int?, enabled: Boolean, upload: Boolean) {
    val sync by Cs3HistorySync.state.collectAsState()
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Private CS3 history sync", style = MaterialTheme.typography.titleMedium)
        Text("Use your own separate Supabase project with the CS3 history SQL migration. This does not change your Nuvio account or backend.")
        Text("History syncs every minute while connected. Signing in again is required after restart or profile change. Only titles, safe artwork links, episode numbers and positions are shared; no playable plugin data.")
        if (!sync.connected) {
            OutlinedTextField(url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Private project HTTPS URL") }, singleLine = true, enabled = !busy)
            OutlinedTextField(key, { key = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Public publishable key") }, singleLine = true, enabled = !busy)
            OutlinedTextField(email, { email = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Private sync account email") }, singleLine = true, enabled = !busy)
            OutlinedTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Private sync account password") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation())
            Button(enabled = enabled && profileId != null && !busy && password.isNotBlank(), onClick = {
                val id = profileId ?: return@Button
                val enteredPassword = password
                password = ""
                busy = true
                scope.launch {
                    try { Cs3HistorySync.connect(url, key, email, enteredPassword, id, upload) }
                    finally { busy = false }
                }
            }) { Text(if (busy) "Connecting…" else "Connect private sync") }
        } else {
            Button(onClick = { scope.launch { Cs3HistorySync.disconnect() } }) { Text("Disconnect private sync") }
        }
        Text(sync.status)
        if (!upload) Text("Windows displays CS3 history from Android. Playback requires a compatible provider and is not enabled by history sync.")
    }
}
