package com.nuvio.app.features.cloudstream

import androidx.compose.runtime.Composable
import com.nuvio.app.features.watchprogress.ContinueWatchingItem

@Composable
internal expect fun Cs3ProviderSearchSection(query: String)

@Composable
internal expect fun Cs3HistoryPlaybackDialog(
    row: Cs3HistoryRow,
    startFromBeginning: Boolean,
    onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
)

@Composable
internal expect fun Cs3PortedHistoryPlaybackDialog(
    item: ContinueWatchingItem,
    startFromBeginning: Boolean,
    onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
)
