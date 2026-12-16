package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.features.cloudstream.CloudStreamLoadItem
import com.nuvio.app.features.cloudstream.CloudStreamSearchItem
import com.nuvio.app.features.cloudstream.DesktopCs3FixtureProvider
import com.nuvio.app.features.cloudstream.DesktopCs3Result
import com.nuvio.app.features.cloudstream.desktopCs3FixtureRuntime
import kotlinx.coroutines.launch

@Composable
internal fun DesktopCs3RuntimeLab() {
    val runtime = remember { desktopCs3FixtureRuntime() }
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("Desktop") }
    var results by remember { mutableStateOf(emptyList<CloudStreamSearchItem>()) }
    var detail by remember { mutableStateOf<CloudStreamLoadItem?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun launchOperation(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try { operation() } finally { busy = false }
        }
    }

    NuvioSurfaceCard {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("JVM runtime lab", style = MaterialTheme.typography.titleMedium)
            Text(
                "Offline bundled sample. Tests search, metadata, episodes and link resolution. " +
                    "No downloadable CS3 execution or video playback.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { expanded = !expanded }, enabled = !busy) {
                Text(if (expanded) "Hide diagnostic" else "Open diagnostic")
            }
            if (expanded) {
                NuvioInputField(value = query, onValueChange = { query = it.take(200) }, placeholder = "Search sample")
                NuvioPrimaryButton(text = if (busy) "Working…" else "Search fixture", enabled = !busy && query.isNotBlank(),
                    onClick = {
                        val term = query
                        launchOperation {
                            results = emptyList()
                            detail = null
                            when (val result = runtime.search(DesktopCs3FixtureProvider.id, term)) {
                                is DesktopCs3Result.Success -> {
                                    results = result.value
                                    message = "${results.size} sample results"
                                }
                                is DesktopCs3Result.Failure -> message = result.message
                            }
                        }
                    })
                results.forEach { item ->
                    TextButton(enabled = !busy, onClick = {
                        launchOperation {
                            detail = null
                            when (val result = runtime.load(item)) {
                                is DesktopCs3Result.Success -> detail = result.value
                                is DesktopCs3Result.Failure -> message = result.message
                            }
                        }
                    }) { Text(item.name) }
                }
                detail?.let { loaded ->
                    Text("${loaded.name} · ${loaded.episodes.size} episodes")
                    loaded.episodes.forEach { episode ->
                        TextButton(enabled = !busy, onClick = {
                            launchOperation {
                                when (val result = runtime.resolve(loaded, episode)) {
                                    is DesktopCs3Result.Success -> message = result.value.joinToString("\n") {
                                        "${episode.name} → ${it.name}\n${it.url} (fixture, not playable)"
                                    }
                                    is DesktopCs3Result.Failure -> message = result.message
                                }
                            }
                        }) { Text("Resolve ${episode.name}") }
                    }
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
