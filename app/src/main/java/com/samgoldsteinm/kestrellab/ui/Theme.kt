package com.samgoldsteinm.kestrellab.ui

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.R

/** The colour themes, value for value the iPhone app's (Design/Theme.swift). */
enum class Palette(violet: Long, u: Long, v: Long, rose: Long, graphite: Long, substrate: Long, middle: List<Long>, bottom: List<Long>) {
    Neon(0x8A5CFF, 0x3B6BFF, 0x2EE6C5, 0xFF5C9A, 0x080A12, 0x141927, listOf(0x1B1C5C, 0x10245E, 0x0B3A52), listOf(0x1A1550, 0x0C1C4A, 0x073A44)),
    Dusk(0xC4552B, 0xE8832E, 0xFFC86B, 0xE8504A, 0x100D0A, 0x1E1A15, listOf(0x3A1A12, 0x48260F, 0x4A3614), listOf(0x2C130D, 0x341E0C, 0x3A2A10)),
    Crimson(0x9E1030, 0xE8283C, 0xFF8A5C, 0xFF5C7A, 0x10070A, 0x201014, listOf(0x3E0E18, 0x4E1018, 0x4A1A14), listOf(0x2E0A12, 0x380C14, 0x36140F)),
    Sakura(0xB04BFF, 0xFF4FA3, 0xFFB0CF, 0xFF5C7A, 0x110A12, 0x201421, listOf(0x34124A, 0x4A1240, 0x4A1F3A), listOf(0x280C38, 0x340C2E, 0x3A162C)),
    Emerald(0x138A6A, 0x2FD38A, 0xC4F56A, 0xFF6B6B, 0x07100C, 0x112019, listOf(0x0C3A2C, 0x0E4A30, 0x284A16), listOf(0x082A20, 0x0A3322, 0x1C3812)),
    Arctic(0x3D5BD9, 0x2A8BDB, 0x9FDCFF, 0xFF6FA0, 0x060A12, 0x121B28, listOf(0x14285C, 0x10406E, 0x285670), listOf(0x0C1C44, 0x0A2C50, 0x183E54)),
    Onyx(0x3A3F4C, 0x6B7385, 0xB9C0D0, 0xFF6F8A, 0x09090B, 0x17181C, listOf(0x202228, 0x26282F, 0x2C2E35), listOf(0x18191D, 0x1C1D22, 0x202127));

    val violet = Color(0xFF000000 or violet)
    val u = Color(0xFF000000 or u)
    val v = Color(0xFF000000 or v)
    val rose = Color(0xFF000000 or rose)
    val graphite = Color(0xFF000000 or graphite)
    val substrate = Color(0xFF000000 or substrate)
    private val middle = middle.map { Color(0xFF000000 or it) }
    private val bottom = bottom.map { Color(0xFF000000 or it) }

    /** The signature sweep, from the top left to the bottom right. */
    val brand = Brush.linearGradient(listOf(this.violet, this.u, this.v))

