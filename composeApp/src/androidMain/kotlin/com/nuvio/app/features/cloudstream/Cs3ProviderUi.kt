package com.nuvio.app.features.cloudstream

import androidx.compose.runtime.Composable
import com.nuvio.app.features.watchprogress.ContinueWatchingItem

@Composable
internal actual fun Cs3ProviderSearchSection(query: String) = Unit

@Composable
internal actual fun Cs3HistoryPlaybackDialog(
    row: Cs3HistoryRow,
    startFromBeginning: Boolean,
    onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) = Unit

@Composable
internal actual fun Cs3PortedHistoryPlaybackDialog(
    item: ContinueWatchingItem,
    startFromBeginning: Boolean,
    onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) = Unit
