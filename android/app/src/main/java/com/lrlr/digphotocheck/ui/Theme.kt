package com.lrlr.digphotocheck.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Field-instrument look: one fixed, high-contrast palette (does not follow the wallpaper), graphite and paper with a
 * single safety-orange accent, readable in sunlight. Numbers (shot numbers, bearings, times) use tabular mono.
 */
object Field {
    val Ink = Color(0xFF15171A)
    val Graphite = Color(0xFF23272D)
    val Steel = Color(0xFF5B636E)
    val Line = Color(0xFFCDD1D6)
    val Paper = Color(0xFFF3F4F2)
    val Card = Color(0xFFFFFFFF)
    val Orange = Color(0xFFE2580B)
    val OkFg = Color(0xFF1C6B34); val OkBg = Color(0xFFE2F0E5)
    val WarnFg = Color(0xFFA4231A); val WarnBg = Color(0xFFFBE4E1)
    val UnkFg = Color(0xFF4F4A62); val UnkBg = Color(0xFFE9E7F0)
}

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, letterSpacing = 0.sp)

private val scheme = lightColorScheme(
    primary = Field.Orange, onPrimary = Color.White, primaryContainer = Color(0xFFFFE0CC), onPrimaryContainer = Color(0xFF4A1A00),
    secondary = Field.Graphite, onSecondary = Color.White, secondaryContainer = Color(0xFF3A4048), onSecondaryContainer = Color.White,
    tertiary = Field.Steel, tertiaryContainer = Field.UnkBg, onTertiaryContainer = Field.UnkFg,
    error = Field.WarnFg, errorContainer = Field.WarnBg, onErrorContainer = Field.WarnFg,
    background = Field.Paper, onBackground = Field.Ink, surface = Field.Paper, onSurface = Field.Ink,
    surfaceVariant = Color(0xFFE6E8EA), onSurfaceVariant = Field.Steel, outline = Field.Line, outlineVariant = Field.Line,
    surfaceContainer = Color(0xFFE9EBEC), surfaceContainerLow = Field.Card, surfaceContainerHigh = Color(0xFFE3E5E7),
)

private val base = Typography()
private val type = Typography(
    headlineSmall = base.headlineSmall.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(fontSize = 15.sp), bodyMedium = base.bodyMedium.copy(fontSize = 14.sp),
    bodySmall = base.bodySmall.copy(fontSize = 12.sp),
    labelLarge = base.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = base.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), labelSmall = base.labelSmall.copy(fontSize = 11.sp),
)

private val shapes = androidx.compose.material3.Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(2.dp), small = androidx.compose.foundation.shape.RoundedCornerShape(3.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(4.dp), large = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(8.dp))

@Composable
fun InSituTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = type, shapes = shapes, content = content)
