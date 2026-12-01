package com.aixiaohuadb.di

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColdStartAliasRevalidateTest {
    @Test
    fun `cold revalidate runs only when all stores restored successfully`() {
        assertFalse(
            AppContainer.shouldSkipColdAliasRevalidate(
                overlayFailed = false,
                aliasFailed = false,
                bindingFailed = false,
            ),
        )
    }

    @Test
    fun `cold revalidate skipped when any store restore failed`() {
        assertTrue(
            AppContainer.shouldSkipColdAliasRevalidate(
                overlayFailed = true,
                aliasFailed = false,
                bindingFailed = false,
            ),
        )
        assertTrue(
            AppContainer.shouldSkipColdAliasRevalidate(
                overlayFailed = false,
                aliasFailed = true,
                bindingFailed = false,
            ),
        )
        assertTrue(
            AppContainer.shouldSkipColdAliasRevalidate(
                overlayFailed = false,
                aliasFailed = false,
                bindingFailed = true,
            ),
        )
        assertTrue(
            AppContainer.shouldSkipColdAliasRevalidate(
                overlayFailed = true,
                aliasFailed = true,
                bindingFailed = true,
            ),
        )
    }
}
