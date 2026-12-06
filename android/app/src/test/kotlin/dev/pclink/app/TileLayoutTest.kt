package dev.pclink.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TileLayoutTest {
    private val defaults = listOf(listOf("cpu", "gpu:1"), listOf("cpu_temp", "gpu_temp:1"), listOf("ram", "gpu:0"), listOf("disk:C:", "disk:D:"), listOf("net"))

    @Test
    fun withoutAChoiceTheDefaultRowsStay() {
        assertEquals(defaults, arrangeTiles(defaults + listOf(emptyList()), null))
    }

    @Test
    fun aChosenOrderGoesTwoByTwoAndNewTilesComeLast() {
        val saved = listOf("ram", "cpu", "gone", "cpu_temp", "gpu_temp:1", "gpu:1", "gpu:0", "net", "disk:C:")
        assertEquals(
            listOf(listOf("ram", "cpu"), listOf("cpu_temp", "gpu_temp:1"), listOf("gpu:1", "gpu:0"), listOf("net", "disk:C:"), listOf("disk:D:")),
            arrangeTiles(defaults, saved),
        )
    }

    @Test
    fun aDraggedTileSwapsPlacesWithTheOneItIsDroppedOn() {
        val order = listOf("a", "b", "c", "d")
        assertEquals(listOf("c", "b", "a", "d"), moveTile(order, "a", "c"))
        assertEquals(listOf("d", "b", "c", "a"), moveTile(order, "d", "a"))
        assertEquals(order, moveTile(order, "a", "a"))
        assertEquals(order, moveTile(order, "x", "a"))
    }
}
