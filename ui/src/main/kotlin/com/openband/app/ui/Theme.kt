package com.openband.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.sp

/** The flat colour fields. Each subject keeps its colour in light and dark. */
internal object Field {
    val heart = Color(0xFFFF7A5C)
    val heartDeep = Color(0xFFD94A35)
    val night = Color(0xFF23265E)
    val nightPanel = Color(0xFF353A80)
    val nightRule = Color(0xFF454A92)
    val nightInk = Color(0xFFF3F1FF)
    val asleep = Color(0xFFB4B8F5)
    val awake = Color(0xFFFF9D86)
    val effort = Color(0xFFFFC043)
    val effortDeep = Color(0xFFE39C12)
    val trend = Color(0xFFA9D4F5)
    val trendRule = Color(0xFF5E97C2)
    val trendInk = Color(0xFF0E2233)
    val talk = Color(0xFFB4E3C5)
    val talkInk = Color(0xFF0F2E1D)
    val ink = Color(0xFF2B0E12)
}

/** Everything outside the colour fields. */
internal data class Palette(
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val panel: Color,
    val dock: Color,
    val rule: Color,
    /** Strong buttons and their label. */
    val strong: Color,
    val onStrong: Color,
)

private val Light = Palette(
    surface = Color.White,
    ink = Field.ink,
    muted = Color(0xFF6B4A4E),
    panel = Color(0xFFF6EFF0),
    dock = Color.White,
    rule = Color(0xFFEADFE0),
    strong = Field.ink,
    onStrong = Color.White,
)

private val Dark = Palette(
    surface = Color(0xFF1C1214),
    ink = Color(0xFFFBF1F1),
    muted = Color(0xFFC9B0B3),
    panel = Color(0xFF2D1F22),
    dock = Color(0xFF36272A),
    rule = Color(0xFF423033),
    strong = Color(0xFFFBF1F1),
    onStrong = Field.ink,
)

internal val LocalPalette = staticCompositionLocalOf { Light }

@OptIn(ExperimentalTextApi::class)
private fun family(res: Int, vararg weights: Int) = FontFamily(
    weights.map { Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)

private val gabarito = family(R.font.gabarito, 600, 700)
private val figtree = family(R.font.figtree, 400, 500, 600, 700)

internal object Type {
    private fun title(size: Int, line: Int, weight: Int = 600) =
        TextStyle(fontFamily = gabarito, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp)

    val live = title(148, 148, 700)
    val hero = title(64, 66)
    val headline = title(33, 36)
    val section = title(22, 27)
    val card = title(20, 25)
    val number = title(27, 33)
    val level = title(24, 28)

    val body = TextStyle(fontFamily = figtree, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp)
    val lead = body.copy(fontSize = 17.sp, lineHeight = 24.sp)
    val strong = body.copy(fontWeight = FontWeight.SemiBold)
    val small = body.copy(fontSize = 14.sp, lineHeight = 19.sp)
}

@Composable
internal fun BandTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) Dark else Light
    // Material supplies ripples, text fields and dialogs.
    val scheme = if (dark) {
        darkColorScheme(primary = Field.heart, onPrimary = Field.ink, surface = palette.surface, onSurface = palette.ink, background = palette.surface)
    } else {
        lightColorScheme(primary = Field.ink, surface = palette.surface, onSurface = palette.ink, background = palette.surface)
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalPalette provides palette,
            LocalContentColor provides palette.ink,
            LocalTextStyle provides Type.body,
            content = content,
        )
    }
}
