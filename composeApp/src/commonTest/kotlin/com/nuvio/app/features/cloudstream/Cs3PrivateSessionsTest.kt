package com.nuvio.app.features.cloudstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class Cs3PrivateSessionsTest {
    private val cfg = Cs3HistoryConfig("https://abcdefghijklmnopqrst.supabase.co", "sb_publishable_example", "owner@example.com")
    @Test fun boundToExactAccountProfileAndProject() {
        val payload = Cs3PrivateSessions.encode("scope-a", cfg, "fake-refresh")
        assertEquals("fake-refresh", Cs3PrivateSessions.decode(payload, "scope-a", cfg))
        assertNull(Cs3PrivateSessions.decode(payload, "scope-b", cfg))
        assertNull(Cs3PrivateSessions.decode(payload, "scope-a", cfg.copy(email = "other@example.com")))
        assertNull(Cs3PrivateSessions.decode(payload, "scope-a", cfg.copy(url = "https://zyxwvutsrqponmlkjihg.supabase.co")))
        assertNull(Cs3PrivateSessions.decode("bad payload", "scope-a", cfg))
    }
    @Test fun rejectsEmptyToken() {
        assertNull(Cs3PrivateSessions.decode(Cs3PrivateSessions.encode("scope-a", cfg, ""), "scope-a", cfg))
    }
}
