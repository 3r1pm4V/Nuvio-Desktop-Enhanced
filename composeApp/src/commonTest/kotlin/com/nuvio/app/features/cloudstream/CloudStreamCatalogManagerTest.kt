package com.nuvio.app.features.cloudstream

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CloudStreamCatalogManagerTest {
    private val manifestUrl = "https://example.test/movie/repo.json"
    private val shortUrl = "https://example.test/short"

    private fun catalog(version: Int): CloudStreamCatalog {
        val manifest = CloudStreamRepositoryParser.parseRepository(manifestUrl,
            """{"name":"Example","pluginLists":["plugins.json"]}""")
        val plugins = CloudStreamRepositoryParser.parsePluginList(manifestUrl, manifest.pluginListUrls.single(),
            """[{"internalName":"test","name":"Test","url":"test.cs3","version":$version}]""")
        return CloudStreamCatalog(manifest, plugins)
    }

    @Test
    fun persistReloadAndMergeAliases() = runTest {
        var payload: String? = null
        var version = 1
        val manager = CloudStreamCatalogManager({ payload }, { payload = it }, { catalog(version) }, { 100 })
        manager.initialize()
        manager.add(shortUrl)
        assertEquals(1, manager.state.value.saved.repos.size)
        assertEquals(shortUrl, manager.state.value.saved.repos.single().requestedUrl)
        assertNotNull(payload)
        version = 2
        manager.add(manifestUrl)
        assertEquals(1, manager.state.value.saved.repos.size)
        val another = CloudStreamCatalogManager({ payload }, { payload = it }, { error("must not fetch while loading cache") }, { 200 })
        another.initialize()
        val row = another.state.value.saved.repos.single().plugins.single()
        assertEquals(2, row.version)
        assertEquals(1, row.previousVersion)
        assertFalse(row.hasSha256)
        another.remove(manifestUrl)
        assertTrue(another.state.value.saved.repos.isEmpty())
    }

    @Test
    fun failedRefreshPreservesSnapshotAndAutoRefreshPreference() = runTest {
        var payload: String? = null
        var failure = false
        var calls = 0
        var now = 100L
        val manager = CloudStreamCatalogManager({ payload }, { payload = it }, {
            calls++
            if (failure) throw CloudStreamCatalogHttpException(404)
            catalog(1)
        }, { now })
        manager.initialize()
        manager.add(shortUrl)
        val saved = payload
        failure = true
        manager.refresh(manifestUrl)
        assertEquals(saved, payload)
        assertEquals(1, manager.state.value.saved.repos.single().plugins.single().version)
        assertTrue(manager.state.value.message.orEmpty().contains("404"))
        now += 24 * 60 * 60 * 1000L
        manager.setAutoRefresh(false)
        manager.refreshDue()
        assertEquals(2, calls)
        assertFalse(manager.state.value.saved.autoRefresh)
        manager.setAutoRefresh(true)
        manager.refreshDue()
        assertEquals(3, calls)
        assertEquals(1, manager.state.value.saved.repos.size)
    }

    @Test
    fun invalidSavedStateCannotBeSilentlyReplaced() = runTest {
        var payload = "not JSON"
        val manager = CloudStreamCatalogManager({ payload }, { payload = it }, { catalog(1) }, { 100 })
        manager.initialize()
        assertFalse(manager.state.value.ready)
        manager.add(shortUrl)
        assertEquals("not JSON", payload)
    }
}
