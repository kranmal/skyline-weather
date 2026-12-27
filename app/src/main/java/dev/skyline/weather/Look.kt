package dev.skyline.weather

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Mist = Color(0xFFE3EEF0)
internal val Ink = Color(0xFF13232E)
internal val Muted = Color(0xFF40555F)
internal val Line = Color(0xFFB9CFD5)
internal val Track = Color(0xFFC6D9DE)
internal val Sea = Color(0xFF2E8C99)
internal val Deep = Color(0xFF1C6470)
internal val Stone = Color(0xFF33505E)
internal val Red = Color(0xFFD93A26)
internal val Yellow = Color(0xFFFFC531)
internal val Overcast = Color(0xFF93BECB)
private val Cloud = Color(0xFFDCEAEE)

internal val Card = RoundedCornerShape(12.dp)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = Ink, onPrimary = Color.White, secondaryContainer = Ink, onSecondaryContainer = Color.White,
        background = Mist, onBackground = Ink, surface = Mist, onSurface = Ink,
        surfaceContainer = Mist, surfaceContainerHighest = Track, onSurfaceVariant = Muted, outline = Color(0xFF6F8791),
    ),
    content = content,
)

/** Display figures keep their size when text is enlarged: they are already far bigger than any setting asks for. */
@Composable
fun fixed(size: Dp): TextUnit = with(LocalDensity.current) { size.toSp() }

/** For labels in fixed-width columns, which can only grow a little before words break. */
@Composable
fun snug(size: Dp, most: Float): TextUnit = fixed(size * LocalDensity.current.fontScale.coerceIn(1f, most))

@Composable
fun Figure(text: String, size: Dp, modifier: Modifier = Modifier) =
    Text(text, modifier, color = Ink, fontSize = fixed(size), lineHeight = fixed(size), fontWeight = FontWeight.Black, letterSpacing = fixed((-4).dp), maxLines = 1, softWrap = false)

@Composable
fun Title(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.ExtraBold)

@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.ExtraBold)

@Composable
fun BackTitle(text: String, onBack: () -> Unit) = Row(Modifier.offset(x = (-12).dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Back to today") }
    PageTitle(text)
}

@Composable
fun Gull(size: Dp, hat: Boolean = false) = Image(painterResource(if (hat) R.drawable.gull_hat else R.drawable.gull), contentDescription = null, Modifier.size(size))

@Composable
fun Bubble(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) = Text(
    text,
    modifier.clip(RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp)).background(Color.White)
        .then(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = "Hear another", onClick = onClick))
        .padding(horizontal = 16.dp, vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
    color = Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
)

/** Keith and what he says. With nothing to say he just stands there. */
@Composable
fun KeithRow(line: String?, size: Dp = 132.dp, hat: Boolean = false, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.Bottom) {
        Box(Modifier.weight(1f).padding(bottom = 14.dp)) { line?.let { Bubble(it) } }
        Gull(size, hat)
    }

@Composable
fun Credit(text: String, url: String) {
    val links = LocalUriHandler.current
    TextButton(onClick = { links.openUri(url) }, contentPadding = PaddingValues(0.dp)) { Text(text, color = Muted, fontSize = 13.sp) }
}

private fun DrawScope.cloud(x: Float, y: Float, u: Float) {
    drawRoundRect(Cloud, Offset(x, y + 24 * u), Size(150 * u, 34 * u), CornerRadius(17 * u))
    drawCircle(Cloud, 27 * u, Offset(x + 48 * u, y + 28 * u)); drawCircle(Cloud, 34 * u, Offset(x + 92 * u, y + 24 * u))
}

internal fun DrawScope.wave(top: Float, u: Float, colour: Color) = drawPath(Path().apply {
    moveTo(0f, top)
    val step = 110 * u
    var x = 0f
    while (x < size.width) { cubicTo(x + step * .35f, top - 12 * u, x + step * .65f, top + 12 * u, x + step, top); x += step }
    lineTo(x, size.height); lineTo(0f, size.height); close()
}, colour)

internal fun skyColour(code: Int, isDay: Boolean) = when {
    code >= 95 -> Color(0xFF9AA5BA)
    code == 45 || code == 48 -> Color(0xFFCBD5D9)
    isSnow(code) -> Color(0xFFB9CDD6)
    !isDay -> Color(0xFF9299CC)
    code <= 2 -> Color(0xFF8FD0E0)
    else -> Overcast
}

/** Sea, harbour wall and the sky for a weather code. [topInset] is the status bar's height in pixels. */
@Composable
fun BoxScope.Harbour(code: Int, isDay: Boolean, topInset: Int) = Canvas(Modifier.matchParentSize()) {
    val u = 1.dp.toPx()
    val w = size.width
    val h = size.height
    drawRect(skyColour(code, isDay))
    val y = topInset + 62 * u
    if (code <= 2) drawCircle(if (isDay) Yellow else Color(0xFFF7F1D8), 34 * u, Offset(w - 74 * u, y + 32 * u))
    if (code >= 2) cloud(w - 186 * u, y + if (code == 2) 18 * u else 0f, u)
    if (code >= 51) for (i in 0..4) {
        val x = w - 164 * u + i * 27 * u
        val top = y + 72 * u + (i % 2) * 9 * u
        if (isSnow(code)) drawCircle(Color.White, 4 * u, Offset(x, top + 6 * u))
        else drawLine(Deep, Offset(x, top), Offset(x - 6 * u, top + 17 * u), 3 * u, StrokeCap.Round)
    }
    wave(h - 122 * u, u, Sea)
    wave(h - 82 * u, u, Deep)
    drawRect(Ink, Offset(w * .56f, h - 48 * u), Size(w * .44f, 48 * u))
    drawRect(Stone, Offset(w * .6f, h - 60 * u), Size(w * .37f, 14 * u))
}
