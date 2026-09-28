package com.hsk.transitboard

import android.content.Context
import java.io.IOException

/** Group metadata is separate from the existing Room database; no schema migration is needed. */
internal class StopGroupSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("stop_groups_v1", Context.MODE_PRIVATE)

    fun load(): StopGroupSettings = preferences.getString("settings", null)
        ?.let(StopGroupSettingsCodec::decode) ?: StopGroupSettings()

    // Call on Dispatchers.IO and publish UI state only after persistence succeeds.
    fun save(settings: StopGroupSettings) {
        val encoded = StopGroupSettingsCodec.encode(settings)
        val editor = preferences.edit()
        // Retain the prior group configuration for recovery; saved stop rows are never touched.
        preferences.getString("settings", null)?.let { previous ->
            editor.putString("history_${java.util.UUID.randomUUID()}", previous)
        }
        if (!editor.putString("settings", encoded).commit()) {
            throw IOException("Could not persist stop groups")
        }
    }
}
