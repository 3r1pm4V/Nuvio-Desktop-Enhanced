package com.nuvio.app.features.cloudstream

object CloudStreamCompatibilityResolver {
    fun resolve(
        metadata: CloudStreamPluginMetadata,
        supportsAndroidDex: Boolean = false,
    ): CloudStreamCompatibility {
        return when {
            supportsAndroidDex -> {
                CloudStreamCompatibility(
                    runtimeKind = CloudStreamRuntimeKind.AndroidDex,
                    platformSupport = CloudStreamPlatformSupport.AndroidOnly,
                    reason = "Android full builds execute this standard CloudStream .cs3 package with the embedded CloudStream runtime.",
                )
            }
            else -> {
            CloudStreamCompatibility(
                runtimeKind = CloudStreamRuntimeKind.UnsupportedAndroidDex,
                platformSupport = CloudStreamPlatformSupport.Unsupported,
                reason = "This standard .cs3 package contains Android DEX code, which cannot run on a desktop JVM without a compatible Android runtime.",
            )
            }
        }
    }
}

fun sortCloudStreamEpisodes(episodes: List<CloudStreamEpisode>): List<CloudStreamEpisode> =
    episodes.sortedWith(
        compareBy<CloudStreamEpisode>(
            { it.season ?: Int.MAX_VALUE },
            { it.episode ?: Int.MAX_VALUE },
            { it.name.lowercase() },
        ),
    )
