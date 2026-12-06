package dev.pclink.app

import dev.pclink.core.model.AppResult
import dev.pclink.core.model.CommandDto
import dev.pclink.core.model.CommandStatus
import dev.pclink.core.model.CommandType
import dev.pclink.core.model.FileReadInfo
import dev.pclink.core.model.FileWriteInfo
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTransferTest {
    @Test
    fun pathsGoDownAndUp() {
        assertEquals("a", childPath("", "a"))
        assertEquals("a/b", childPath("a", "b"))
        assertEquals("a", parentPath("a/b"))
        assertEquals("", parentPath("a"))
    }

    @Test
    fun namesAreMadeSafeForThePc() {
        assertEquals("foto 1.jpg", safePcName("foto 1.jpg"))
        assertEquals("a_b_c.txt", safePcName("a/b:c.txt"))
        assertEquals("_CON.txt", safePcName("CON.txt"))
        assertEquals("_com1", safePcName("com1"))
        assertEquals("nota", safePcName("nota. "))
        assertEquals("arquivo", safePcName("..."))
        val long = safePcName("x".repeat(300) + ".pdf")
        assertEquals(200, long.length)
        assertTrue(long.endsWith(".pdf"))
    }

    @Test
    fun aDownloadIsWrittenChunkByChunk() = runBlocking {
        val file = "abcdefghij".toByteArray()
        val out = java.io.ByteArrayOutputStream()
        var lastProgress = 0L
        val error = pullFile(read = { offset ->
            val n = minOf(4, file.size - offset.toInt())
            ReadStep(FileReadInfo(file.size.toLong(), n, "t", offset + n >= file.size), file.copyOfRange(offset.toInt(), offset.toInt() + n))
        }, write = { out.write(it) }, progress = { done, _ -> lastProgress = done })
        assertNull(error)
        assertArrayEquals(file, out.toByteArray())
        assertEquals(10L, lastProgress)
    }

    @Test
    fun aFileThatChangesMidDownloadStops() = runBlocking {
        var calls = 0
        val error = pullFile(read = { _ ->
            calls++
            ReadStep(FileReadInfo(if (calls == 1) 10 else 12, 4, "t", false), ByteArray(4))
        }, write = {}, progress = { _, _ -> })
        assertEquals(QuickError.FILE_CHANGED, error)
    }

    @Test
    fun anEmptyFileDownloadsAsEmpty() = runBlocking {
        val error = pullFile(read = { ReadStep(FileReadInfo(0, 0, "t", true)) }, write = { error("no write") }, progress = { _, _ -> })
        assertNull(error)
    }

    @Test
    fun anUploadFlagsOnlyTheLastChunk() = runBlocking {
        val chunks = ArrayDeque(listOf("abc".toByteArray(), "de".toByteArray()))
        val sent = mutableListOf<Triple<Long, String, Boolean>>()
        val (saved, error) = pushFile(next = { chunks.removeFirstOrNull() }, send = { offset, bytes, last ->
            sent += Triple(offset, String(bytes), last)
            FileWriteInfo(offset + bytes.size, if (last) "foto (2).jpg" else null) to null
        }, progress = {})
        assertNull(error)
        assertEquals("foto (2).jpg", saved)
        assertEquals(listOf(Triple(0L, "abc", false), Triple(3L, "de", true)), sent)
    }

    @Test
    fun anUploadStopsAtTheFirstErrorAndRefusesEmptyFiles() = runBlocking {
        val chunks = ArrayDeque(listOf("abc".toByteArray(), "de".toByteArray()))
        val (_, error) = pushFile(next = { chunks.removeFirstOrNull() }, send = { _, _, _ -> null to QuickError.DISK_FULL }, progress = {})
        assertEquals(QuickError.DISK_FULL, error)
        assertEquals(QuickError.EMPTY_FILE, pushFile(next = { null }, send = { _, _, _ -> error("no send") }, progress = {}).second)
    }

    @Test
    fun pcFileErrorsAreTold() {
        fun failed(e: String) = AppResult.Success(CommandDto("c", "d", CommandType.FILE_WRITE, status = CommandStatus.FAILED, error = JsonPrimitive(e)))
        assertEquals(QuickError.DISK_FULL, quickError(failed("DISK_FULL: Not enough free space")))
        assertEquals(QuickError.FILE_LOCKED, quickError(failed("FILE_BUSY: in use")))
        assertEquals(QuickError.FILE_LOCKED, quickError(failed("ACCESS_DENIED: links")))
        assertEquals(QuickError.NOT_FOUND, quickError(failed("NOT_FOUND: File not found.")))
    }
}
