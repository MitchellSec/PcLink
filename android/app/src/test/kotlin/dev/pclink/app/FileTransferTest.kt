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

    // ---------- 0.10.0: checks and retries ----------

    @Test
    fun sha256HexMatchesTheStandardValue() =
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Hex("abc".toByteArray()))

    @Test
    fun aDamagedOrLostChunkIsReadAgainFromTheSameOffset() = runBlocking {
        val file = "abcdefgh".toByteArray()
        val offsets = mutableListOf<Long>()
        val waits = mutableListOf<Long>()
        var calls = 0
        val out = java.io.ByteArrayOutputStream()
        val error = pullFile(read = { offset ->
            offsets += offset
            calls++
            val bytes = file.copyOfRange(offset.toInt(), offset.toInt() + 4)
            when (calls) {
                2 -> ReadStep(null, error = QuickError.NETWORK) // lost on the way
                3 -> ReadStep(FileReadInfo(8, 4, "t", true, sha256Hex(bytes)), "XXXX".toByteArray()) // damaged
                else -> ReadStep(FileReadInfo(8, 4, "t", offset + 4 >= 8, sha256Hex(bytes)), bytes)
            }
        }, write = { out.write(it) }, progress = { _, _ -> }, sleep = { waits += it })
        assertNull(error)
        assertEquals("abcdefgh", String(out.toByteArray()))
        assertEquals(listOf(0L, 4L, 4L, 4L), offsets)
        assertEquals(listOf(2_000L, 4_000L), waits)
    }

    @Test
    fun retriesStopAfterThreeAndOtherErrorsAreNotRetried() = runBlocking {
        var calls = 0
        assertEquals(QuickError.TIMEOUT, pullFile(read = { calls++; ReadStep(null, error = QuickError.TIMEOUT) },
            write = {}, progress = { _, _ -> }, sleep = {}))
        assertEquals(4, calls)
        calls = 0
        assertEquals(QuickError.DISK_FULL, pushFile(next = { "a".toByteArray() }, send = { _, _, _ -> calls++; null to QuickError.DISK_FULL },
            progress = {}, sleep = {}).second)
        assertEquals(1, calls)
    }

    @Test
    fun aChunkTheServerLostIsSentAgain() = runBlocking {
        val chunks = mutableListOf("abc".toByteArray(), "de".toByteArray())
        val sent = mutableListOf<Long>()
        var failOnce = true
        val (saved, error) = pushFile(next = { chunks.removeFirstOrNull() }, send = { offset, bytes, last ->
            sent += offset
            if (offset == 3L && failOnce) { failOnce = false; null to QuickError.CHECKSUM }
            else FileWriteInfo(offset + bytes.size, if (last) "x.txt" else null) to null
        }, progress = {}, sleep = {})
        assertNull(error)
        assertEquals("x.txt", saved)
        assertEquals(listOf(0L, 3L, 3L), sent)
    }

    @Test
    fun checksumAndNetworkErrorsAreRecognised() {
        val failed = AppResult.Success(CommandDto("c", "d", CommandType.FILE_WRITE, status = CommandStatus.FAILED, error = JsonPrimitive("CHECKSUM_MISMATCH: damaged")))
        assertEquals(QuickError.CHECKSUM, quickError(failed))
        assertEquals(QuickError.NETWORK, quickError(AppResult.Failure(dev.pclink.core.model.AppError.Network)))
    }
}
