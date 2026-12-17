package dev.wakectl.ui.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.wakectl.R

object Copper {
    val Background = Color(0xFF15191C)
    val Surface = Color(0xFF1C2226)
    val Border = Color(0xFF39454B)
    val Text = Color(0xFFD7DAD8)
    val Muted = Color(0xFF829098)
    val Accent = Color(0xFFD9A16C)
    val Success = Color(0xFFA3BE8C)
    val Info = Color(0xFF83B8C6)
    val Warning = Color(0xFFE5C07B)
    val Error = Color(0xFFD47777)
    val Special = Color(0xFFB3A1CE)
    val Screen = 16.dp
    val Gap = 12.dp
    val RowGap = 8.dp
    val Stroke = 1.dp
    val Touch = 48.dp
    val Shape = CutCornerShape(0.dp)
}

private val jetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_regular),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

@Composable
fun WakectlTheme(content: @Composable () -> Unit) {
    val family = if (LocalInspectionMode.current) FontFamily.Monospace else jetBrainsMono
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Copper.Accent, onPrimary = Copper.Background,
            background = Copper.Background, onBackground = Copper.Text,
            surface = Copper.Surface, onSurface = Copper.Text,
            onSurfaceVariant = Copper.Muted, outline = Copper.Border, error = Copper.Error,
        ),
        shapes = Shapes(extraSmall = Copper.Shape, small = Copper.Shape, medium = Copper.Shape,
            large = Copper.Shape, extraLarge = Copper.Shape),
        typography = Typography(
            titleLarge = TextStyle(fontFamily = family, fontSize = 23.sp, fontWeight = FontWeight.Bold),
            titleMedium = TextStyle(fontFamily = family, fontSize = 19.sp, fontWeight = FontWeight.Medium),
            bodyLarge = TextStyle(fontFamily = family, fontSize = 14.sp, lineHeight = 20.sp),
            bodyMedium = TextStyle(fontFamily = family, fontSize = 13.sp, lineHeight = 18.sp),
            bodySmall = TextStyle(fontFamily = family, fontSize = 12.sp, lineHeight = 17.sp),
            labelLarge = TextStyle(fontFamily = family, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            labelSmall = TextStyle(fontFamily = family, fontSize = 11.sp, fontWeight = FontWeight.Medium),
        ),
        content = content,
    )
}
