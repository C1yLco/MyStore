package com.looker.droidify.compose.externalApps

// Leave room for the action and divider within Compose's packed height constraints on wide displays.
internal const val CHANGELOG_WINDOW_PX = 60_000

internal fun changelogWindowCount(heightPx: Int): Int =
    1 + (heightPx - 1).coerceAtLeast(0) / CHANGELOG_WINDOW_PX
