package app.folio.pdf.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.folio.pdf.data.Look

/** Folio's two colours: cobalt ink, and highlighter yellow kept for marks and "where you were". */
val Highlighter = Color(0xFFFFD84D)

private val Light = lightColorScheme(
    primary = Color(0xFF3547D6), onPrimary = Color.White,
    primaryContainer = Color(0xFFE1E5FF), onPrimaryContainer = Color(0xFF111C7A),
    secondary = Color(0xFF555B75), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6E8F2), onSecondaryContainer = Color(0xFF23283B),
    tertiary = Color(0xFF7A5B00), onTertiary = Color.White,
    tertiaryContainer = Highlighter, onTertiaryContainer = Color(0xFF2B2000),
    background = Color(0xFFF6F7FB), onBackground = Color(0xFF171A26),
    surface = Color(0xFFF6F7FB), onSurface = Color(0xFF171A26),
    surfaceVariant = Color(0xFFE6E8F2), onSurfaceVariant = Color(0xFF565C73),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFEEF0F7), surfaceContainerHighest = Color(0xFFE6E8F2),
    outline = Color(0xFF858BA3), outlineVariant = Color(0xFFD9DCE8),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFB7C0FF), onPrimary = Color(0xFF14207F),
    primaryContainer = Color(0xFF2C3CB8), onPrimaryContainer = Color(0xFFE1E5FF),
    secondary = Color(0xFFBFC4DB), onSecondary = Color(0xFF292E42),
    secondaryContainer = Color(0xFF2B3042), onSecondaryContainer = Color(0xFFDDE1F2),
    tertiary = Highlighter, onTertiary = Color(0xFF2B2000),
    tertiaryContainer = Color(0xFFE8C23A), onTertiaryContainer = Color(0xFF2B2000),
    background = Color(0xFF101218), onBackground = Color(0xFFE7E9F3),
    surface = Color(0xFF101218), onSurface = Color(0xFFE7E9F3),
    surfaceVariant = Color(0xFF2B3042), onSurfaceVariant = Color(0xFFAAB0C6),
    surfaceContainerLowest = Color(0xFF0B0D12), surfaceContainerLow = Color(0xFF171A23),
    surfaceContainer = Color(0xFF1B1F2A), surfaceContainerHigh = Color(0xFF242936), surfaceContainerHighest = Color(0xFF2E3443),
    outline = Color(0xFF7C829A), outlineVariant = Color(0xFF343A4B),
)

private val base = Typography()
private val Type = Typography(
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
fun FolioTheme(look: Look, content: @Composable () -> Unit) {
    val dark = when (look) { Look.SYSTEM -> isSystemInDarkTheme(); Look.LIGHT -> false; Look.DARK -> true }
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = Type,
        shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)),
        content = content,
    )
}
