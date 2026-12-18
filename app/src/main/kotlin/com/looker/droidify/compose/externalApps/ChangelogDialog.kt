package com.looker.droidify.compose.externalApps

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.looker.droidify.R
import com.looker.droidify.compose.components.AccentNavigationBarOverlay
import com.looker.droidify.compose.components.BackButton
import com.looker.droidify.compose.components.DescriptionTranslation
import com.looker.droidify.compose.components.DialogSystemBarIcons
import com.looker.droidify.compose.components.FullScreenDialogProperties
import com.looker.droidify.compose.components.LoadingSpinner
import com.looker.droidify.compose.components.ScrollToTopFab
import com.looker.droidify.compose.components.TranslateAction
import com.looker.droidify.compose.components.aroundScroll
import com.looker.droidify.compose.components.tvDpadDownTo
import com.looker.droidify.compose.theme.AccentBarHeight
import com.looker.droidify.compose.theme.LocalIsTelevision
import com.looker.droidify.compose.theme.accentTopAppBarColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The project's changelog, rendered in its own full-screen in-app page — exactly like the README, so
 * checking what's new in a release doesn't send the user out to the browser. Shows [page], with a
 * "Translate" action when [translationEnabled]. [fallbackUrl], when set, is offered in the browser if the
 * changelog can't be read here.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChangelogDialog(
    page: ChangelogPage,
    translationEnabled: Boolean,
    baseUrl: String,
    javaScriptEnabled: Boolean,
    // The project's own page, opened if the WebView's renderer process dies mid-render (see
    // ReadmeWebView's onRenderProcessGone) so there's still a way to read the changelog.
    webUrl: String,
    onDismiss: () -> Unit,
    fallbackUrl: String? = null,
) {
    val entries by page.entries.collectAsStateWithLifecycle()
    val versions = entries.orEmpty()
    Dialog(onDismissRequest = onDismiss, properties = FullScreenDialogProperties) {
        DialogSystemBarIcons()
        val isTelevision = LocalIsTelevision.current
        // Android TV: this dialog opens its own window with nothing else focused. The WebView content is
        // deliberately non-focusable (see ReadmeWebView), so without this the D-pad would have nowhere to
        // land at all once loaded — a remote press then times out input dispatch and kills the app. Lands
        // on the back button while loading, then on the content once it's up so "down"/"up" pages through
        // it. No effect on touch.
        val backFocusRequester = remember { FocusRequester() }
        val contentFocusRequester = remember { FocusRequester() }
        val scrollState = rememberLazyListState()
        val heights = remember(versions) { mutableStateMapOf<ChangelogPage.Entry, Int>() }
        val scope = rememberCoroutineScope()
        val uriHandler = LocalUriHandler.current
        // True once the WebView's own renderer process has died (see ReadmeWebView's onRendererGone) —
        // shows a link to read the changelog on its own host instead of a permanently blank dialog.
        var rendererGone by remember { mutableStateOf(false) }
        if (isTelevision) {
            LaunchedEffect(versions) {
                val primary = if (versions.isNotEmpty()) contentFocusRequester else backFocusRequester
                repeat(20) {
                    if (runCatching { primary.requestFocus() }.isSuccess) return@LaunchedEffect
                    delay(50)
                }
            }
        }
        Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize()) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            colors = accentTopAppBarColors(),
                            expandedHeight = AccentBarHeight,
                            modifier = if (isTelevision) {
                                Modifier.tvDpadDownTo(contentFocusRequester, debugLabel = "changelog-topappbar")
                            } else {
                                Modifier
                            },
                            title = { Text(stringResource(R.string.changelog)) },
                            navigationIcon = {
                                BackButton(
                                    onDismiss,
                                    modifier = if (isTelevision) {
                                        Modifier.focusRequester(backFocusRequester)
                                    } else {
                                        Modifier
                                    },
                                )
                            },
                        )
                    },
                    floatingActionButton = { ScrollToTopFab(scrollState) },
                ) { contentPadding ->
                    when {
                        versions.isNotEmpty() && !rendererGone -> LazyColumn(
                            state = scrollState,
                            // Stretch overscroll can crash RenderThread with hardware WebViews.
                            overscrollEffect = null,
                            modifier = Modifier.padding(contentPadding.aroundScroll()).fillMaxSize(),
                            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                        ) {
                            versions.forEachIndexed { version, entry ->
                                // Pin the touch action. TV keeps the action and paging handler on
                                // the same focus node so scrolling never hands focus to a header.
                                if (translationEnabled && !isTelevision) {
                                    stickyHeader(key = "translate-$version") {
                                        Surface(Modifier.fillMaxWidth()) {
                                            Box(contentAlignment = Alignment.CenterEnd) {
                                                EntryTranslateAction(entry)
                                            }
                                        }
                                    }
                                }
                                val heightPx = heights[entry] ?: 0
                                val windows = changelogWindowCount(heightPx)
                                items(windows, key = { "version-$version-window-$it" }) { window ->
                                    val top = window * CHANGELOG_WINDOW_PX
                                    val translation by entry.translation.state.collectAsStateWithLifecycle()
                                    val html = (translation as? DescriptionTranslation.Translated)?.description ?: entry.html
                                    val density = LocalDensity.current
                                    val focus = if (isTelevision) {
                                        // Page through long notes before handing focus to the next action.
                                        Modifier.focusRequester(contentFocusRequester).onPreviewKeyEvent { event ->
                                            val layout = scrollState.layoutInfo
                                            val item = layout.visibleItemsInfo.firstOrNull { it.key == "version-$version-window-$window" }
                                            val step = layout.viewportSize.height * 0.85f
                                            if (event.type != KeyEventType.KeyDown || item == null) {
                                                false
                                            } else if (event.key == Key.DirectionDown &&
                                                item.offset + item.size > layout.viewportEndOffset
                                            ) {
                                                scope.launch { scrollState.animateScrollBy(step) }
                                                true
                                            } else if (event.key == Key.DirectionUp && item.offset < 0) {
                                                scope.launch { scrollState.animateScrollBy(-step) }
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                    } else Modifier
                                    Column(Modifier.fillMaxWidth()) {
                                        if (window == 0 && version > 0) HorizontalDivider()
                                        if (translationEnabled && isTelevision) {
                                            EntryTranslateAction(entry, focus.align(Alignment.End))
                                        } else if (isTelevision) {
                                            Spacer(focus.fillMaxWidth().height(1.dp).focusable())
                                        }
                                        ReadmeWebView(
                                            html = html,
                                            baseUrl = baseUrl,
                                            javaScriptEnabled = javaScriptEnabled,
                                            sliceTopPx = top,
                                            onContentHeight = { heights[entry] = it },
                                            scrollState = scrollState,
                                            onRendererGone = { rendererGone = true },
                                            modifier = Modifier.fillMaxWidth().height(
                                                if (heightPx > 0) with(density) {
                                                    (heightPx - top).coerceIn(1, CHANGELOG_WINDOW_PX).toDp()
                                                } else 600.dp,
                                            ),
                                        )
                                    }
                                }
                            }
                        }

                        rendererGone -> Column(
                            modifier = Modifier
                                .padding(contentPadding)
                                .fillMaxSize()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = stringResource(R.string.readme_render_failed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { runCatching { uriHandler.openUri(webUrl) } }) {
                                Text(stringResource(R.string.source_code))
                            }
                        }

                        entries != null -> Column(
                            modifier = Modifier
                                .padding(contentPadding)
                                .fillMaxSize()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.external_no_changelog),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            fallbackUrl?.takeUnless { isTelevision }?.let { url ->
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = { runCatching { uriHandler.openUri(url) } }) {
                                    Text(stringResource(R.string.open_in_browser))
                                }
                            }
                        }

                        else -> Box(
                            modifier = Modifier.padding(contentPadding).fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            LoadingSpinner(modifier = Modifier.size(36.dp))
                        }
                    }
                }
                AccentNavigationBarOverlay(modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun EntryTranslateAction(entry: ChangelogPage.Entry, modifier: Modifier = Modifier) {
    val translation by entry.translation.state.collectAsStateWithLifecycle()
    TranslateAction(
        translation = translation,
        onTranslate = { entry.translation.translate(entry.html) },
        onShowOriginal = entry.translation::showOriginal,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        compact = false,
    )
}
