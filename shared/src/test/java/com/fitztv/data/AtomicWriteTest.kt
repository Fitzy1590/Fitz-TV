package com.fitztv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.concurrent.thread

class AtomicWriteTest {
    private val dir: File = Files.createTempDirectory("atomic").toFile()
    private val file = File(dir, "cache/x.json")

    @Test fun concurrentWritersNeverMix() {
        val texts = listOf("a", "b", "c", "d").map { it.repeat(200_000) }
        texts.map { t -> thread { repeat(20) { file.writeAtomic(t) } } }.forEach { it.join() }
        assertEquals(true, file.readText() in texts)
        assertEquals(listOf("x.json"), file.parentFile.list()!!.toList())
    }

    @Test fun failedWriteKeepsTheOldFile() {
        file.writeAtomic("old")
        assertThrows(IOException::class.java) { file.writeAtomic { it.write(1); throw IOException("killed") } }
        assertEquals("old", file.readText())
    }
}
