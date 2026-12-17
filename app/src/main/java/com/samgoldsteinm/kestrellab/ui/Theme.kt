package com.samgoldsteinm.kestrellab.ui

import kotlinx.coroutines.delay
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.interaction.PressInteraction
import android.os.SystemClock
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.CompositingStrategy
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Shapes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
        onBackground = Wafer, error = p.rose), shapes = Shapes(extraSmall = RoundedCornerShape(16.dp))) {
        CompositionLocalProvider(LocalLook provides look, content = content)
    }
}

/** Under a title that stands on art. */
private val textShadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 3f), 12f)

@Composable
fun Txt(text: String, size: Float, modifier: Modifier = Modifier, weight: Int = 700, colour: Color = Color.White, lines: Int = Int.MAX_VALUE,
        spacing: Float = 0f, align: TextAlign? = null, reserve: Boolean = false, shadow: Boolean = false) {
    Text(text, modifier, style = TextStyle(colour, size.sp, FontWeight(weight), fontFamily = Rounded, letterSpacing = spacing.sp,
        lineHeight = 1.2.em, fontFeatureSettings = "tnum",
        shadow = if (shadow) textShadow else null), maxLines = lines, minLines = if (reserve) lines else 1,
        overflow = TextOverflow.Ellipsis, textAlign = align)
}

@Composable
fun Aurora(modifier: Modifier = Modifier) {
    val picture = colours.aurora
    Canvas(modifier.fillMaxSize()) {
        drawImage(picture, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1), filterQuality = FilterQuality.Medium)
    }
}

/**
 * A soft shadow or glow from a plain rounded shape: cheap to draw, unlike one worked out from a picture. `hollow`
 * leaves out the shape itself, for glass, which would otherwise show its own shadow through it. `picture` lends the
 * glow its colours instead of `colour`.
 */
fun Modifier.glow(colour: Color, radius: Dp, blur: Dp, y: Dp = 0.dp, hollow: Boolean = false, picture: ImageBitmap? = null,
                  strength: () -> Float = { 1f }) =
    if (colour.alpha == 0f) this else drawWithCache {
        val down = y.toPx()
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = colour.toArgb()
            if (picture != null) {
                isFilterBitmap = true
                shader = android.graphics.BitmapShader(picture.asAndroidBitmap(), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(android.graphics.Matrix().apply {
                        setScale(size.width / picture.width, size.height / picture.height)
                        postTranslate(0f, down)
                    })
                }
            }
            maskFilter = BlurMaskFilter(blur.toPx().coerceAtLeast(0.1f), BlurMaskFilter.Blur.NORMAL)
        }
        val r = radius.toPx()
        val inside = if (hollow) android.graphics.Path().apply { addRoundRect(0f, 0f, size.width, size.height, r, r, android.graphics.Path.Direction.CW) } else null
        val full = paint.alpha
        onDrawBehind {
            paint.alpha = (full * strength().coerceIn(0f, 1f)).toInt()
            drawIntoCanvas {
                val canvas = it.nativeCanvas
                val saved = canvas.save()
                if (inside != null) canvas.clipOutPath(inside)
                canvas.drawRoundRect(0f, down, size.width, size.height + down, r, r, paint)
                canvas.restoreToCount(saved)
            }
        }
    }

/** Light on an edge: bright where it comes from, at the top left, and caught again at the bottom right. */
private val rim = Brush.linearGradient(0f to Color.White.copy(alpha = 0.60f), 0.32f to Color.White.copy(alpha = 0.18f),
    0.68f to Color.White.copy(alpha = 0.10f), 1f to Color.White.copy(alpha = 0.34f))

/**
 * What lies behind the home screen's glass, softened: the colours of the games in the deck. Over sharp art the glass
 * shows these in its place, which looks like a blur and costs one small picture.
 */
class Frost(private val pictures: List<ImageBitmap?>, private val position: () -> Float) {
    var size = Size.Zero
    fun DrawScope.draw(at: Offset) {
        if (this@Frost.size.minDimension <= 0f) return
        val now = position().coerceIn(0f, (pictures.size - 1f).coerceAtLeast(0f))
        val lower = now.toInt()
        for ((index, alpha) in listOf(lower to 1f, lower + 1 to now - lower)) {
            val picture = pictures.getOrNull(index) ?: continue
            if (alpha > 0.01f) drawImage(picture, dstOffset = IntOffset(-at.x.toInt(), -at.y.toInt()),
                dstSize = IntSize(this@Frost.size.width.toInt(), this@Frost.size.height.toInt()), alpha = alpha, filterQuality = FilterQuality.Low)
        }
    }
}

val LocalFrost = compositionLocalOf<Frost?> { null }

/**
 * The app's glass: it stands a little off the page, is lit from above, and its edge catches the light. `lit` adds a soft
 * glow of the theme's colour all the way round.
 */
