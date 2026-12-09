package com.aixiaohuadb.macro

import org.junit.Assert.assertEquals
import org.junit.Test

class MacroFavoritesStoreTest {
    @Test
    fun encodeDecode_roundTrip() {
        val ids = listOf(1001L, 1003L, 1008L)
        assertEquals(ids, MacroFavoritesStore.decode(MacroFavoritesStore.encode(ids)))
    }

    @Test
    fun decode_ignoresJunk() {
        assertEquals(listOf(1L, 2L), MacroFavoritesStore.decode("1,x,2,,3a"))
    }
}
