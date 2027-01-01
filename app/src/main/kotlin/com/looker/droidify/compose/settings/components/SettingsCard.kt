package com.looker.droidify.compose.settings.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import com.looker.droidify.compose.theme.LocalUiStyle
import com.looker.droidify.datastore.model.UiStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.looker.droidify.BuildConfig
import com.looker.droidify.compose.theme.LocalIsTelevision
import com.looker.droidify.compose.components.SectionCard
import androidx.compose.ui.unit.dp
import com.looker.droidify.R

/** The rows of one settings card, the key its lazy item takes given with one of them. */
class SettingsCardScope internal constructor() {
    internal var key: Any? = null
    internal val rows = mutableListOf<@Composable () -> Unit>()

    fun row(key: Any? = null, content: @Composable () -> Unit) {
        if (key != null) this.key = key
        rows += content
    }
}

/** A card of setting rows. */
fun LazyListScope.settingsCard(build: SettingsCardScope.() -> Unit) {
    val card = SettingsCardScope().apply(build)
    item(key = card.key) { SettingsCard(title = null, icon = null, rows = card.rows) }
}

/** [section]'s card, built only when it is the one [shown]: the settings show one section at a time,
 *  picked in a TV's sidebar or in a phone's list of sections. */
fun LazyListScope.settingsCard(
    section: SettingsSection,
    shown: SettingsSection?,
    build: SettingsCardScope.() -> Unit,
) {
    if (shown != section) return
    val card = SettingsCardScope().apply(build)
    item(key = card.key) { SettingsCard(title = section.title, icon = section.icon, rows = card.rows) }
}

/** On a television, a [SectionCard] named on a band in the accent across its top, with [icon]; on a touch
 *  screen a [SettingsGroupCard], the title bar naming the section. */
@Composable
private fun SettingsCard(
    @StringRes title: Int?,
    @DrawableRes icon: Int?,
    rows: List<@Composable () -> Unit>,
) {
    if (LocalIsTelevision.current) {
        SectionCard(title = title?.let { stringResource(it) }, icon = icon) { rows.forEach { it() } }
    } else {
        SettingsGroupCard {
            rows.forEachIndexed { index, row ->
                if (index > 0 && LocalUiStyle.current == UiStyle.IOS) {
                    HorizontalDivider(Modifier.padding(start = 52.dp, end = 12.dp), thickness = 0.5.dp)
                }
                row()
            }
        }
    }
}

/** How far a [SettingsGroupCard] keeps its rows in from its sides. */
internal val SettingsCardSidePadding = 8.dp

private val SettingsCardShape = RoundedCornerShape(28.dp)

/** What a [SettingsGroupCard] leaves above its first row and below its last. */
private val SettingsCardEndPadding = 16.dp

/** What a [SettingsGroupCard] leaves between two rows. */
private val SettingsCardRowGap = 12.dp

/**
 * A card of setting rows on a touch screen, drawn as AukDialer's: standing out from the page by its own
 * shade alone, with no edge, its rows a little apart.
 */
@Composable
internal fun SettingsGroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (LocalUiStyle.current == UiStyle.IOS) {
        Column(
            modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface),
            content = content,
        )
        return
    }
    if (LocalUiStyle.current != UiStyle.DEFAULT) {
        SectionCard(modifier = modifier, title = null, icon = null, content = content)
        return
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(SettingsCardRowGap),
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow, SettingsCardShape)
            .padding(horizontal = SettingsCardSidePadding, vertical = SettingsCardEndPadding),
        content = content,
    )
}

/**
 * The [index]th of [count] rows of a [SettingsGroupCard] that is a lazy list's items, one a row, for a card
 * too long to be built whole at once: its own slice of the card, the slices looking like the one card.
 */
@Composable
internal fun SettingsGroupCardRow(index: Int, count: Int, content: @Composable () -> Unit) {
    val first = index == 0
    val last = index == count - 1
    val square = CornerSize(0)
    Box(
        Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surfaceContainerLow,
                SettingsCardShape.copy(
                    topStart = if (first) SettingsCardShape.topStart else square,
                    topEnd = if (first) SettingsCardShape.topEnd else square,
                    bottomStart = if (last) SettingsCardShape.bottomStart else square,
                    bottomEnd = if (last) SettingsCardShape.bottomEnd else square,
                ),
            )
            .padding(
                start = SettingsCardSidePadding,
                end = SettingsCardSidePadding,
                top = if (first) SettingsCardEndPadding else 0.dp,
                bottom = if (last) SettingsCardEndPadding else SettingsCardRowGap,
            ),
    ) {
        content()
    }
}

