package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.features.profiles.ProfileRepository
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioSurfaceCard

/** Desktop uses reviewed built-in API adapters; downloaded CS3 code is not executed. */
@Composable
internal fun DesktopCloudStreamSettings(modifier: Modifier = Modifier) {
    val auth by AuthRepository.state.collectAsStateWithLifecycle()
    val profiles by ProfileRepository.state.collectAsStateWithLifecycle()
    val user = auth as? AuthState.Authenticated
    val profile = profiles.activeProfile
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NuvioSectionLabel("CloudStream (CS3)")
        NuvioSurfaceCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("KKPhim and NguonC", style = MaterialTheme.typography.titleMedium)
                Text("Built-in Windows providers. Enable or disable them in Search.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Only direct HTTPS media supplied by a provider is supported. Previously imported plugin data is kept but not executed.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (user == null || profile == null || user.userId.isBlank() ||
            (profile.userId.isNotBlank() && profile.userId != user.userId)) {
            Text("Select an active profile to manage private CS3 history.")
        } else {
            key(user.userId, profile.profileIndex) {
                DesktopCs3RuntimeLab()
                Cs3SyncTestPanel(showPlaybackControls = false)
            }
        }
    }
}
