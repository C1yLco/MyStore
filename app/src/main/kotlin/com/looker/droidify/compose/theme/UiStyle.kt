package com.looker.droidify.compose.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.looker.droidify.datastore.DEFAULT_THEME_COLOR
import com.looker.droidify.datastore.model.UiStyle

val LocalUiStyle = staticCompositionLocalOf { UiStyle.DEFAULT }

internal fun UiStyle.seed(dark: Boolean): Int = when (this) {
    UiStyle.DEFAULT -> DEFAULT_THEME_COLOR.toLong()
    UiStyle.IOS -> if (dark) 0xFF64AEFF else 0xFF0066D6
    UiStyle.HYPER_OS -> if (dark) 0xFF96B5FF else 0xFF325DCF
    UiStyle.COLOR_OS -> if (dark) 0xFF60D8B9 else 0xFF00715D
    UiStyle.LIQUID_GLASS -> if (dark) 0xFFB6BFFF else 0xFF4657B6
}.toInt()

internal fun UiStyle.shapes(base: Shapes): Shapes {
    val radius = when (this) {
        UiStyle.DEFAULT -> return base
        UiStyle.IOS -> 14
        UiStyle.HYPER_OS -> 30
        UiStyle.COLOR_OS -> 22
        UiStyle.LIQUID_GLASS -> 26
    }
    return base.copy(
        medium = RoundedCornerShape((radius * 0.7f).dp),
        large = RoundedCornerShape(radius.dp),
        extraLarge = RoundedCornerShape((radius + 6).dp),
    )
}

internal fun ColorScheme.styled(style: UiStyle, dark: Boolean, amoled: Boolean): ColorScheme {
    if (style == UiStyle.DEFAULT) return this
    val page = when {
        dark && (amoled || style == UiStyle.IOS) -> Color.Black
        style == UiStyle.COLOR_OS -> if (dark) Color(0xFF101817) else Color(0xFFEDF5F3)
        style == UiStyle.LIQUID_GLASS -> if (dark) Color(0xFF10142A) else Color(0xFFE7EDFF)
        dark -> Color(0xFF101012)
        else -> Color(0xFFF2F2F7)
    }
    val card = if (dark) Color(0xFF1C1C1E) else Color.White
    val tint = when (style) {
        UiStyle.COLOR_OS -> 0.09f
        UiStyle.LIQUID_GLASS -> 0.13f
        else -> 0.03f
    }
    return copy(
        background = page,
        surface = card,
        surfaceContainerLow = lerp(card, primary, tint / 2),
        surfaceContainer = lerp(card, primary, tint),
        surfaceContainerHigh = lerp(card, primary, tint + 0.05f),
        surfaceContainerHighest = lerp(card, primary, tint + 0.1f),
    )
}

internal fun ColorScheme.withButtonContrast(): ColorScheme {
    val foreground = if (contrast(primary, Color.Black) > contrast(primary, Color.White)) Color.Black else Color.White
    return if (foreground == onPrimary) this else copy(onPrimary = foreground)
}

@Composable
fun actionShape(): Shape = when (LocalUiStyle.current) {
    UiStyle.DEFAULT, UiStyle.COLOR_OS -> ButtonDefaults.shape
    UiStyle.IOS -> RoundedCornerShape(50)
    UiStyle.HYPER_OS -> MaterialTheme.shapes.medium
    UiStyle.LIQUID_GLASS -> MaterialTheme.shapes.large
}

// Static brushes shared across redraws. No backdrop capture, blur pass or animation clock.
@Composable
fun stylePanel(shape: Shape, overlay: Boolean = false): Modifier {
    val colors = MaterialTheme.colorScheme
    val style = LocalUiStyle.current
    return remember(style, colors, shape, overlay) {
        val surface = colors.surface
        when (style) {
            UiStyle.DEFAULT -> Modifier
            UiStyle.IOS -> Modifier.background(surface, shape)
                .border(0.5.dp, colors.onSurface.copy(alpha = 0.12f), shape)
            UiStyle.HYPER_OS -> Modifier.background(surface, shape)
            UiStyle.COLOR_OS -> Modifier.background(
                Brush.linearGradient(listOf(surface, colors.surfaceContainerLow)), shape,
            ).border(0.5.dp, colors.primary.copy(alpha = 0.12f), shape)
            UiStyle.LIQUID_GLASS -> {
                val fill = Brush.verticalGradient(
                    listOf(
                        surface.copy(alpha = 0.94f),
                        colors.surfaceContainer.copy(alpha = if (overlay) 0.94f else 0.76f),
                    ),
                )
                val shine = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.78f),
                    0.25f to Color.White.copy(alpha = 0.16f),
                    1f to colors.primary.copy(alpha = 0.16f),
                )
                Modifier.background(fill, shape).border(0.75.dp, shine, shape)
            }
        }
    }
}
