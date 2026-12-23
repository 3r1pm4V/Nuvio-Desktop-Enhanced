package com.nuvio.app.features.player

internal actual object HlsAdFilterProxy {
    actual suspend fun resolvePlaybackUrl(
        url: String,
        streamType: String?,
        requestHeaders: Map<String, String>,
    ): String = url
    actual fun clear() {}
}
