package com.fitztv.desktop

import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import java.io.File
import java.io.InputStream
import java.util.Properties

/** Desktop host for `:shared`: app data under %LOCALAPPDATA%\FitzTV (credentials stay on this PC), prefs as small files. */
class DesktopPlatform : Platform {
    override val filesDir: File = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "FitzTV/data").apply { mkdirs() }

    override fun prefs(name: String): KeyValueStore = object : KeyValueStore {
        private val file = File(filesDir, "$name.properties")
        private val props = Properties().apply { if (file.isFile) file.inputStream().use { load(it.reader(Charsets.UTF_8)) } }

        @Synchronized override fun getString(key: String): String? = props.getProperty(key)

        @Synchronized override fun putString(key: String, value: String) {
            props.setProperty(key, value)
            val tmp = File(filesDir, "$name.properties.tmp")
            tmp.outputStream().use { props.store(it.writer(Charsets.UTF_8), null) }
            tmp.renameTo(file).also { if (!it) { file.delete(); tmp.renameTo(file) } }
        }
    }

    override fun openAsset(name: String): InputStream? = DesktopPlatform::class.java.getResourceAsStream("/$name")
}
