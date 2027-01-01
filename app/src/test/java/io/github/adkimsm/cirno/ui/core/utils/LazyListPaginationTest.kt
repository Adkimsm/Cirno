package io.github.adkimsm.cirno.ui.core.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class LazyListPaginationTest {

    @Test
    fun keepsLimitBeforePrefetchThreshold() {
        assertEquals(
            30,
            nextDisplayLimit(
                currentLimit = 30,
                totalCount = 100,
                lastVisibleIndex = 21,
                pageSize = 30,
                prefetchThreshold = 8,
            ),
        )
    }

    @Test
    fun expandsByPageSizeAtOrPastPrefetchThreshold() {
        assertEquals(
            60,
            nextDisplayLimit(
                currentLimit = 30,
                totalCount = 100,
                lastVisibleIndex = 22,
                pageSize = 30,
                prefetchThreshold = 8,
            ),
        )
        assertEquals(
            90,
            nextDisplayLimit(
                currentLimit = 60,
                totalCount = 100,
                lastVisibleIndex = 58,
                pageSize = 30,
                prefetchThreshold = 8,
            ),
        )
    }

    @Test
    fun clampsExpandedLimitToTotalCount() {
        assertEquals(
            45,
            nextDisplayLimit(
                currentLimit = 30,
                totalCount = 45,
                lastVisibleIndex = 25,
                pageSize = 30,
                prefetchThreshold = 8,
            ),
        )
    }

    @Test
    fun ignoresNegativeIndexOrAlreadyFullyLoadedList() {
        assertEquals(
            30,
            nextDisplayLimit(
                currentLimit = 30,
                totalCount = 100,
                lastVisibleIndex = -1,
            ),
        )
        assertEquals(
            30,
            nextDisplayLimit(
                currentLimit = 30,
                totalCount = 30,
                lastVisibleIndex = 29,
            ),
        )
        assertEquals(
            30,
            nextDisplayLimit(
                currentLimit = 30,
                totalCount = 12,
                lastVisibleIndex = 11,
            ),
        )
    }

    @Test
    fun expandsWhenTotalCountGrowsProgressively() {
        assertEquals(
            30,
            nextDisplayLimit(
                currentLimit = 30,
                totalCount = 30,
                lastVisibleIndex = 25,
            ),
        )
        assertEquals(
            60,
            nextDisplayLimit(
                currentLimit = 30,
                totalCount = 60,
                lastVisibleIndex = 25,
            ),
        )
    }
}
