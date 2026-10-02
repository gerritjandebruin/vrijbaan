package nl.vrijbaan.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Kleuren met een betekenis in het verkeer. Bewust los van het
 * Material-schema: rood betekent hier altijd file of dicht, nooit "accent".
 */
@Immutable
data class TrafficColors(
    val jam: Color,
    val slow: Color,
    val free: Color,
    val noData: Color,
    val board: Color,
    val boardEdge: Color,
    val rail: Color,
)

private val DarkTraffic = TrafficColors(
    jam = Color(0xFFFF5A52),
    slow = Color(0xFFFFB020),
    free = Color(0xFF3DD68C),
    noData = Color(0xFF3A414D),
    board = Color(0xFF0A0C0F),
    boardEdge = Color(0xFF2E343E),
    rail = Color(0xFF2A303A),
)

private val LightTraffic = TrafficColors(
    jam = Color(0xFFE5322B),
    slow = Color(0xFFF29D00),
    free = Color(0xFF1FA463),
    noData = Color(0xFFD5D9E0),
    board = Color(0xFF15181D),
    boardEdge = Color(0xFF15181D),
    rail = Color(0xFFDDE1E7),
)

val LocalTrafficColors = staticCompositionLocalOf { DarkTraffic }

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFFFC233),
    onPrimary = Color(0xFF241A00),
    primaryContainer = Color(0xFF3A2F10),
    onPrimaryContainer = Color(0xFFFFE08A),
    secondaryContainer = Color(0xFF2A303A),
    onSecondaryContainer = Color(0xFFE6E9EE),
    background = Color(0xFF0E1116),
    onBackground = Color(0xFFE9ECF1),
    surface = Color(0xFF0E1116),
    onSurface = Color(0xFFE9ECF1),
    surfaceVariant = Color(0xFF1A1F27),
    onSurfaceVariant = Color(0xFF9AA4B2),
    surfaceContainer = Color(0xFF161A21),
    surfaceContainerHigh = Color(0xFF1C2129),
    surfaceContainerHighest = Color(0xFF232933),
    outline = Color(0xFF3A414D),
    outlineVariant = Color(0xFF262C35),
    error = Color(0xFFFF5A52),
    errorContainer = Color(0xFF3B1715),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF9A6B00),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE7A8),
    onPrimaryContainer = Color(0xFF2E2100),
    secondaryContainer = Color(0xFFE4E8EE),
    onSecondaryContainer = Color(0xFF1A1F27),
    background = Color(0xFFF3F4F7),
    onBackground = Color(0xFF14171C),
    surface = Color(0xFFF3F4F7),
    onSurface = Color(0xFF14171C),
    surfaceVariant = Color(0xFFE6E9EE),
    onSurfaceVariant = Color(0xFF5B6472),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFEDEFF3),
    outline = Color(0xFFC3C9D2),
    outlineVariant = Color(0xFFE1E5EA),
    error = Color(0xFFD32F2F),
    errorContainer = Color(0xFFFFE3E0),
    onErrorContainer = Color(0xFF410002),
)

/**
 * Typografie voor een blik van een seconde: grote, zware cijfers voor
 * afstanden en snelheden, rustige tekst eromheen.
 */
private val VrijbaanTypography = Typography().let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Grote cijfers (afstand, snelheid) met vaste breedte, zodat ze niet verspringen. */
val NumberStyle = TextStyle(
    fontWeight = FontWeight.Black,
    fontFeatureSettings = "tnum",
    letterSpacing = (-0.5).sp,
)

object VrijbaanTheme {
    val traffic: TrafficColors
        @Composable get() = LocalTrafficColors.current
}

@Composable
fun VrijbaanTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(
        LocalTrafficColors provides if (darkTheme) DarkTraffic else LightTraffic,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = VrijbaanTypography,
            content = content,
        )
    }
}

/** Kleur bij een gemeten snelheid: rood file, oranje langzaam, groen door. */
@Composable
fun speedColor(speed: Double?): Color {
    val traffic = VrijbaanTheme.traffic
    return when {
        speed == null -> traffic.noData
        speed < 50 -> traffic.jam
        speed < 80 -> traffic.slow
        else -> traffic.free
    }
}
