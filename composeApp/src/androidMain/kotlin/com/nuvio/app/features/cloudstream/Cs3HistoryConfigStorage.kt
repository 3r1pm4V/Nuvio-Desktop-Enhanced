package com.nuvio.app.features.cloudstream

import android.content.Context
import android.content.SharedPreferences

internal actual object Cs3HistoryConfigStorage {
    private var prefs: SharedPreferences? = null

    fun initialize(context: Context) {
        Cs3HistorySecretStorage.initialize(context)
        prefs = context.applicationContext.getSharedPreferences("nuvio_cs3_history_config", Context.MODE_PRIVATE)
    }

    actual fun load(scope: String): String? = prefs?.getString(scope, null)

    actual fun save(scope: String, payload: String): Boolean =
        prefs?.edit()?.putString(scope, payload)?.commit() ?: false

    actual fun clear(scope: String): Boolean =
        prefs?.edit()?.remove(scope)?.commit() ?: false
}
