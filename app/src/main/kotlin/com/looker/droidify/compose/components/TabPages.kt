package com.looker.droidify.compose.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.looker.droidify.compose.theme.EmphasizedDecelerate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * The pages of a row of tabs, side by side ([pager]): a swipe moves them with the finger, where the
 * screen lets it, and the page it settles on becomes the selected tab. A tab picked any other way (its
 * pill, a notification) switches immediately with a light fade-in ([alpha]) while the pill glides over ([position]).
 */
@Stable
class TabPages internal constructor(
    val pager: PagerState,
    private val fade: Animatable<Float, *>,
    private val pill: Animatable<Float, *>,
) {
    internal var pillGliding by mutableStateOf(false)

    /** How opaque the pages are, for a layer over them: read it only while drawing. */
    val alpha: Float get() = fade.value

    /** Where the pages stand, from 0 for the first, for the tab pills to trade colours as they move (see
     *  [AccentPillTab]): read it only while drawing, so a drag recolours the tabs without recomposing. */
    val position: Float
        get() = if (pillGliding) pill.value else pager.currentPage + pager.currentPageOffsetFraction

    /** Switches to [page], the pill gliding over to it in [scope] meanwhile. */
    internal suspend fun switchTo(page: Int, scope: CoroutineScope) {
        if (pager.currentPage == page) return
        pill.snapTo(pager.currentPage + pager.currentPageOffsetFraction)
        pillGliding = true
        scope.launch {
            try {
                pill.animateTo(page.toFloat(), tween(TAB_PILL_MS, easing = EmphasizedDecelerate))
            } finally {
                pillGliding = false
            }
        }
        pager.scrollToPage(page)
        fade.snapTo(0.85f)
    }

    internal suspend fun fadeIn() {
        fade.animateTo(1f, tween(TAB_FADE_IN_MS, easing = EmphasizedDecelerate))
    }
}

/**
 * [TabPages] of [pageCount] pages, on [selected]: picked by the caller, it switches to it, and
 * [onSettle] hears of each page a swipe settles on.
 */
@Composable
fun rememberTabPages(selected: Int, pageCount: Int, onSettle: (Int) -> Unit): TabPages {
    val pager = rememberPagerState(initialPage = selected) { pageCount }
    val pages = remember(pager) { TabPages(pager, Animatable(1f), Animatable(selected.toFloat())) }
    // Set while the pages go to a tab picked some other way, so that the page they settle on is not
    // taken for a choice of the user's.
    val steering = remember { mutableStateOf(false) }
    val settle by rememberUpdatedState(onSettle)
    LaunchedEffect(pages) {
        // The first page read is the one the pager started on, nobody's choice: taken for one, it put
        // the home back on Explore over the Updates tab the notification had just asked for.
        snapshotFlow { pager.settledPage }.drop(1).collect { page ->
            if (!steering.value) settle(page)
        }
    }
    LaunchedEffect(pages, selected) {
        steering.value = true
        try {
            pages.switchTo(selected, this)
        } finally {
            steering.value = false
        }
        // Also brings the pages back from a fade cut short by a tab picked again before it ended.
        pages.fadeIn()
    }
    return pages
}

private const val TAB_FADE_IN_MS = 100
private const val TAB_PILL_MS = 160
