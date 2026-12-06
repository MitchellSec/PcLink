package dev.pclink.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.10.1: walking folders for folder transfers, and pictures for the PC's clipboard. */
class FoldersAndImagesTest {
    /** A fake tree: path → entries (folders end with "/"). */
    private val tree = mapOf(
        "" to listOf("a.txt", "Fotos/", "vazia/"),
        "Fotos" to listOf("1.jpg", "Viagem/"),
        "Fotos/Viagem" to listOf("2.jpg"),
        "vazia" to emptyList(),
    )

    private fun children(path: String): Pair<List<TreeItem<String>>, Boolean>? = tree[path]?.let { names ->
        names.map { n ->
            val dir = n.endsWith("/")
            val name = n.trimEnd('/')
            TreeItem(childPath(path, name), name, dir, if (dir) null else 1L)
        } to false
    }

    @Test fun walksEveryFileWithItsFolders() = runBlocking {
        val walk = walkFolder("", { children(it) })!!
        assertEquals(listOf("a.txt" to emptyList(), "1.jpg" to listOf("Fotos"), "2.jpg" to listOf("Fotos", "Viagem")),
            walk.files.map { it.name to it.folders })
        assertEquals("Fotos/Viagem/2.jpg", walk.files.last().key)
        assertFalse(walk.cut)
    }

    @Test fun stopsAtTheDepthAndFileLimits() = runBlocking {
        val shallow = walkFolder("", { children(it) }, maxDepth = 1)!!
        assertEquals(listOf("a.txt", "1.jpg"), shallow.files.map { it.name })
        assertTrue(shallow.cut)
        val few = walkFolder("", { children(it) }, maxFiles = 2)!!
        assertEquals(2, few.files.size)
        assertTrue(few.cut)
    }

    @Test fun aFolderThatCannotBeListedStopsTheWalk() = runBlocking {
        assertNull(walkFolder("", { if (it == "Fotos") null else children(it) }))
    }

    @Test fun aCutListingIsReported() = runBlocking {
        assertTrue(walkFolder("", { p -> children(p)?.let { it.first to (p == "Fotos") } })!!.cut)
    }

    @Test fun uploadFoldersAreMadeSafeForThePc() =
        assertEquals("Minhas_ fotos/Viagem_2026/_CON", uploadDir("Minhas: fotos", listOf("Viagem?2026", "CON")))

    @Test fun picturesThePcOpensGoAsTheyAre() {
        assertEquals("png", ClipImages.keepAs("image/png", 1000, 800, 600))
        assertEquals("jpg", ClipImages.keepAs("image/jpeg", 1000, 800, 600))
        assertEquals("gif", ClipImages.keepAs("image/gif", 1000, 10, 10))
        assertNull(ClipImages.keepAs("image/heic", 1000, 800, 600))
        assertNull(ClipImages.keepAs("image/webp", 1000, 800, 600))
        assertNull(ClipImages.keepAs("image/png", ClipImages.MAX_BYTES + 1, 800, 600))
        assertNull(ClipImages.keepAs("image/png", 1000, ClipImages.MAX_SIDE + 1, 600))
    }

    @Test fun bigPicturesAreShrunkByPowersOfTwo() {
        assertEquals(1, ClipImages.sampleSize(4000, 3000))
        assertEquals(2, ClipImages.sampleSize(8000, 6000))
        assertEquals(4, ClipImages.sampleSize(12000, 9000))
    }

    @Test fun chunksAreTheFourMebibytesTheProtocolAllows() = assertEquals(4 * 1024 * 1024, FILE_CHUNK_BYTES)
}
