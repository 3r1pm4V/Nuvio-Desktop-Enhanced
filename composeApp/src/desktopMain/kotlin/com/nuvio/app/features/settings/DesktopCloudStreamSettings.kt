package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.nuvio.app.features.cloudstream.SkyCs3Registry
import com.nuvio.app.features.cloudstream.SkyCs3Descriptor
import com.nuvio.app.features.cloudstream.DesktopCs3CatalogInstaller
import com.nuvio.app.features.cloudstream.CloudStreamPluginMetadata
import com.nuvio.app.features.cloudstream.Cs3HistoryIdentity
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import java.io.File
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.features.cloudstream.CatalogPluginRow
import com.nuvio.app.features.cloudstream.CatalogRepoRow
import com.nuvio.app.features.cloudstream.desktopCloudStreamManager
import com.nuvio.app.features.profiles.ProfileRepository
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** Explicitly trusted CS3 installation; JS plugins use their existing settings. */
@Composable
internal fun DesktopCloudStreamSettings(modifier: Modifier = Modifier) {
    val auth by AuthRepository.state.collectAsStateWithLifecycle()
    val profiles by ProfileRepository.state.collectAsStateWithLifecycle()
    val user = auth as? AuthState.Authenticated
    val profile = profiles.activeProfile

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NuvioSectionLabel("CloudStream (CS3)")
        if (user == null || profile == null || user.userId.isBlank() ||
            (profile.userId.isNotBlank() && profile.userId != user.userId)
        ) {
            NuvioSurfaceCard { Text("Select an active profile to manage CS3 repositories.") }
        } else {
            key(user.userId, profile.profileIndex) {
                SkyCs3PluginSettings()
                ScopedCatalogSettings(user.userId, profile.profileIndex)
                DesktopCs3RuntimeLab()
                Cs3SyncTestPanel(showPlaybackControls = false)
            }
        }
    }
}

