package com.fitztv.data

import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Writes through a private temp file, then renames it over [this]. A killed app or two threads saving
 * at once can then never leave a half-written file, which would silently load as "no data".
 */
fun File.writeAtomic(write: (OutputStream) -> Unit) {
    parentFile?.mkdirs()
    val tmp = File.createTempFile(name, ".tmp", parentFile)
    try {
        tmp.outputStream().buffered().use(write)
        Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally {
        tmp.delete()
    }
}

fun File.writeAtomic(text: String) = writeAtomic { it.write(text.toByteArray()) }
