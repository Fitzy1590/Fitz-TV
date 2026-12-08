package com.fitztv.platform

import java.io.File
import java.io.InputStream

/** Small key-value store (SharedPreferences on Android, a file on desktop). */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

/** What shared code needs from the host: app files, preferences and bundled assets. */
interface Platform {
    /** Private app data folder; caches live in `filesDir/cache`. */
    val filesDir: File
    fun prefs(name: String): KeyValueStore
    /** A file bundled with the app (Android assets, desktop resources), or null if absent. */
    fun openAsset(name: String): InputStream?
}