/** The sections of the settings, in the order the page runs through them, by name, icon and a line on
 *  what each holds. */
enum class SettingsSection(
    @param:StringRes val title: Int,
    @param:DrawableRes val icon: Int,
    @param:StringRes val summary: Int,
) {
    PERSONALIZATION(R.string.prefs_personalization, R.drawable.ic_tabler_palette, R.string.settings_personalization_summary),
    UPDATES(R.string.updates, R.drawable.ic_home_tab_updates, R.string.settings_updates_summary),
    SYNC(R.string.sync_repositories, R.drawable.ic_tabler_refresh, R.string.settings_sync_summary),
    INSTALL(R.string.install_types, R.drawable.ic_apk_install, R.string.settings_install_summary),
    PROXY(R.string.proxy, R.drawable.ic_public, R.string.settings_proxy_summary),
    EXTERNAL_SOURCES(R.string.external_sources_title, R.drawable.ic_home_tab_external, R.string.settings_external_sources_summary),
    TRANSLATION(R.string.translation_section, R.drawable.ic_language, R.string.settings_translation_summary),
    DEBUG(R.string.debug_section, R.drawable.ic_bug_report, R.string.settings_debug_summary),
    IMPORT_EXPORT(R.string.import_export, R.drawable.ic_save, R.string.settings_import_export_summary),
    CUSTOM_BUTTONS(R.string.custom_buttons_section, R.drawable.ic_tabler_link, R.string.settings_custom_buttons_summary),
    AUTHOR(R.string.author, R.drawable.ic_person, R.string.settings_author_summary),
    CREDITS(R.string.special_credits, R.drawable.ic_github, R.string.settings_credits_summary),
}

/** The sections offered: Debug only in a build that has it. */
val shownSettingsSections: List<SettingsSection> =
    SettingsSection.entries.filter { it != SettingsSection.DEBUG || BuildConfig.TRACES }

/** How a phone's settings page groups its sections, one card each. */
private val SettingsIndexGroups = listOf(
    R.string.store_management to listOf(SettingsSection.UPDATES, SettingsSection.SYNC, SettingsSection.INSTALL),
    R.string.store_network to listOf(SettingsSection.EXTERNAL_SOURCES, SettingsSection.PROXY),
    R.string.store_interface to listOf(SettingsSection.PERSONALIZATION, SettingsSection.TRANSLATION, SettingsSection.CUSTOM_BUTTONS),
    R.string.store_data to listOf(SettingsSection.IMPORT_EXPORT, SettingsSection.DEBUG, SettingsSection.AUTHOR, SettingsSection.CREDITS),
)

private val SettingsSection.tint: Color get() = when (this) {
    SettingsSection.UPDATES, SettingsSection.PROXY -> Color(0xFF1674DD)
    SettingsSection.SYNC -> Color(0xFF138454)
    SettingsSection.INSTALL -> Color(0xFFE27A0C)
    SettingsSection.EXTERNAL_SOURCES -> Color(0xFF383841)
    SettingsSection.PERSONALIZATION -> Color(0xFF8056DB)
    SettingsSection.TRANSLATION -> Color(0xFF008990)
    SettingsSection.CUSTOM_BUTTONS -> Color(0xFFDD405E)
    else -> Color(0xFF697482)
}

fun LazyListScope.settingsIndex(
    value: @Composable (SettingsSection) -> String?,
    onOpen: (SettingsSection) -> Unit,
) {
    SettingsIndexGroups.forEachIndexed { index, (heading, group) ->
        item(key = "index-$index") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(heading), Modifier.padding(start = 14.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SettingsGroupCard {
                    group.filter { it in shownSettingsSections }.forEachIndexed { position, section ->
                        if (position > 0) HorizontalDivider(Modifier.padding(start = 58.dp), thickness = 0.5.dp)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth().clickable { onOpen(section) }
                                .heightIn(min = 54.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Icon(painterResource(section.icon), null,
                                Modifier.size(30.dp).background(section.tint, RoundedCornerShape(8.dp)).padding(5.dp),
                                tint = Color.White)
                            Text(stringResource(section.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            value(section)?.let { status ->
                                Text(status, Modifier.widthIn(max = 120.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