    /**
     * The app's ground: nine colours blended into each other, falling away into graphite. Worked out once as a small
     * picture and stretched, so it costs one draw however large the screen.
     */
    val aurora: ImageBitmap by lazy {
        val size = 48
        val top = listOf(this.violet, this.u, this.v).mapIndexed { i, c -> lerp(this.graphite, c, if (i == 2) 0.85f else 0.95f) }
        val rows = listOf(top, this.middle.map { lerp(this.graphite, it, 0.9f) }, this.bottom)
        fun ease(t: Float) = t * t * (3 - 2 * t)
        fun across(row: List<Color>, x: Float) = if (x < 0.5f) lerp(row[0], row[1], ease(x * 2)) else lerp(row[1], row[2], ease(x * 2 - 1))
        val pixels = IntArray(size * size) { i ->
            val x = (i % size) / (size - 1f)
            val y = (i / size) / (size - 1f)
            val mesh = if (y < 0.4f) lerp(across(rows[0], x), across(rows[1], x), ease(y / 0.4f))
            else lerp(across(rows[1], x), across(rows[2], x), ease((y - 0.4f) / 0.6f))
            // The scrim that keeps white text readable at the bright top edge.
            val scrim = if (y < 0.5f) 0.34f + 0.52f * y else 0.6f - 0.2f * (y - 0.5f)
            lerp(mesh, this.graphite, scrim).toArgb()
        }
        android.graphics.Bitmap.createBitmap(pixels, size, size, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

/** How the home screen looks. The Home design page shows a whole home screen in a look that isn't in use yet. */
data class Look(val palette: Palette, val tiles: TileStyle, val deck: DeckStyle)

val LocalLook = compositionLocalOf { Look(Palette.Neon, TileStyle.Plain, DeckStyle.Spotlight) }
val colours: Palette @Composable get() = LocalLook.current.palette
val Wafer = Color(0xFFEEF1F5)

@OptIn(ExperimentalTextApi::class)
val Rounded = FontFamily(listOf(400, 500, 600, 700, 800, 900).map {
    Font(R.font.nunito, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

@Composable
fun KestrelTheme(look: Look = Look(Prefs.palette, Prefs.tiles, Prefs.deck), content: @Composable () -> Unit) {
    val p = look.palette
    MaterialTheme(darkColorScheme(primary = p.v, onPrimary = p.graphite, secondary = p.u, background = p.graphite, surface = p.substrate,
        surfaceContainer = p.substrate, surfaceContainerHigh = lerp(p.substrate, Color.White, 0.04f),
        surfaceContainerHighest = lerp(p.substrate, Color.White, 0.1f), onSurface = Wafer, onSurfaceVariant = Wafer.copy(alpha = 0.7f),
        onBackground = Wafer, error = p.rose)) {
        CompositionLocalProvider(LocalLook provides look, content = content)
    }
}

@Composable
fun Txt(text: String, size: Float, modifier: Modifier = Modifier, weight: Int = 700, colour: Color = Color.White, lines: Int = Int.MAX_VALUE,
        spacing: Float = 0f, align: TextAlign? = null, reserve: Boolean = false) {
    Text(text, modifier, style = TextStyle(colour, size.sp, FontWeight(weight), fontFamily = Rounded, letterSpacing = spacing.sp,
        lineHeight = 1.2.em, fontFeatureSettings = "tnum"), maxLines = lines, minLines = if (reserve) lines else 1,
        overflow = TextOverflow.Ellipsis, textAlign = align)
}

@Composable
fun Aurora(modifier: Modifier = Modifier) {
    val picture = colours.aurora
    Canvas(modifier.fillMaxSize()) {
        drawImage(picture, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1), filterQuality = FilterQuality.Medium)
    }
}

/** A soft shadow or glow from a plain rounded shape: cheap to draw, unlike one worked out from a picture. */
fun Modifier.glow(colour: Color, radius: Dp, blur: Dp, y: Dp = 0.dp) = if (colour.alpha == 0f) this else drawWithCache {
    val paint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = colour.toArgb()
        maskFilter = BlurMaskFilter(blur.toPx().coerceAtLeast(0.1f), BlurMaskFilter.Blur.NORMAL)
    }
    val r = radius.toPx()
    val down = y.toPx()
    onDrawBehind {
        drawIntoCanvas { it.nativeCanvas.drawRoundRect(0f, down, size.width, size.height + down, r, r, paint) }
    }
}

/** The app's glass: a light tint with a lit top edge. What is behind it is already softly blurred. */
@Composable
fun Modifier.glass(radius: Dp, dark: Float = 0f): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape)
        .background(Color.Black.copy(alpha = dark))
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.08f))))
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.08f))), shape)
}

/** The gradient ring and glow around what a controller is on, or around the game in the spotlight. */
@Composable
fun Modifier.ring(on: Boolean, radius: Dp, width: Dp = 4.dp): Modifier {
    if (!on) return this
    val brand = colours.brand
    val light = colours.u.copy(alpha = 0.65f)
    return glow(light, radius, 22.dp, 8.dp).drawWithCache {
        val line = width.toPx()
        val corner = CornerRadius((radius.toPx() - line / 2).coerceAtLeast(0f))
        onDrawWithContent {
            drawContent()
            drawRoundRect(brand, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), corner, style = Stroke(line))
        }
    }
}

/**
 * Anything that can be pressed: it gives a little under the finger, and lifts with a ring when a controller is on it.
 * `reachable` is off for buttons a controller reaches another way.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tap(radius: Dp = 12.dp, lift: Float = 1.06f, reachable: Boolean = true, enabled: Boolean = true, onLong: (() -> Unit)? = null,
                 action: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else if (focused) lift else 1f, spring(0.72f, 500f), label = "press")
    val base = graphicsLayer { scaleX = scale; scaleY = scale }.ring(focused, radius, 3.dp)
    return (if (reachable) base else base.focusProperties { canFocus = false })
        .combinedClickable(source, indication = null, enabled = enabled, onLongClick = onLong, onClick = action)
}

@Composable
fun GlassButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Dp = 42.dp, reachable: Boolean = true,
                tint: Color = Color.White, action: () -> Unit) {
    Box(modifier.size(size).tap(size / 2, reachable = reachable, action = action).glass(size / 2), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size * 0.5f), tint)
    }
}

fun Modifier.wash(brush: Brush) = drawBehind { drawRect(brush) }