@Composable
private fun ScopedCatalogSettings(userId: String, profileIndex: Int) {
    val manager = remember(userId, profileIndex) { desktopCloudStreamManager(userId, profileIndex) }
    val state by manager.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var remove by remember { mutableStateOf<CatalogRepoRow?>(null) }
    val installed by SkyCs3Registry.providers.collectAsState()
    var packageBusy by remember { mutableStateOf(false) }
    var packageStatus by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<CloudStreamPluginMetadata?>(null) }
    val expectedScope = remember(userId, profileIndex) { Cs3HistoryIdentity.scope(userId, profileIndex) }

    LaunchedEffect(manager) {
        manager.initialize()
        manager.refreshDue()
    }
    NuvioSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Repository catalog", style = MaterialTheme.typography.titleMedium)
            Text(
                "Open a repository and install trusted plugins directly. Installing executes third-party code with your Windows user permissions. This catalog is separate from Nuvio JavaScript plugins.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            NuvioInputField(
                value = url,
                onValueChange = { url = it.take(2048) },
                placeholder = "Public HTTPS repo.json or short link",
            )
            NuvioPrimaryButton(
                text = if (state.busy) "Loading metadata…" else "Add repository",
                enabled = state.ready && !state.busy && url.isNotBlank(),
                onClick = {
                    val requested = url
                    scope.launch {
                        manager.add(requested)
                        if (manager.state.value.saved.repos.any { it.requestedUrl == requested.trim() }) url = ""
                    }
                },
            )
            Text("Use public URLs without credentials.", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Check metadata updates automatically")
                    Text(
                        "When this page opens, refresh repositories checked over 24 hours ago.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.saved.autoRefresh,
                    enabled = state.ready && !state.busy,
                    onCheckedChange = { enabled ->
                        scope.launch { manager.setAutoRefresh(enabled) }
                    },
                )
            }
            state.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (packageBusy) Text("Working on plugin…")
            if (packageStatus.isNotBlank()) Text(packageStatus, style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (state.ready && state.saved.repos.isEmpty()) {
        Text("No CS3 repositories added.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    state.saved.repos.forEach { repo ->
        key(repo.sourceUrl) {
            RepoCard(
                repo = repo,
                expanded = repo.sourceUrl in expanded,
                busy = state.busy || packageBusy,
                installed = installed,
                installPlugin = { row ->
                    packageBusy = true
                    packageStatus = ""
                    scope.launch {
                        try {
                            pending = DesktopCs3CatalogInstaller.prepare(repo, row)
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { packageStatus = "Could not prepare plugin. Refresh the repository and retry." }
                        finally { packageBusy = false }
                    }
                },
                removePlugin = { descriptor ->
                    packageBusy = true
                    scope.launch {
                        try { SkyCs3Registry.remove(descriptor); packageStatus = "Plugin removed." }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { packageStatus = "Could not remove plugin." }
                        finally { packageBusy = false }
                    }
                },
                toggle = {
                    expanded = if (repo.sourceUrl in expanded) expanded - repo.sourceUrl else expanded + repo.sourceUrl
                },
                refresh = { scope.launch { manager.refresh(repo.sourceUrl) } },
                remove = { remove = repo },
            )
        }
    }
    pending?.let { metadata ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Trust & install " + metadata.name.take(150) + "?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Version ${metadata.version} · ${DesktopCs3CatalogInstaller.displayOrigin(metadata)}")
                    Text(if (metadata.fileHash != null) "The package SHA-256 will be checked." else
                        "No SHA-256 is declared. Package integrity cannot be independently checked against the catalog.")
                    Text("This plugin executes code with your Windows user permissions, not in a security sandbox. Continue only if you trust its developer and have permission to use its sources.")
                }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    packageBusy = true
                    packageStatus = ""
                    scope.launch {
                        try {
                            val count = DesktopCs3CatalogInstaller.install(metadata, expectedScope)
                            packageStatus = "Installed $count provider(s). Enable them in Search."
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { packageStatus = "Install failed. The package may be invalid, unavailable or incompatible." }
                        finally { packageBusy = false }
                    }
                }) { Text("Trust & install") }
            },
        )
    }
    remove?.let { repo ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text("Remove CS3 repository?") },
            text = { Text(repo.name + "\nInstalled plugins remain available until you remove them in CS3 Windows runtime.") },
            confirmButton = {
                TextButton(onClick = {
                    remove = null
                    scope.launch { manager.remove(repo.sourceUrl) }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RepoCard(
    repo: CatalogRepoRow,
    expanded: Boolean,
    busy: Boolean,
    installed: List<SkyCs3Descriptor>,
    installPlugin: (CatalogPluginRow) -> Unit,
    removePlugin: (SkyCs3Descriptor) -> Unit,
    toggle: () -> Unit,
    refresh: () -> Unit,
    remove: () -> Unit,
) {
    var limit by remember(repo.sourceUrl) { mutableStateOf(25) }
    var query by remember(repo.sourceUrl) { mutableStateOf("") }
    val filtered = remember(repo.plugins, query) {
        repo.plugins.filter { row ->
            row.name.contains(query.trim(), true) || row.internalName.contains(query.trim(), true) ||
                row.author.contains(query.trim(), true)
        }
    }
    NuvioSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CatalogIcon(repo.iconUrl, repo.name)
                Column(Modifier.weight(1f)) {
                    Text(repo.name, style = MaterialTheme.typography.titleMedium)
                    Text("${repo.plugins.size} plugins", style = MaterialTheme.typography.bodySmall)
                    Text(
                        repo.sourceUrl, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            repo.description?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            val checkedAt = remember(repo.lastCheckedAtMs) {
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(repo.lastCheckedAtMs))
            }
            Text("Last checked: $checkedAt", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = toggle) { Text(if (expanded) "Hide plugins" else "View plugins") }
                TextButton(onClick = refresh, enabled = !busy) { Text("Refresh") }
                TextButton(onClick = remove, enabled = !busy) { Text("Remove") }
            }
            if (expanded) {
                NuvioInputField(value = query, onValueChange = { query = it.take(200); limit = 25 }, placeholder = "Filter plugins")
                Text("${filtered.size} matching plugins", style = MaterialTheme.typography.bodySmall)
                filtered.take(limit).forEach { row ->
                    key(row.id) {
                        HorizontalDivider()
                        val descriptor = installed.firstOrNull { it.catalogId == SkyCs3Registry.catalogKey(row.id) }
                        PluginMetadataRow(row, descriptor, busy, { installPlugin(row) }, { descriptor?.let(removePlugin) })
                    }
                }
                if (filtered.size > limit) {
                    TextButton(onClick = { limit += 25 }) { Text("Show more") }
                }
            }
        }
    }
}

@Composable
private fun PluginMetadataRow(row: CatalogPluginRow, installed: SkyCs3Descriptor?, busy: Boolean,
    install: () -> Unit, remove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CatalogIcon(row.iconUrl, row.name)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(row.name, style = MaterialTheme.typography.titleSmall)
            Text(listOfNotNull("v${row.version}", row.language, row.status, row.author.takeIf { it.isNotBlank() })
                .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            row.previousVersion?.let { Text("Version changed from $it to ${row.version}", style = MaterialTheme.typography.bodySmall) }
            row.description?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall) }
            Text(
                (if (installed != null) "Installed v${installed.catalogVersion} · " else "") +
                    if (row.hasSha256) "SHA-256 declared" else "No SHA-256 declared",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (installed == null || row.version > (installed.catalogVersion ?: -1)) {
                    TextButton(onClick = install, enabled = !busy && row.status != "Down") {
                        Text(if (installed == null) "Install" else "Update")
                    }
                }
                if (installed != null) {
                    TextButton(onClick = remove, enabled = !busy) { Text("Uninstall") }
                }
            }
        }
    }
}

