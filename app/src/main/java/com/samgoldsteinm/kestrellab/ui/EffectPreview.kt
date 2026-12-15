package com.samgoldsteinm.kestrellab.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.emulation.Native
import com.samgoldsteinm.kestrellab.emulation.ScreenEffect
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.sin

/**
 * The screen effects' preview in their list: a piece of a picture, drawn through the very shader a game's picture goes
 * through (Native.effectSource), into a small picture of its own. A sample picture Kestrel Lab draws, or, while a game is
 * open, the game's own picture. Each is drawn once, on a thread of its own with its own OpenGL ES 3 context, and kept.
 */
object EffectPictures {
    /** Console pixels across and down in the piece shown; at the preview's size each covers about six screen pixels. */
    private const val ACROSS = 48
    private const val DOWN = 36
    private const val WIDTH = 288
    private const val HEIGHT = 216

    /** The game's own picture instead of the sample, while a game is open. */
    var gamePicture by mutableStateOf(true)

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "effect preview") }.asCoroutineDispatcher()
    private val kept = LruCache<String, ImageBitmap>(32)
    private var gameShot: Pair<Long, Bitmap>? = null

    /** A small scene of its own: sky, sun, hills, a path of blocks and a figure, in a console's bright colours. */
    private val sample: Bitmap by lazy {
        val pixels = IntArray(ACROSS * DOWN) { at ->
            val x = at % ACROSS
            val y = at / ACROSS
            val hill = 22 + (3 * sin(x / 5.0) + 2 * sin(x / 2.3 + 1)).toInt()
            when {
                (x - 37) * (x - 37) + (y - 8) * (y - 8) <= 20 -> 0xFFFFD84A.toInt()
                y in 25..27 && x in 6..13 && (x + y) % 3 != 0 -> 0xFFC8502A.toInt()
                x in 20..23 && y in 20..23 -> 0xFFE8E8F0.toInt()
                x in 21..22 && y in 24..28 -> 0xFF3050D8.toInt()
                y >= 30 -> if ((x / 4 + y / 3) % 2 == 0) 0xFF8A5A2B.toInt() else 0xFF6E4520.toInt()
                y >= hill -> if ((x + y) % 7 == 0) 0xFF2F8F3A.toInt() else 0xFF3FB34A.toInt()
                else -> listOf(0xFF2A4FD0, 0xFF3A68E0, 0xFF5584EC, 0xFF78A4F4)[(y / 6).coerceAtMost(3)].toInt()
            }
        }
        Bitmap.createBitmap(pixels, ACROSS, DOWN, Bitmap.Config.ARGB_8888)
    }

    /** The middle of the game's picture now, at its own pixels; kept for a few seconds so a list draws from one picture. */
    private fun game(): Bitmap? {
        val now = System.currentTimeMillis()
        gameShot?.let { (at, shot) -> if (now - at < 5000) return shot }
        val data = runCatching { Native.picture() }.getOrNull() ?: return null
        val width = data[0]
        val height = data[1]
        if (width < 8 || height < 8) return null
        val whole = Bitmap.createBitmap(data, 3, width, width, height, Bitmap.Config.ARGB_8888)
        // Pictures of 480 lines or more are drawn on a grid of half as many, as the host does: halved here too.
        var scale = 1
        while (height / scale > 300) scale *= 2
        val small = if (scale > 1) Bitmap.createScaledBitmap(whole, width / scale, height / scale, false) else whole
        val across = minOf(ACROSS, small.width)
        val down = minOf(DOWN, small.height)
        val piece = Bitmap.createBitmap(small, (small.width - across) / 2, (small.height - down) / 2, across, down)
        gameShot = now to piece
        return piece
    }

    /** The preview of one effect, or null when it can't be drawn here. */
    suspend fun picture(effect: ScreenEffect, unlit: Boolean): ImageBitmap? = withContext(thread) {
        val fromGame = gamePicture && App.playing != null
        val source = (if (fromGame) game() else null) ?: sample
        val key = "${effect.name}|$unlit|${if (source === sample) "sample" else "game${gameShot?.first}"}"
        kept.get(key)?.let { return@withContext it }
        val drawn = runCatching { if (effect == ScreenEffect.None) Bitmap.createScaledBitmap(source, WIDTH, HEIGHT, false) else render(effect, source, unlit) }.getOrNull()
        drawn?.asImageBitmap()?.also { kept.put(key, it) }
    }

    // ---- OpenGL ES 3, on this object's own thread ------------------------------------------------------------------

    private var display: EGLDisplay? = null
    private var context: EGLContext? = null
    private var surface: EGLSurface? = null
    private val programs = HashMap<Int, Int>()

    private const val CORNERS = """#version 300 es
uniform int turn;
out vec2 at;
void main() {
    vec2 p = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    at = vec2(p.x, 1.0 - p.y);
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}"""

    private fun ready(): Boolean {
        if (context != null) return true
        val shown = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(shown, version, 0, version, 1)) return false
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40 /* EGL_OPENGL_ES3_BIT_KHR */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE)
        if (!EGL14.eglChooseConfig(shown, wanted, 0, configs, 0, 1, count, 0) || count[0] == 0) return false
        val made = EGL14.eglCreateContext(shown, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (made == null || made == EGL14.EGL_NO_CONTEXT) return false
        val place = EGL14.eglCreatePbufferSurface(shown, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        if (!EGL14.eglMakeCurrent(shown, place, place, made)) return false
        display = shown; context = made; surface = place
        return true
    }

    private fun shader(kind: Int, source: String): Int {
        val id = GLES30.glCreateShader(kind)
        GLES30.glShaderSource(id, source)
        GLES30.glCompileShader(id)
        val done = IntArray(1)
        GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, done, 0)
        check(done[0] != 0) { GLES30.glGetShaderInfoLog(id) }
        return id
    }

    private fun program(which: Int): Int = programs.getOrPut(which) {
        val source = Native.effectSource(which) ?: error("no effect $which")
        val id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, shader(GLES30.GL_VERTEX_SHADER, CORNERS))
        GLES30.glAttachShader(id, shader(GLES30.GL_FRAGMENT_SHADER, source))
        GLES30.glLinkProgram(id)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, linked, 0)
        check(linked[0] != 0) { GLES30.glGetProgramInfoLog(id) }
        id
    }

    private fun render(effect: ScreenEffect, picture: Bitmap, unlit: Boolean): Bitmap? {
        if (!ready()) return null
        val ids = IntArray(2)
        GLES30.glGenTextures(2, ids, 0)
        val (input, output) = ids
        val frame = IntArray(1)
        try {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, input)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, picture, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, output)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, WIDTH, HEIGHT, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glGenFramebuffers(1, frame, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame[0])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, output, 0)
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) return null
            GLES30.glViewport(0, 0, WIDTH, HEIGHT)
            GLES30.glClearColor(0f, 0f, 0f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            val program = program(effect.ordinal)
            GLES30.glUseProgram(program)
            fun at(name: String) = GLES30.glGetUniformLocation(program, name)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, input)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, input)
            GLES30.glUniform1i(at("picture"), 0)
            GLES30.glUniform1i(at("before"), 1)
            GLES30.glUniform2f(at("grid"), picture.width.toFloat(), picture.height.toFloat())
            GLES30.glUniform2f(at("outputSize"), WIDTH.toFloat(), HEIGHT.toFloat())
            GLES30.glUniform1i(at("turn"), 0)
            GLES30.glUniform1i(at("swapped"), 0)
            GLES30.glUniform1i(at("unlit"), if (unlit) 1 else 0)
            GLES30.glUniform1i(at("flipped"), 0)
            GLES30.glUniform2f(at("part"), 1f, 1f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            val pixels = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, WIDTH, HEIGHT, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            val upsideDown = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
            // OpenGL's first row is the lowest.
            return Bitmap.createBitmap(upsideDown, 0, 0, WIDTH, HEIGHT, Matrix().apply { preScale(1f, -1f) }, false)
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            if (frame[0] != 0) GLES30.glDeleteFramebuffers(1, frame, 0)
            GLES30.glDeleteTextures(2, ids, 0)
        }
    }
}

/** One effect's preview, for its row in the list. `handheld`: the console is a Game Boy, whose screen is unlit. */
@Composable
fun EffectPreview(effect: ScreenEffect?, unlit: Boolean = false) {
    val shown = effect ?: ScreenEffect.None
    val picture by produceState<ImageBitmap?>(null, shown, unlit, EffectPictures.gamePicture) { value = EffectPictures.picture(shown, unlit) }
    Box(Modifier.size(72.dp, 54.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
        picture?.let { Image(it, null, Modifier.size(72.dp, 54.dp), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Low) }
    }
}
