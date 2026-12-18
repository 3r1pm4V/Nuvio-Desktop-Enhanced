package com.nuvio.app.features.cloudstream

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class SkyCs3SourceHeadersTest {
    @Test
    fun explicitHeaderIsNotOverwrittenByFallback() {
        val link = Json.parseToJsonElement("""
            {"referer":"https://example.invalid/fallback","headers":{"referer":"https://example.invalid/explicit","Referer":"https://example.invalid/duplicate","Accept":"video/mp4"}}
        """).jsonObject
        assertEquals(mapOf("referer" to "https://example.invalid/explicit", "Accept" to "video/mp4"), skyCs3SourceHeaders(link))
    }

    @Test
    fun fallbackOnlyWhenExplicitFieldIsAbsent() {
        val link = Json.parseToJsonElement("""
            {"referer":"https://example.invalid/title","headers":{"Accept":"video/mp4","Host":"example.invalid","X-Invalid":"line\nsecond","X-Number":3}}
        """).jsonObject
        assertEquals(mapOf("Accept" to "video/mp4", "Referer" to "https://example.invalid/title"), skyCs3SourceHeaders(link))
    }

    @Test
    fun noHeaderFabricationWhenNoMetadataExists() {
        val link = Json.parseToJsonElement("""{"url":"https://example.invalid/video.mp4"}""").jsonObject
        assertEquals(emptyMap(), skyCs3SourceHeaders(link))
    }
}
