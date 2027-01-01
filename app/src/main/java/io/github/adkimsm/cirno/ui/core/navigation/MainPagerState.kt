package io.github.adkimsm.cirno.ui.core.navigation

import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.math.abs

val LocalIsWideScreen = staticCompositionLocalOf { false }
val LocalMainPagerState = staticCompositionLocalOf<MainPagerState> {
    error("LocalMainPagerState not provided")
}

@Stable
class MainPagerState(
    val pagerState: PagerState,
    private val coroutineScope: CoroutineScope,
    private val useCustomPixelScroll: Boolean = false,
) {
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set

    var isNavigating by mutableStateOf(false)
        private set

    private var navJob: Job? = null

    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return

        navJob?.cancel()
        selectedPage = targetIndex
        isNavigating = true

        navJob = coroutineScope.launch {
            val myJob = coroutineContext.job
            try {
                if (useCustomPixelScroll) {
                    pagerState.scroll(MutatePriority.UserInput) {
                        val distance = abs(targetIndex - pagerState.currentPage).coerceAtLeast(2)
                        val duration = 100 * distance + 100
                        val layoutInfo = pagerState.layoutInfo
                        val pageSize = layoutInfo.pageSize + layoutInfo.pageSpacing
                        val currentDistanceInPages =
                            targetIndex - pagerState.currentPage - pagerState.currentPageOffsetFraction
                        val scrollPixels = currentDistanceInPages * pageSize

                        var previousValue = 0f
                        animate(
                            initialValue = 0f,
                            targetValue = scrollPixels,
                            animationSpec = tween(easing = EaseInOut, durationMillis = duration),
                        ) { currentValue, _ ->
                            previousValue += scrollBy(currentValue - previousValue)
                        }
                    }
                    if (pagerState.currentPage != targetIndex) {
                        pagerState.scrollToPage(targetIndex)
                    }
                } else {
                    pagerState.animateScrollToPage(targetIndex)
                }
            } finally {
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) {
                        selectedPage = pagerState.currentPage
                    }
                }
            }
        }
    }

    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) {
            selectedPage = pagerState.currentPage
        }
    }

    fun isPageVisible(page: Int): Boolean =
        !isNavigating && pagerState.settledPage == page
}

@Composable
fun rememberMainPagerState(
    pagerState: PagerState,
    useCustomPixelScroll: Boolean = false,
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
): MainPagerState = remember(pagerState, useCustomPixelScroll, coroutineScope) {
    MainPagerState(pagerState, coroutineScope, useCustomPixelScroll)
}
