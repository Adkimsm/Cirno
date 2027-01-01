package io.github.adkimsm.cirno.ui.core.utils

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow

const val DEFAULT_INITIAL_PAGE_SIZE = 30
const val DEFAULT_PAGE_SIZE = 30
const val DEFAULT_PREFETCH_THRESHOLD = 8

data class PaginatedListState<T>(
    val items: List<T>,
    val hasMore: Boolean,
)

internal fun nextDisplayLimit(
    currentLimit: Int,
    totalCount: Int,
    lastVisibleIndex: Int,
    pageSize: Int = DEFAULT_PAGE_SIZE,
    prefetchThreshold: Int = DEFAULT_PREFETCH_THRESHOLD,
): Int {
    if (totalCount <= currentLimit || lastVisibleIndex < 0) return currentLimit
    val visibleCount = minOf(currentLimit, totalCount)
    val triggerIndex = (visibleCount - prefetchThreshold).coerceAtLeast(0)
    return if (lastVisibleIndex >= triggerIndex) {
        (visibleCount + pageSize).coerceAtMost(totalCount)
    } else {
        currentLimit
    }
}

@Composable
fun <T> rememberPaginatedList(
    items: List<T>,
    listState: LazyListState,
    resetKey: Any? = Unit,
    initialPageSize: Int = DEFAULT_INITIAL_PAGE_SIZE,
    pageSize: Int = DEFAULT_PAGE_SIZE,
    prefetchThreshold: Int = DEFAULT_PREFETCH_THRESHOLD,
): PaginatedListState<T> {
    var displayLimit by remember(resetKey) { mutableIntStateOf(initialPageSize) }
    var previousResetKey by remember { mutableStateOf(resetKey) }
    val totalCountState = rememberUpdatedState(items.size)

    LaunchedEffect(listState, resetKey) {
        if (previousResetKey != resetKey) {
            previousResetKey = resetKey
            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                listState.scrollToItem(0)
            }
        }
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            Triple(lastVisible, displayLimit, totalCountState.value)
        }.collect { (lastVisible, limit, total) ->
            val next = nextDisplayLimit(
                currentLimit = limit,
                totalCount = total,
                lastVisibleIndex = lastVisible,
                pageSize = pageSize,
                prefetchThreshold = prefetchThreshold,
            )
            if (next > limit) {
                displayLimit = next
            }
        }
    }

    val visibleItems = remember(items, displayLimit) {
        if (items.size <= displayLimit) items else items.subList(0, displayLimit)
    }
    return PaginatedListState(
        items = visibleItems,
        hasMore = items.size > visibleItems.size,
    )
}
