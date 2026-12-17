package com.samgoldsteinm.kestrellab.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The line icons Material has no match for, drawn to sit beside its outlined ones. */
object Symbols {
    private fun line(name: String, width: Float = 2f, draw: PathBuilder.() -> Unit) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .path(stroke = SolidColor(Color.White), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, pathBuilder = draw).build()

    private fun PathBuilder.ring(x: Float, y: Float, r: Float) {
        moveTo(x - r, y)
        arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
    }

    /** A plain "i": the button around it is the circle. */
    val Info by lazy { line("Info", 2.6f) { moveTo(12f, 5.6f); lineTo(12.01f, 5.6f); moveTo(10f, 10.6f); lineTo(12.2f, 10.6f); lineTo(12.2f, 18.2f); moveTo(9.8f, 18.4f); lineTo(14.6f, 18.4f) } }

    /** Three sliders: the quick menu. */
    val Sliders by lazy {
        line("Sliders") {
            moveTo(3f, 6f); lineTo(13.2f, 6f); moveTo(18.4f, 6f); lineTo(21f, 6f); ring(15.8f, 6f, 2.3f)
            moveTo(3f, 12f); lineTo(5.6f, 12f); moveTo(10.8f, 12f); lineTo(21f, 12f); ring(8.2f, 12f, 2.3f)
            moveTo(3f, 18f); lineTo(13.2f, 18f); moveTo(18.4f, 18f); lineTo(21f, 18f); ring(15.8f, 18f, 2.3f)
        }
    }

    /** Sort and filter. */
    val Filter by lazy {
        line("Filter", 1.9f) { ring(12f, 12f, 9.6f); moveTo(7f, 9f); lineTo(17f, 9f); moveTo(8.8f, 12.4f); lineTo(15.2f, 12.4f); moveTo(10.6f, 15.8f); lineTo(13.4f, 15.8f) }
    }
}

/** The screen's buttons, together in one pane of glass. */
@Composable
fun BarGlass(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.height(44.dp).glass(22.dp, 0.22f, lit = true).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
fun BarButton(icon: ImageVector, label: String, action: () -> Unit) {
    Box(Modifier.size(42.dp, 40.dp).tap(20.dp, action = action), Alignment.Center) { Icon(icon, label, Modifier.size(23.dp), Color.White) }
}

/** A switch with a round, raised knob. The row it stands in does the pressing. */
@Composable
fun KestrelSwitch(on: Boolean) {
    val p = colours
    val at by animateFloatAsState(if (on) 1f else 0f, moving(spring(0.8f, 600f)), label = "switch")
    Box(Modifier.size(51.dp, 31.dp)) {
        Canvas(Modifier.matchParentSize()) {
            val round = CornerRadius(size.height / 2)
            drawRoundRect(lerp(Color.White.copy(alpha = 0.16f), p.v, at), cornerRadius = round)
            drawRoundRect(Color.White.copy(alpha = 0.18f), cornerRadius = round, style = Stroke(1.dp.toPx()))
            val r = size.height / 2 - 2.dp.toPx()
            val knob = Offset(size.height / 2 + at * (size.width - size.height), size.height / 2)
            for (i in 1..3) drawCircle(Color.Black.copy(alpha = 0.10f), r + i * 0.6.dp.toPx(), knob.copy(y = knob.y + 1.2.dp.toPx()))
            drawCircle(Color.White, r, knob)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KestrelSlider(value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f, label: String? = null, change: (Float) -> Unit) {
    val p = colours
    // With a controller or a remote the knob it moves is ringed and larger, as every other place is lit.
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val knob = if (focused) 28.dp else 22.dp
    // TalkBack says what the slider is for, then its value.
    Slider(value, change, Modifier.fillMaxWidth().height(34.dp).then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        valueRange = range, interactionSource = source,
        thumb = { Box(Modifier.size(knob).glow(Color.Black.copy(alpha = 0.45f), knob / 2, 4.dp, 2.dp)) {
            Canvas(Modifier.matchParentSize()) {
                drawCircle(Color.White)
                if (focused) drawCircle(p.brand, size.minDimension / 2 - 2.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
            }
        } },
        track = {
            Canvas(Modifier.fillMaxWidth().height(7.dp)) {
                val round = CornerRadius(size.height / 2)
                val part = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                drawRoundRect(Color.White.copy(alpha = 0.16f), cornerRadius = round)
                if (part > 0) drawRoundRect(p.brand, size = Size(size.width * part, size.height), cornerRadius = round)
            }
        })
}

/** One thing a page can do: a pane of glass with an icon, a name and how it stands now. */
@Composable
fun GlassTile(icon: ImageVector, title: String, modifier: Modifier = Modifier, detail: String = "", tint: Color = Color.White, action: () -> Unit) {
    Row(modifier.tap(16.dp, lift = 1.02f, action = action).height(56.dp).glass(16.dp, 0.22f).padding(horizontal = 14.dp),
        Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint)
        Column(Modifier.weight(1f)) {
            Txt(title, 15f, weight = 600, lines = 1)
            if (detail.isNotEmpty()) Txt(detail, 11f, weight = 500, colour = Color.White.copy(alpha = 0.55f), lines = 1)
        }
    }
}

/** A small fact about a game. */
@Composable
fun Fact(icon: ImageVector, text: String) {
    Row(Modifier.height(27.dp).glass(13.5.dp, 0.1f, lifted = false).padding(horizontal = 10.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), Color.White.copy(alpha = 0.85f))
        Txt(text, 12f, weight = 600, lines = 1)
    }
}

/** A choice in a row of choices: the chosen one raised in the theme's colours, the rest in glass. */
@Composable
fun Choice(text: String, on: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, height: Dp = 38.dp, action: () -> Unit) {
    val base = modifier.tap(height / 2, action = action)
    Row((if (on) base.raised(height / 2) else base.glass(height / 2, 0.25f)).height(height).padding(horizontal = 15.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(17.dp), Color.White)
        Txt(text, 13.5f, lines = 1)
    }
}
