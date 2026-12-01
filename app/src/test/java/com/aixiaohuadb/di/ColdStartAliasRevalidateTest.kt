package com.aixiaohuadb.di

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColdStartAliasRevalidateTest {
    @Test
    fun `cold revalidate runs only after successful restore`() {
        assertTrue(
            AppContainer.shouldColdRevalidate(
                initialized = true,
                restoreSucceeded = true,
            ),
        )
    }

    @Test
    fun `cold revalidate skipped when not initialized`() {
        assertFalse(
            AppContainer.shouldColdRevalidate(
                initialized = false,
                restoreSucceeded = true,
            ),
        )
    }

    @Test
    fun `cold revalidate skipped when restore failed`() {
        assertFalse(
            AppContainer.shouldColdRevalidate(
                initialized = true,
                restoreSucceeded = false,
            ),
        )
    }

    @Test
    fun `cold revalidate skipped when not initialized and restore failed`() {
        assertFalse(
            AppContainer.shouldColdRevalidate(
                initialized = false,
                restoreSucceeded = false,
            ),
        )
    }
}
