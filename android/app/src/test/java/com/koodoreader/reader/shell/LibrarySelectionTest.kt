package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LibrarySelectionTest {

    @Test
    fun `multi delete only affects selected books`() {
        val state = LibrarySelection().toggle("a").toggle("b")
        assertEquals(setOf("a", "b"), state.selected)
    }

    @Test
    fun `toggle twice removes the key`() {
        val state = LibrarySelection().toggle("a").toggle("a")
        assertFalse(state.active)
        assertEquals(emptySet<String>(), state.selected)
    }

    @Test
    fun `selectAll and clear`() {
        val state = LibrarySelection().selectAll(listOf("a", "b", "c"))
        assertEquals(setOf("a", "b", "c"), state.selected)
        assertTrue(state.active)
        assertEquals(LibrarySelection(), state.clear())
    }

    @Test
    fun `rangeTo selects every book between the anchor and the target`() {
        val order = listOf("a", "b", "c", "d", "e")
        val state = LibrarySelection().toggle("b").rangeTo(order, "d")
        assertEquals(setOf("b", "c", "d"), state.selected)
        assertEquals("d", state.anchor)
    }

    @Test
    fun `rangeTo works backwards and keeps earlier selections`() {
        val order = listOf("a", "b", "c", "d", "e")
        val state = LibrarySelection().toggle("e").toggle("d").rangeTo(order, "b")
        assertEquals(setOf("d", "e", "b", "c"), state.selected)
    }

    @Test
    fun `rangeTo falls back to toggle without an anchor or off-shelf key`() {
        val order = listOf("a", "b")
        assertEquals(setOf("b"), LibrarySelection().rangeTo(order, "b").selected)
        val anchored = LibrarySelection().toggle("a")
        assertEquals(setOf("a", "x"), anchored.rangeTo(order, "x").selected)
    }
}
