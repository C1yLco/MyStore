package com.looker.droidify.compose.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.looker.droidify.R

/**
 * UI state of a "Translate" toggle. Shared by the catalogue app detail (summary + description) and the
 * external app detail (the project README, carried in [Translated.description] with an empty summary).
 */
sealed interface DescriptionTranslation {
    /** Showing the original text. */
    data object Original : DescriptionTranslation

    /** Translation in progress (covers the first-use offline model download too). */
    data object Loading : DescriptionTranslation

    /** Showing the translated summary + description, plus the what's-new text when there is one. */
    data class Translated(
        val summary: String,
        val description: String,
        val whatsNew: String = "",
    ) : DescriptionTranslation

    /** The translation couldn't be produced (offline, bad config, unsupported language…). */
    data object Failed : DescriptionTranslation
}

/** The translated summary while there is one, else [original]. */
fun DescriptionTranslation.summaryOr(original: String): String =
    (this as? DescriptionTranslation.Translated)?.summary?.takeIf { it.isNotBlank() } ?: original

/** Keep one focusable button across all states, including while a TV user waits for translation. */
@Composable
fun TranslateAction(
    translation: DescriptionTranslation,
    onTranslate: () -> Unit,
    onShowOriginal: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = LocalConfiguration.current.run { screenWidthDp / fontScale < 600 },
) {
    val loading = translation == DescriptionTranslation.Loading
    val translated = translation is DescriptionTranslation.Translated
    val failed = translation == DescriptionTranslation.Failed
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when {
        failed -> colors.errorContainer to colors.onErrorContainer
        translated -> colors.tertiaryContainer to colors.onTertiaryContainer
        else -> colors.primaryContainer to colors.onPrimaryContainer
    }
    val label = stringResource(when {
        loading -> R.string.translating
        translated -> R.string.show_original
        failed -> R.string.retry_translation
        else -> R.string.translate
    })
    FilledTonalButton(
        onClick = {
            when {
                loading -> Unit
                translated -> onShowOriginal()
                else -> onTranslate()
            }
        },
        modifier = (if (compact) modifier.width(48.dp) else modifier).tvFocusScale(),
        shape = CircleShape,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = background, contentColor = foreground),
        border = BorderStroke(1.dp, foreground.copy(alpha = 0.16f)),
        contentPadding = PaddingValues(horizontal = if (compact) 0.dp else 16.dp, vertical = 8.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp).then(
                    if (compact) Modifier.semantics { contentDescription = label } else Modifier,
                ),
                color = LocalContentColor.current,
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                imageVector = when {
                    failed -> Icons.Filled.Refresh
                    translated -> Icons.Filled.Restore
                    else -> Icons.Filled.Translate
                },
                contentDescription = if (compact) label else null,
                modifier = Modifier.size(20.dp),
            )
        }
        if (!compact) {
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}
