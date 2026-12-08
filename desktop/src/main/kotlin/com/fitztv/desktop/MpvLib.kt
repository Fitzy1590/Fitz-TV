package com.fitztv.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File

/** The few libmpv C functions the player uses (client.h). */
interface MpvLib : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer)
    /** JNA passes a String[] as a NULL-terminated char**. */
    fun mpv_command(ctx: Pointer, args: Array<String>): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_error_string(error: Int): String

    companion object {
        /** Folders searched for libmpv-2.dll, in order. */
        fun searchDirs(): List<File> = listOfNotNull(
            System.getProperty("compose.application.resources.dir"),
            System.getProperty("user.dir"),
            File(System.getProperty("user.dir"), "libs").path,
            System.getenv("LOCALAPPDATA")?.let { "$it/FitzTV" },
        ).map { File(it) }

        /** Loads libmpv-2.dll, or throws with the folders it looked in. */
        fun load(): MpvLib {
            System.setProperty("jna.encoding", "UTF-8")
            val dll = searchDirs().map { File(it, "libmpv-2.dll") }.firstOrNull { it.isFile }
                ?: throw UnsatisfiedLinkError("libmpv-2.dll not found. Looked in: " + searchDirs().joinToString { it.path })
            return Native.load(dll.absolutePath, MpvLib::class.java)
        }
    }
}
