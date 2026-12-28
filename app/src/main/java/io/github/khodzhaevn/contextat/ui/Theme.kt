package io.github.khodzhaevn.contextat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.khodzhaevn.contextat.R

/** Палитра и шрифт — те же, что в программе для ПК: графит и один спокойный голубой. */
object C {
    val bg = Color(0xFF111318); val card = Color(0xFF171A21); val panel = Color(0xFF1F232C); val line = Color(0xFF2A2F3A)
    val text = Color(0xFFE6E8EC); val muted = Color(0xFFA3AAB7); val dim = Color(0xFF7F8796)
    val accent = Color(0xFF7CB7F0); val ink = Color(0xFF0E1622); val soft = Color(0xFF22344A)
    val good = Color(0xFF6CC9A1); val warn = Color(0xFFE3B76B); val bad = Color(0xFFE88080); val phrasal = Color(0xFFC89CF4)
}

private val Inter = FontFamily(Font(R.font.inter_regular), Font(R.font.inter_medium, FontWeight.Medium), Font(R.font.inter_semibold, FontWeight.SemiBold))
private fun st(size: TextUnit, line: TextUnit, w: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Inter, fontSize = size, lineHeight = line, fontWeight = w)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(primary = C.accent, onPrimary = C.ink, primaryContainer = C.soft, onPrimaryContainer = C.text, secondary = C.accent, onSecondary = C.ink,
        secondaryContainer = C.soft, onSecondaryContainer = C.text, background = C.bg, onBackground = C.text, surface = C.bg, onSurface = C.text, surfaceVariant = C.panel,
        onSurfaceVariant = C.muted, surfaceContainerLowest = C.bg, surfaceContainerLow = C.card, surfaceContainer = C.card, surfaceContainerHigh = C.panel, surfaceContainerHighest = C.panel,
        outline = C.dim, outlineVariant = C.line, error = C.bad, onError = C.ink),
    typography = Typography(headlineLarge = st(34.sp, 42.sp, FontWeight.SemiBold), headlineMedium = st(26.sp, 32.sp, FontWeight.SemiBold), headlineSmall = st(22.sp, 28.sp, FontWeight.SemiBold),
        titleLarge = st(20.sp, 26.sp, FontWeight.SemiBold), titleMedium = st(17.sp, 23.sp, FontWeight.SemiBold), titleSmall = st(15.sp, 20.sp, FontWeight.Medium),
        bodyLarge = st(16.sp, 23.sp), bodyMedium = st(14.sp, 20.sp), bodySmall = st(13.sp, 18.sp),
        labelLarge = st(15.sp, 20.sp, FontWeight.SemiBold), labelMedium = st(13.sp, 17.sp, FontWeight.Medium), labelSmall = st(12.sp, 16.sp, FontWeight.Medium)),
    shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp)),
    content = content)

@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = C.card, pad: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(color).padding(pad), content = content)

/** Строка настроек: название, пояснение, переключатель. */
@Composable
fun SwitchRow(title: String, hint: String, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = C.dim)
        }
        Switch(checked = on, onCheckedChange = onChange)
    }

@Composable
fun Dot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) = Box(modifier.padding(end = 8.dp).background(color, RoundedCornerShape(50)).padding(size / 2))

fun ago(ms: Long): String {
    val s = (System.currentTimeMillis() - ms) / 1000
    return when { ms == 0L -> "ещё ни разу"; s < 60 -> "только что"; s < 3600 -> "${s / 60} мин назад"; s < 86400 -> "${s / 3600} ч назад"
        else -> java.text.SimpleDateFormat("d MMMM, HH:mm", java.util.Locale("ru")).format(java.util.Date(ms)) }
}
