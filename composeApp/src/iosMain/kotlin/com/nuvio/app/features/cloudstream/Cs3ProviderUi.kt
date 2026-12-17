package com.nuvio.app.features.cloudstream

import androidx.compose.runtime.Composable

@Composable
internal actual fun Cs3ProviderSearchSection(query: String) = Unit

@Composable
internal actual fun Cs3HistoryPlaybackDialog(
    row: Cs3HistoryRow,
    startFromBeginning: Boolean,
    onDismiss: () -> Unit,
    onPlay: (Cs3PortedPlaybackRequest) -> Unit,
) = Unit
