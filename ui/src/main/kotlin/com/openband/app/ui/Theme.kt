package com.openband.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** The flat colour fields, one for each subject, the same in light and dark. Everything else is black on white with hard edges. */
internal object Field {
    val heart = Color(0xFFFF5A36)
    val heartDeep = Color(0xFFC93213)
    val night = Color(0xFF1B1BB8)
    val nightPanel = Color(0xFF1B1BB8)
    val nightRule = Color(0xFF6A6AE8)
    val nightInk = Color.White
    val asleep = Color(0xFFB9BDFF)
    val awake = Color(0xFFFF9D86)
    val effort = Color(0xFFFFC400)
    val effortDeep = Color(0xFFD99A00)
    val trend = Color(0xFF8CCBFF)
    val trendRule = Color(0xFF3F84BB)
    val ink = Color(0xFF0A0A0A)
    val trendInk = ink
    val talk = heart
    val talkInk = ink
}

/** Everything outside the colour fields. */
internal data class Palette(
    val surface: Color,
    val ink: Color,
    val muted: Color,
    /** Set apart by its edge, not by a tint. */
    val panel: Color,
    val rule: Color,
    /** Strong buttons and their label. */
    val strong: Color,
    val onStrong: Color,
)

private val Light = Palette(
    surface = Color.White,
    ink = Field.ink,
    muted = Color(0xFF555555),
    panel = Color.White,
    rule = Color(0xFFC4C4C4),
    strong = Field.ink,
    onStrong = Color.White,
)

private val Dark = Palette(
    surface = Field.ink,
    ink = Color(0xFFF5F5F5),
    muted = Color(0xFFB0B0B0),
    panel = Field.ink,
    rule = Color(0xFF4A4A4A),
    strong = Color(0xFFF5F5F5),
    onStrong = Field.ink,
)

internal val LocalPalette = staticCompositionLocalOf { Light }

@OptIn(ExperimentalTextApi::class)
private fun family(res: Int, vararg weights: Int) = FontFamily(
    weights.map { Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)

private val wide = family(R.font.archivo_wide, 700, 800)
private val plain = family(R.font.archivo, 400, 500, 600, 700)

internal object Type {
    private fun title(size: Int, line: Int, weight: Int = 700) =
        TextStyle(fontFamily = wide, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.02).em)

    val live = title(128, 128, 800)
    val hero = title(56, 58, 800)
    val headline = title(31, 34, 800)
    val section = title(20, 25)
    val card = title(18, 23)
    val number = title(23, 28, 800)
    val level = title(22, 27)

    val body = TextStyle(fontFamily = plain, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp)
    val lead = body.copy(fontSize = 17.sp, lineHeight = 24.sp)
    val strong = body.copy(fontWeight = FontWeight.SemiBold)
    val small = body.copy(fontSize = 14.sp, lineHeight = 19.sp)
}

/** Sheets, dialogs, menus and text fields have hard corners too. */
private val square = RoundedCornerShape(0.dp).let { Shapes(it, it, it, it, it) }

@Composable
internal fun BandTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) Dark else Light
    // Material supplies ripples, text fields and dialogs.
    val scheme = if (dark) {
        darkColorScheme(primary = Field.heart, onPrimary = Field.ink, surface = palette.surface, onSurface = palette.ink, background = palette.surface)
    } else {
        lightColorScheme(primary = Field.ink, surface = palette.surface, onSurface = palette.ink, background = palette.surface)
    }
    MaterialTheme(colorScheme = scheme, shapes = square) {
        CompositionLocalProvider(
            LocalPalette provides palette,
            LocalContentColor provides palette.ink,
            LocalTextStyle provides Type.body,
            content = content,
        )
    }
}
