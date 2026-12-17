package com.nuvio.app.features.cloudstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse

class Cs3HistoryConfigsTest {
    private val endpoint = "https://abcdefghijklmnopqrst.supabase.co"
    private val key = "sb_publishable_abcdefghijklmnopqrstuvwxyz"
    private val official = "https://zyxwvutsrqponmlkjihg.supabase.co"

    @Test fun roundTripOnlyPublicSettings() {
        val config = Cs3HistoryConfigs.validated(" $endpoint/ ", " $key ", " test@example.com ", official)
        assertEquals(Cs3HistoryConfig(endpoint, key, "test@example.com"), config)
        val payload = Cs3HistoryConfigs.encode(requireNotNull(config))
        assertFalse(payload.contains("password"))
        assertFalse(payload.contains("token"))
        assertEquals(config, Cs3HistoryConfigs.decode(payload))
    }

    @Test fun refusesOfficialBackendAndSecretKeys() {
        assertNull(Cs3HistoryConfigs.validated(official, key, "test@example.com", official))
        assertNull(Cs3HistoryConfigs.validated(endpoint, "sb_secret_abcdefghijklmnopqrstuvwxyz", "test@example.com", official))
        assertNull(Cs3HistoryConfigs.validated(endpoint, key, "not-an-email", official))
        assertNull(Cs3HistoryConfigs.decode("invalid"))
    }
}