@Composable
private fun CatalogIcon(iconUrl: String?, name: String) {
    Box(Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleLarge)
        if (iconUrl != null) {
            AsyncImage(
                model = iconUrl,
                contentDescription = null,
                modifier = Modifier.size(42.dp),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun SkyCs3PluginSettings() {
    val installed by SkyCs3Registry.providers.collectAsState()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { SkyCs3Registry.refresh() }
    NuvioSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("CS3 Windows runtime", style = MaterialTheme.typography.titleMedium)
            Text("Import a trusted .cs3 package. Plugins execute code with your Windows user permissions; the separate JVM is not a security sandbox. Use only sources you are authorized to access.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            NuvioPrimaryButton(text = "Import CS3 file", enabled = !busy, onClick = {
                val chooser = JFileChooser().apply {
                    fileFilter = FileNameExtensionFilter("CloudStream packages (*.cs3)", "cs3")
                    isAcceptAllFileFilterUsed = false
                }
                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) selected = chooser.selectedFile
            })
            if (busy) Text("Working…")
            if (status.isNotBlank()) Text(status)
            installed.groupBy { it.hash }.values.forEach { group ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(group.joinToString { it.name }, modifier = Modifier.weight(1f))
                    TextButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            try { SkyCs3Registry.remove(group.first()); status = "Plugin removed." }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { status = "Could not remove plugin." }
                            finally { busy = false }
                        }
                    }) { Text("Remove") }
                }
            }
            Text("After importing, enable the provider in Search. Existing built-in providers remain available.")
        }
    }
    selected?.let { file ->
        AlertDialog(onDismissRequest = { selected = null },
            title = { Text("Trust this plugin?") },
            text = { Text(file.name + " will execute with your Windows user permissions. Only continue if you trust its developer.") },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = {
                selected = null
                busy = true
                scope.launch {
                    try { status = "Imported " + SkyCs3Registry.install(file) + " provider(s). Enable them in Search." }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { status = "Could not import this package. The plugin or runtime may be incompatible." }
                    finally { busy = false }
                }
            }) { Text("Trust & import") } })
    }
}
