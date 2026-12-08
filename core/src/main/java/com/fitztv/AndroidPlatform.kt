package com.fitztv

import android.content.Context
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import java.io.File
import java.io.InputStream

class AndroidPlatform(context: Context) : Platform {
    private val app = context.applicationContext
    override val filesDir: File get() = app.filesDir
    override fun prefs(name: String): KeyValueStore {
        val p = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        return object : KeyValueStore {
            override fun getString(key: String): String? = p.getString(key, null)
            override fun putString(key: String, value: String) { p.edit().putString(key, value).apply() }
        }
    }
    override fun openAsset(name: String): InputStream? = runCatching { app.assets.open(name) }.getOrNull()
}