@Composable
fun Modifier.glass(radius: Dp, dark: Float = 0f, lifted: Boolean = true, lit: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius)
    val frost = LocalFrost.current
    val at = remember { mutableStateOf(Offset.Zero) }
    return (if (lifted) glow(Color.Black.copy(alpha = 0.42f), radius, 8.dp, 4.dp, hollow = true) else this)
        .then(if (lit) Modifier.glow(colours.v.copy(alpha = 0.42f), radius, 11.dp, hollow = true) else Modifier)
        .then(if (frost != null) Modifier.onGloballyPositioned { at.value = it.positionInRoot() } else Modifier)
        .clip(shape)
        .drawBehind {
            if (frost != null) with(frost) { draw(at.value) }
            drawRect(Color.Black, alpha = if (frost != null) (dark + 0.1f).coerceAtMost(1f) else dark)
            drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.20f), 0.5f to Color.White.copy(alpha = 0.09f), 1f to Color.White.copy(alpha = 0.06f)))
        }
        .border(1.dp, rim, shape)
}

/** A button in the theme's colours: raised, with a lit upper edge and its own glow under it. */
@Composable
fun Modifier.raised(radius: Dp, glow: Dp = 12.dp, brush: Brush = colours.brand, light: Color = colours.u): Modifier {
    val shape = RoundedCornerShape(radius)
    return glow(light.copy(alpha = 0.6f), radius, glow, 4.dp).clip(shape).background(brush)
        .background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.26f), 0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.10f)))
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.60f), Color.White.copy(alpha = 0.20f))), shape)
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
 * The game chosen on the shelf: it springs up larger and its ring and glow come up with it, then it settles back when
 * another is chosen. Only its layer and its drawing change.
 */
@Composable
fun Modifier.chosen(on: Boolean, radius: Dp): Modifier {
    val up = animateFloatAsState(if (on) 1f else 0f, moving(spring(0.6f, 480f)), label = "chosen")
    val grown = graphicsLayer {
        scaleX = 1 + 0.06f * up.value
        scaleY = scaleX
    }
    val shows by remember { derivedStateOf { up.value > 0.01f } }
    if (!on && !shows) return grown
    val brand = colours.brand
    return grown.glow(colours.u.copy(alpha = 0.65f), radius, 22.dp, 8.dp) { up.value }.drawWithCache {
        val line = 3.dp.toPx()
        val corner = CornerRadius((radius.toPx() - line / 2).coerceAtLeast(0f))
        onDrawWithContent {
            drawContent()
            drawRoundRect(brand, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), corner,
                alpha = up.value.coerceIn(0f, 1f), style = Stroke(line))
        }
    }
}

/** Whether a finger is on it. A quick tap counts for long enough to be seen: it would be over before anything moved. */
@Composable
private fun MutableInteractionSource.held(): State<Boolean> {
    val held = remember { mutableStateOf(false) }
    LaunchedEffect(this) {
        var since = 0L
        interactions.collect {
            when (it) {
                is PressInteraction.Press -> { since = SystemClock.uptimeMillis(); held.value = true }
                is PressInteraction.Release -> { delay(since + 90 - SystemClock.uptimeMillis()); held.value = false }
                is PressInteraction.Cancel -> held.value = false
            }
        }
    }
    return held
}

/**
 * Anything that can be pressed: it gives a little under the finger, and lifts with a ring when a controller is on it.
 * `reachable` is off for buttons a controller reaches another way. `label` is what TalkBack says for one with no words of its
 * own (an icon, a colour, a cover), and `hint` what pressing it does ("Double-tap to …").
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tap(radius: Dp = 12.dp, lift: Float = 1.06f, reachable: Boolean = true, enabled: Boolean = true, onLong: (() -> Unit)? = null,
                 label: String? = null, hint: String? = null, action: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.held()
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else if (focused) lift else 1f, moving(spring(0.72f, 500f)), label = "press")
    val base = graphicsLayer { scaleX = scale; scaleY = scale }.ring(focused, radius, 3.dp)
    // A mouse's right button does what holding does, as on a Chromebook or with a mouse on a tablet.
    val long by rememberUpdatedState(onLong)
    val right = if (onLong == null || !enabled) Modifier else Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    long?.invoke()
                }
            }
        }
    }
    return (if (reachable) base else base.focusProperties { canFocus = false }).then(right)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .combinedClickable(source, indication = null, enabled = enabled, onClickLabel = hint, onLongClick = onLong,
            onLongClickLabel = if (onLong != null) "More choices" else null, onClick = action)
}

@Composable
fun GlassButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Dp = 42.dp, reachable: Boolean = true,
                tint: Color = Color.White, action: () -> Unit) {
    Box(modifier.size(size).tap(size / 2, reachable = reachable, action = action).glass(size / 2, 0.22f), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size * 0.5f), tint)
    }
}

/**
 * A layer for something that fades and has a glow or a shadow round it. Faded as one picture, all that reaches past its
 * edges would be cut off square until it is wholly there.
 */
fun Modifier.fading(block: GraphicsLayerScope.() -> Unit) = graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; block() }

fun Modifier.wash(brush: Brush) = drawBehind { drawRect(brush) }
