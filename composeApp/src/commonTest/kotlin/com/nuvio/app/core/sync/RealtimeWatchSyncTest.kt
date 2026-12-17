package com.nuvio.app.core.sync

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class RealtimeWatchSyncTest {
    private fun event(user: String = "user-a", profile: Int? = 7, surface: String = "watch_progress", origin: String = "other") =
        buildJsonObject {
            put("user_id", user)
            if (profile != null) put("profile_id", profile)
            put("surface", surface)
            put("origin_client_id", origin)
        }

    @Test fun acceptsOnlyActiveProfileWatchEvents() {
        assertTrue(isWatchSyncInvalidation(event(), "user-a", 7, "self"))
        assertTrue(isWatchSyncInvalidation(event(surface = "watched_items"), "user-a", 7, "self"))
        assertFalse(isWatchSyncInvalidation(event(user = "user-b"), "user-a", 7, "self"))
        assertFalse(isWatchSyncInvalidation(event(profile = 8), "user-a", 7, "self"))
        assertFalse(isWatchSyncInvalidation(event(profile = null), "user-a", 7, "self"))
        assertFalse(isWatchSyncInvalidation(event(surface = "plugins"), "user-a", 7, "self"))
        assertFalse(isWatchSyncInvalidation(event(origin = "self"), "user-a", 7, "self"))
    }

    @Test fun malformedEventsDoNotCrashOrTriggerPull() {
        assertFalse(isWatchSyncInvalidation(buildJsonObject {
            put("profile_id", buildJsonObject {})
            put("surface", "watch_progress")
            put("user_id", "user-a")
        }, "user-a", 7, "self"))
        assertFalse(isWatchSyncInvalidation(buildJsonObject {}, "user-a", 7, "self"))
    }
}
