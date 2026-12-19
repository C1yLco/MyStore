package com.looker.droidify.compose.appList

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.looker.droidify.R
import com.looker.droidify.data.model.AppMinimal
import com.looker.droidify.compose.components.shrinkToFit

/** The two kinds of installed source, kept as the filter's grouping. The concrete source name is
 *  carried beside the kind in [InstalledBadge] so each app shows where it actually came from. */
enum class InstalledSource { FDROID, EXTERNAL }

/** What is drawn on a tile: the category plus the concrete source name (an F-Droid repository, or a
 *  tracked GitHub/GitLab/Codeberg source). [name] is already a display string; pass null when the
 *  caller has no concrete source and only the category should be shown. */
data class InstalledSourceInfo(val kind: InstalledSource, val name: String? = null)

// Use the same package-to-key map as openInstalledApp, even for a catalogue tile.
internal fun Map<String, String>.sourceOf(pkg: String) =
    if (pkg in this) InstalledSource.EXTERNAL else InstalledSource.FDROID

internal class InstalledSources<T>(
    catalogue: List<T>,
    externalKeys: Map<String, String>,
    externalOnlyCount: Int,
    deviceCount: Int,
    selected: InstalledSource?,
    packageName: (T) -> String,
) {
    val all = catalogue.size + externalOnlyCount + deviceCount
    val fdroid = catalogue.count { externalKeys.sourceOf(packageName(it)) == InstalledSource.FDROID }
    val external = catalogue.size - fdroid + externalOnlyCount
    val visible = if (selected == null) catalogue else catalogue.filter {
        externalKeys.sourceOf(packageName(it)) == selected
    }
    val showExternal = selected != InstalledSource.FDROID
    val showDevice = selected == null
}

@Composable
internal fun rememberInstalledSources(
    catalogue: List<AppMinimal>,
    externalKeys: Map<String, String>,
    externalOnlyCount: Int,
    deviceCount: Int,
    selected: InstalledSource?,
) = remember(catalogue, externalKeys, externalOnlyCount, deviceCount, selected) {
    InstalledSources(catalogue, externalKeys, externalOnlyCount, deviceCount, selected) { it.packageName.name }
}

@Composable
private fun sourceLabel(source: InstalledSource?) = stringResource(
    when (source) {
        null -> R.string.installed_source_all
        InstalledSource.FDROID -> R.string.installed_source_fdroid
        InstalledSource.EXTERNAL -> R.string.installed_source_external
    },
)

@Composable
internal fun InstalledFilters(
    sources: InstalledSources<*>,
    selected: InstalledSource?,
    onSelect: (InstalledSource?) -> Unit,
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(null to sources.all, InstalledSource.FDROID to sources.fdroid, InstalledSource.EXTERNAL to sources.external)
            .forEach { (source, count) ->
                FilterChip(
                    selected = selected == source,
                    onClick = { onSelect(source) },
                    shape = CircleShape,
                    label = { Text("${sourceLabel(source)} $count", maxLines = 1) },
                )
            }
    }
}

@Composable
internal fun InstalledBadge(source: InstalledSourceInfo) {
    val colors = MaterialTheme.colorScheme
    val external = source.kind == InstalledSource.EXTERNAL
    val style = MaterialTheme.typography.labelSmall
    // Concrete source name when available; the group label is only a fallback for callers that have
    // no name to show. It never prefixes the name, so a long repository/source name fits the tile.
    val concrete = source.name?.trim().orEmpty()
    val text = concrete.ifEmpty {
        if (external) stringResource(R.string.installed_source_external_short) else sourceLabel(source.kind)
    }
    Text(
        text = text,
        style = style,
        maxLines = 1,
        autoSize = shrinkToFit(style.fontSize),
        overflow = TextOverflow.Ellipsis,
        color = if (external) colors.onTertiaryContainer else colors.onSecondaryContainer,
        modifier = Modifier
            .background(if (external) colors.tertiaryContainer else colors.secondaryContainer, CircleShape)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
