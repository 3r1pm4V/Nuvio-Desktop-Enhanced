package com.nuvio.app.features.cloudstream

import platform.Foundation.NSUserDefaults

internal actual object Cs3HistoryConfigStorage {
    private val defaults get() = NSUserDefaults.standardUserDefaults
    private fun key(scope: String): String = "nuvio_cs3_history_config_$scope"

    actual fun load(scope: String): String? = defaults.stringForKey(key(scope))

    actual fun save(scope: String, payload: String): Boolean {
        defaults.setObject(payload, forKey = key(scope))
        return defaults.synchronize()
    }

    actual fun clear(scope: String): Boolean {
        defaults.removeObjectForKey(key(scope))
        return defaults.synchronize()
    }
}
