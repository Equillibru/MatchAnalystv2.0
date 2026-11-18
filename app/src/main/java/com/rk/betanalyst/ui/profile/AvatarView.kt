package com.rk.betanalyst.ui.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.rk.betanalyst.v2.LocalPhotoStore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rk.betanalyst.v2.AvatarCatalog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A preset avatar (ids 1..64). Preset 1 shows [initials]; 2..64 are simple original glyphs drawn on a 100 x 100 grid, so they
 * stay crisp at any size and need no image files. Unknown ids are drawn as preset 1. Decorative unless the caller adds a description.
 */
@Composable
fun AvatarView(avatarId: Int?, initials: String, size: Dp = 44.dp, modifier: Modifier = Modifier, photo: ImageBitmap? = null) {
    val cw = AvatarCatalog.colours(avatarId)
    val bg = Color(cw.bg); val fg = Color(cw.fg)
    Box(modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        if (photo != null) {
            // The person's own photo, for this phone only (never uploaded). Already circular; the clip keeps the edge clean.
            Image(photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        } else if (AvatarCatalog.isInitials(avatarId)) {
            // Constant physical size: the circle is fixed, so the letters must not grow with the font scale.
            val sp = with(LocalDensity.current) { (size * 0.38f).toSp() }
            Text(initials.take(2), color = fg, fontWeight = FontWeight.Bold, fontSize = sp, maxLines = 1)
        } else {
            val glyph = AvatarCatalog.glyphOf(avatarId)
            Canvas(Modifier.size(size)) { drawGlyph(glyph, fg, bg) }
        }
    }
}

/** The signed-in person's own circle: their photo when this phone has one, otherwise the chosen preset (or initials). */
@Composable
fun MyAvatar(avatarId: Int?, initials: String, size: Dp = 44.dp, modifier: Modifier = Modifier) {
    val photo by LocalPhotoStore.bitmap.collectAsState()
    AvatarView(avatarId, initials, size, modifier, photo)
}

private fun DrawScope.drawGlyph(glyph: Int, f: Color, b: Color) {
    val u = size.minDimension / 100f
    fun o(x: Float, y: Float) = Offset(x * u, y * u)
    fun poly(vararg pts: Pair<Float, Float>): Path = Path().apply {
        moveTo(pts[0].first * u, pts[0].second * u)
        for (i in 1 until pts.size) lineTo(pts[i].first * u, pts[i].second * u)
        close()
    }
    fun circle(c: Color, x: Float, y: Float, r: Float) = drawCircle(c, r * u, o(x, y))
    fun rect(c: Color, l: Float, t: Float, r: Float, bt: Float, round: Float = 0f) =
        drawRoundRect(c, o(l, t), Size((r - l) * u, (bt - t) * u), CornerRadius(round * u))
    fun line(c: Color, x1: Float, y1: Float, x2: Float, y2: Float, w: Float) =
        drawLine(c, o(x1, y1), o(x2, y2), w * u, StrokeCap.Round)

    when (glyph) {
        0 -> { // whistle
            circle(f, 44f, 58f, 20f); rect(f, 52f, 36f, 80f, 48f, 4f); circle(b, 44f, 58f, 7f)
            drawCircle(f, 5f * u, o(28f, 38f), style = Stroke(2.5f * u))
        }
        1 -> { // boot
            drawPath(poly(28f to 28f, 48f to 28f, 48f to 52f, 74f to 60f, 80f to 66f, 80f to 76f, 28f to 76f), f)
            line(b, 28f, 67f, 80f, 67f, 3f)
        }
        2 -> { // trophy
            drawPath(poly(32f to 26f, 68f to 26f, 64f to 50f, 56f to 58f, 44f to 58f, 36f to 50f), f)
            drawArc(f, 90f, 180f, false, o(20f, 30f), Size(18f * u, 16f * u), style = Stroke(3.5f * u))
            drawArc(f, -90f, 180f, false, o(62f, 30f), Size(18f * u, 16f * u), style = Stroke(3.5f * u))
            rect(f, 46f, 58f, 54f, 68f); rect(f, 34f, 68f, 66f, 77f, 2f)
        }
        3 -> { // goal with net
            drawRect(f, o(24f, 34f), Size(52f * u, 36f * u), style = Stroke(5f * u))
            for (x in listOf(37f, 50f, 63f)) line(f, x, 36f, x, 68f, 1.8f)
            for (y in listOf(46f, 58f)) line(f, 26f, y, 74f, y, 1.8f)
        }
        4 -> { // flag
            rect(f, 30f, 22f, 35f, 79f, 2f); drawPath(poly(35f to 26f, 76f to 37f, 35f to 50f), f)
        }
        5 -> { // star
            val p = Path()
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) 29f else 12.5f
                val a = -PI / 2 + i * PI / 5
                val x = (50f + r * cos(a).toFloat()) * u; val y = (53f + r * sin(a).toFloat()) * u
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close(); drawPath(p, f)
        }
        6 -> drawPath(poly(58f to 20f, 32f to 56f, 48f to 56f, 40f to 82f, 70f to 42f, 54f to 42f, 64f to 20f), f) // bolt
        7 -> { // crown
            drawPath(poly(26f to 66f, 22f to 34f, 38f to 48f, 50f to 28f, 62f to 48f, 78f to 34f, 74f to 66f), f)
            rect(f, 26f, 70f, 74f, 78f, 2f)
        }
        8 -> { // fox
            drawPath(poly(50f to 77f, 23f to 46f, 25f to 23f, 42f to 38f, 58f to 38f, 75f to 23f, 77f to 46f), f)
            circle(b, 40f, 54f, 3.2f); circle(b, 60f, 54f, 3.2f); circle(b, 50f, 70f, 4f)
        }
        9 -> { // cat
            circle(f, 50f, 58f, 22f)
            drawPath(poly(29f to 44f, 31f to 20f, 47f to 38f), f); drawPath(poly(71f to 44f, 69f to 20f, 53f to 38f), f)
            circle(b, 42f, 56f, 3.2f); circle(b, 58f, 56f, 3.2f); drawPath(poly(46f to 64f, 54f to 64f, 50f to 69f), b)
        }
        10 -> { // owl
            rect(f, 28f, 24f, 72f, 79f, 20f)
            circle(b, 40f, 45f, 9.5f); circle(b, 60f, 45f, 9.5f); circle(f, 40f, 45f, 4f); circle(f, 60f, 45f, 4f)
            drawPath(poly(45f to 57f, 55f to 57f, 50f to 68f), b)
        }
        11 -> { // fish
            drawOval(f, o(22f, 37f), Size(48f * u, 30f * u)); drawPath(poly(66f to 52f, 81f to 38f, 81f to 66f), f); circle(b, 36f, 49f, 3.2f)
        }
        12 -> { // bear
            circle(f, 50f, 58f, 22f); circle(f, 31f, 36f, 8.5f); circle(f, 69f, 36f, 8.5f)
            circle(b, 50f, 65f, 9f); circle(f, 50f, 62f, 3.5f); circle(b, 41f, 52f, 3f); circle(b, 59f, 52f, 3f)
        }
        13 -> { // rocket
            drawPath(Path().apply {
                moveTo(50f * u, 16f * u); quadraticTo(66f * u, 34f * u, 62f * u, 62f * u); lineTo(38f * u, 62f * u); quadraticTo(34f * u, 34f * u, 50f * u, 16f * u); close()
            }, f)
            circle(b, 50f, 40f, 6f)
            drawPath(poly(38f to 52f, 25f to 70f, 38f to 66f), f); drawPath(poly(62f to 52f, 75f to 70f, 62f to 66f), f)
            drawPath(poly(44f to 66f, 56f to 66f, 50f to 82f), f)
        }
        14 -> { // sun
            circle(f, 50f, 50f, 15f)
            for (i in 0 until 8) {
                val a = i * PI / 4
                line(f, 50f + 24f * cos(a).toFloat(), 50f + 24f * sin(a).toFloat(), 50f + 33f * cos(a).toFloat(), 50f + 33f * sin(a).toFloat(), 5f)
            }
        }
        else -> { // diamond
            drawPath(poly(50f to 22f, 77f to 44f, 50f to 79f, 23f to 44f), f)
            line(b, 23f, 44f, 77f, 44f, 2f); line(b, 38f, 44f, 50f, 79f, 2f); line(b, 62f, 44f, 50f, 79f, 2f)
        }
    }
}
