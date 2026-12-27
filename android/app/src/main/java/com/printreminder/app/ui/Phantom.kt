package com.printreminder.app.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.printreminder.app.Fonts
import com.printreminder.app.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/*
 * The Persona 5 look: a homage drawn entirely in code, with no game artwork, fonts or logos.
 *
 * What it borrows, from Atlus's CEDEC 2017 talk and fans' catalogues of the menus:
 * - red, black, white and grey only, so that red stays distinctive
 * - ransom-note headings; everything you have to read stays plain and level
 * - a white line across the middle that leads the eye when a menu opens
 * - each menu has its own transition: rotating wipes, horizontal wipes, and breaking glass for the system menu
 */

const val P5 = "p5"
val LocalP5 = staticCompositionLocalOf { false }

val P5Red = Color(0xFFC8000F)
private val DeepRed = Color(0xFF9C000B)
private val Ink = Color(0xFF0A0A0A)

// --- shapes ---

private fun polygon(a: Offset, b: Offset, c: Offset, d: Offset? = null) = Path().apply {
    moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); if (d != null) lineTo(d.x, d.y); close()
}

private fun star(center: Offset, radius: Float, turn: Float, inner: Float = 0.46f) = Path().apply {
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) radius else radius * inner
        val a = (turn - 90 + i * 36) * PI.toFloat() / 180
        val x = center.x + cos(a) * r; val y = center.y + sin(a) * r
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/** A hand-cut box: crooked corners and an uneven rim. The same [seed] always gives the same cut, and content is never clipped. */
fun Modifier.jag(fill: Color, rim: Color, seed: Int, cut: Dp = 6.dp, rimWidth: Dp = 2.5.dp) = drawWithCache {
    val r = Random(seed)
    val cx = cut.toPx(); val cy = minOf(cx, size.height * 0.1f); val w = size.width; val h = size.height
    fun x() = r.nextFloat() * cx
    fun y() = r.nextFloat() * cy
    val c = arrayOf(Offset(x(), y()), Offset(w - x(), y()), Offset(w - x(), h - y()), Offset(x(), h - y()))
    fun out() = rimWidth.toPx() * (0.7f + r.nextFloat() * 1.5f)
    val outer = polygon(c[0] + Offset(-out(), -out()), c[1] + Offset(out(), -out()), c[2] + Offset(out(), out()), c[3] + Offset(-out(), out()))
    val inner = polygon(c[0], c[1], c[2], c[3])
    onDrawBehind { drawPath(outer, rim); drawPath(inner, fill) }
}

/** The plus button. */
fun Modifier.starButton(turn: () -> Float) = drawBehind {
    val r = size.minDimension * 0.68f; val at = center + Offset(0f, size.height * 0.04f)
    drawPath(star(at, r * 1.16f, turn(), 0.56f), Color.White)
    drawPath(star(at, r, turn(), 0.56f), P5Red)
}

// --- idle motion ---

/** False when the user turned animations off in the phone's accessibility settings. */
@Composable
fun motionAllowed(): Boolean {
    val c = LocalContext.current
    return remember { Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
}

/** Counts up in steps, like animation drawn on twos. Read it only while drawing, so nothing recomposes. */
@Composable
fun beat(everyMs: Long, on: Boolean): State<Int> {
    val moving = on && motionAllowed()
    return produceState(0, moving) { while (moving) { delay(everyMs); value++ } }
}

/** Red page with halftone dots and slowly turning striped stars. */
@Composable
fun BoxScope.P5Backdrop() {
    Canvas(Modifier.matchParentSize().graphicsLayer()) {
        drawRect(P5Red)
        val step = 13.dp.toPx()
        var row = 0
        var y = size.height * 0.45f
        while (y < size.height + step) {
            val grow = (y / size.height - 0.45f) / 0.55f
            var x = if (row % 2 == 0) 0f else step / 2
            while (x < size.width + step) { drawCircle(DeepRed, step * 0.46f * grow * (1 - 0.6f * x / size.width), Offset(x, y)); x += step }
            y += step / 2; row++
        }
        drawPath(polygon(Offset(0f, size.height * 0.86f), Offset(size.width, size.height * 0.95f), Offset(size.width, size.height), Offset(0f, size.height)), Ink)
    }
    val beat = beat(110, true)
    Canvas(Modifier.matchParentSize().graphicsLayer(clip = true)) {
        fun striped(at: Offset, r: Float, turn: Float) = (6 downTo 1).forEach { drawPath(star(at, r * it / 6f, turn), if (it % 2 == 0) DeepRed else P5Red) }
        striped(Offset(size.width * 0.9f, size.height * 0.13f), size.width * 0.52f, beat.value * 0.9f)
        striped(Offset(size.width * 0.02f, size.height * 0.62f), size.width * 0.4f, 20 - beat.value * 0.6f)
    }
}

// --- entrances ---

/** Hands out the order in which things on a new screen arrive. */
class Arrivals { private val born = System.nanoTime(); private var n = 0; fun next() = n++; val open get() = System.nanoTime() - born < 700_000_000 }
val LocalArrivals = staticCompositionLocalOf<Arrivals?> { null }

/** Slides in from alternating sides, slightly turned, and overshoots before it settles. Only on arrival, never while scrolling. */
@Composable
fun Modifier.arrive(always: Boolean = false): Modifier {
    if (!LocalP5.current) return this
    val a = LocalArrivals.current
    val order = remember { if (always) 0 else if (a != null && a.open) a.next() else -1 }
    if (order < 0) return this
    val off = remember { Animatable(1f) }
    LaunchedEffect(Unit) { delay(if (always) 0L else 110L + minOf(order, 9) * 38L); off.animateTo(0f, spring(0.56f, 520f)) }
    val side = if (order % 2 == 0) 1 else -1
    return graphicsLayer { translationX = off.value * side * size.width * 0.55f; rotationZ = off.value * side * 7f }
}

/** Drops in spinning and lands in a pose, as the menu models do. */
@Composable
fun Modifier.spinIn(): Modifier {
    if (!LocalP5.current) return this
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, spring(0.6f, 260f)) }
    return graphicsLayer { val v = p.value; rotationZ = (1 - v) * -200f - 1.5f * v; val s = 0.15f + 0.85f * v; scaleX = s; scaleY = s }
}

// --- ransom-note headings ---

private class Letter(val text: String, val face: Typeface, val scale: Float, val tilt: Float, val lift: Float, val box: Int, val seed: Int)

/** A heading cut from different magazines. Shrinks to fit, and reads as one normal heading to screen readers. */
@Composable
fun Ransom(text: String, modifier: Modifier = Modifier, height: Dp = 48.dp) {
    val c = LocalContext.current
    val letters = remember(text) {
        val faces = listOf(Fonts.load(c, Fonts.TICKET), Typeface.create("sans-serif-black", Typeface.NORMAL), Typeface.create(Typeface.SERIF, Typeface.BOLD), Typeface.create("sans-serif-condensed", Typeface.BOLD))
        val r = Random(text.hashCode())
        var last = -1
        text.mapIndexed { i, ch ->
            // Never the same treatment twice in a row: 0 bare white, 1 black on white, 2 white on black.
            var box = if (i == 0) 1 else r.nextInt(3); if (box == last) box = (box + 1) % 3; last = box
            Letter(if (r.nextInt(4) == 0) ch.lowercase() else ch.uppercase(), faces[r.nextInt(faces.size)], if (i == 0) 1.25f else 0.86f + r.nextFloat() * 0.3f, (r.nextFloat() - 0.5f) * 15f, (r.nextFloat() - 0.5f) * 0.12f, box, r.nextInt())
        }
    }
    val t = remember(text) { Animatable(0f) }
    LaunchedEffect(text) { t.animateTo(1f, tween(360 + letters.size * 28, easing = LinearEasing)) }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    Canvas(modifier.height(height).clearAndSetSemantics { contentDescription = text; heading() }) {
        val gap = 3.dp.toPx()
        fun widths(size: Float) = letters.map { l -> if (l.text.isBlank()) size * 0.35f else { paint.typeface = l.face; paint.textSize = size * l.scale; paint.measureText(l.text) + size * 0.3f } }
        var size = this.size.height * 0.6f
        var w = widths(size)
        val total = w.sum() + gap * w.size
        if (total > this.size.width) { size *= this.size.width / total; w = widths(size) }
        var x = 0f
        val ms = t.value * (360 + letters.size * 28)
        letters.forEachIndexed { i, l ->
            val mid = Offset(x + w[i] / 2, this.size.height * (0.5f + l.lift))
            x += w[i] + gap
            if (l.text.isBlank()) return@forEachIndexed
            val v = ((ms - i * 28) / 260f).coerceIn(0f, 1f)
            if (v == 0f) return@forEachIndexed
            val pop = backOut(v)
            withTransform({ translate(mid.x, mid.y); rotate(l.tilt + (1 - pop) * 70f, Offset.Zero); scale(pop, pop, Offset.Zero) }) {
                val s = size * l.scale; val r = Random(l.seed); val hw = w[i] / 2; val hh = s * 0.62f
                fun j() = (r.nextFloat() - 0.5f) * s * 0.16f
                val quad = polygon(Offset(-hw + j(), -hh + j()), Offset(hw + j(), -hh + j()), Offset(hw + j(), hh + j()), Offset(-hw + j(), hh + j()))
                if (l.box > 0) drawPath(quad, if (l.box == 1) Color.White else Ink)
                paint.typeface = l.face; paint.textSize = s; paint.color = if (l.box == 1) 0xFF0A0A0A.toInt() else 0xFFFFFFFF.toInt()
                val m = android.graphics.Rect().also { paint.getTextBounds(l.text, 0, 1, it) }
                drawContext.canvas.nativeCanvas.apply {
                    if (l.box == 0) { paint.setShadowLayer(0.01f, s * 0.07f, s * 0.07f, 0xFF0A0A0A.toInt()) } else paint.clearShadowLayer()
                    drawText(l.text, -m.exactCenterX(), -m.exactCenterY(), paint)
                }
            }
        }
    }
}

private fun backOut(t: Float): Float { val c = 2.1f; val u = t - 1; return 1 + (c + 1) * u * u * u + c * u * u }

// --- transitions between screens ---

data class Route(val screen: Screen, val ticket: String?)

private enum class Wipe(val ms: Int) { CLOCKWISE(480), COUNTER(480), LEFT(440), RIGHT(440), SHATTER(680), SLASH(580) }

/** Which menu each screen stands in for, and so how it opens. */
private fun wipeFor(from: Route, to: Route) = when {
    to.ticket != null -> Wipe.LEFT
    from.ticket != null && to.screen == Screen.BACKLOG -> Wipe.RIGHT
    else -> when (to.screen) {
        Screen.HOME -> Wipe.SLASH        // main menu: the white line, then it opens
        Screen.BACKLOG -> Wipe.COUNTER   // Item
        Screen.PRINTER -> Wipe.CLOCKWISE // Equip
        Screen.CALENDAR -> Wipe.LEFT     // Calendar
        Screen.SETTINGS -> Wipe.SHATTER  // System
    }
}

/**
 * Shows [route] and plays its transition. The outgoing screen becomes a picture that is cut up on top,
 * so the new screen is already there and takes taps from the first frame.
 */
@Composable
fun P5Stage(route: Route, modifier: Modifier = Modifier, content: @Composable (Route) -> Unit) {
    var shown by remember { mutableStateOf(route) }
    var old by remember { mutableStateOf<ImageBitmap?>(null) }
    var wipe by remember { mutableStateOf(Wipe.SLASH) }
    val p = remember { Animatable(0f) }
    val layer = rememberGraphicsLayer()
    val motion = motionAllowed()
    LaunchedEffect(route) {
        // Switched back before the new screen came up: drop whatever was still playing.
        if (route == shown) { old = null; return@LaunchedEffect }
        val picture = if (!motion) null else try { layer.toImageBitmap() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        wipe = wipeFor(shown, route)
        p.snapTo(0f)
        old = picture
        shown = route
        if (picture != null) p.animateTo(1f, tween(wipe.ms, easing = LinearEasing))
        old = null
    }
    Box(modifier) {
        Box(Modifier.fillMaxSize().drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }) {
            P5Backdrop()
            key(shown) { CompositionLocalProvider(LocalArrivals provides remember { Arrivals() }) { content(shown) } }
        }
        old?.let { img -> Canvas(Modifier.matchParentSize()) { transition(wipe, p.value, img) } }
    }
}

private val Swing = CubicBezierEasing(0.55f, 0f, 0.15f, 1f)
private val Away = CubicBezierEasing(0.5f, 0f, 0.9f, 0.6f)

private fun DrawScope.transition(kind: Wipe, p: Float, img: ImageBitmap) = when (kind) {
    Wipe.CLOCKWISE -> rotating(p, img, 1)
    Wipe.COUNTER -> rotating(p, img, -1)
    Wipe.LEFT -> sliding(p, img, false)
    Wipe.RIGHT -> sliding(p, img, true)
    Wipe.SHATTER -> shatter(p, img)
    Wipe.SLASH -> slash(p, img)
}

/** Blades swing around a bottom corner like a fan: white edge first, then black, red and black, with a striped star riding along. */
private fun DrawScope.rotating(p: Float, img: ImageBitmap, dir: Int) {
    val far = hypot(size.width, size.height) * 2.6f
    val hub = Offset(if (dir > 0) -size.width * 0.12f else size.width * 1.12f, size.height * 1.04f)
    // Angles from straight up, growing in the direction of travel.
    fun ray(deg: Float, from: Offset = hub): Offset { val a = (-90 + dir * deg) * PI.toFloat() / 180; return from + Offset(cos(a), sin(a)) * far }
    fun edge(lag: Float) = -8f + 116f * Swing.transform(((p - lag) / 0.74f).coerceIn(0f, 1f))
    val e = floatArrayOf(edge(0f), edge(0.02f), edge(0.10f), edge(0.18f), edge(0.21f), edge(0.26f))
    clipPath(polygon(hub, ray(e[0]), ray(130f))) { drawImage(img) }
    fun blade(a: Int, b: Int, c: Color, shift: Float) { if (e[a] - e[b] > 0.05f) hub.plus(Offset(dir * shift * size.width, 0f)).let { h -> drawPath(polygon(h, ray(e[b], hub), ray(e[a], hub)), c) } }
    blade(1, 5, Ink, 0f)
    blade(0, 1, Color.White, 0f)
    blade(2, 3, P5Red, 0.1f)
    blade(4, 5, Color.White, 0.06f)
    val mid = (e[1] + e[2]) / 2
    val a = (-90 + dir * mid) * PI.toFloat() / 180
    val at = hub + Offset(cos(a), sin(a)) * (size.height * 0.62f)
    stripedStar(at, size.width * 0.2f * sin(p * PI.toFloat()), dir * p * 260)
}

/** Slanted slabs race across, each a little behind the one before. */
private fun DrawScope.sliding(p: Float, img: ImageBitmap, mirrored: Boolean) {
    val w = size.width; val h = size.height
    val slant = floatArrayOf(0.16f, 0.2f, 0.12f, 0.24f, 0.15f, 0.19f)
    val lag = floatArrayOf(0f, 0.03f, 0.13f, 0.17f, 0.27f, 0.3f)
    fun x(i: Int): Float { val s = w * 0.26f; val v = w + s - (w + 2 * s) * Swing.transform(((p - lag[i]) / 0.7f).coerceIn(0f, 1f)); return v }
    fun top(i: Int) = Offset(x(i) + w * slant[i], 0f).let { if (mirrored) Offset(w - it.x, 0f) else it }
    fun low(i: Int) = Offset(x(i) - w * slant[i], h).let { if (mirrored) Offset(w - it.x, h) else it }
    val side = if (mirrored) w * 3 else -w * 2
    clipPath(polygon(Offset(side, 0f), top(0), low(0), Offset(side, h))) { drawImage(img) }
    fun slab(a: Int, b: Int, c: Color) = drawPath(polygon(top(a), top(b), low(b), low(a)), c)
    slab(0, 1, Color.White); slab(1, 2, Ink); slab(2, 3, Color.White); slab(3, 4, P5Red); slab(4, 5, Ink)
    val at = (top(1) + low(2)) / 2f
    stripedStar(at.copy(y = h * 0.4f), w * 0.17f * sin(p * PI.toFloat()), (if (mirrored) 1 else -1) * p * 300)
}

private fun DrawScope.stripedStar(at: Offset, r: Float, turn: Float) {
    if (r < 1f) return
    for (i in 5 downTo 1) drawPath(star(at, r * i / 5f, turn), if (i % 2 == 1) Color.White else P5Red)
}

/** The old screen cracks from a point of impact, then the pieces burst outward and fall. */
private fun DrawScope.shatter(p: Float, img: ImageBitmap) {
    val hit = Offset(size.width * 0.56f, size.height * 0.4f)
    val far = hypot(size.width, size.height)
    val r = Random(5)
    val n = 11
    val angle = FloatArray(n) { (it + (r.nextFloat() - 0.5f) * 0.6f) * 2 * PI.toFloat() / n }
    val ring = Array(n) { floatArrayOf(size.width * (0.16f + r.nextFloat() * 0.14f), size.width * (0.5f + r.nextFloat() * 0.25f), far * 1.3f) }
    fun at(i: Int, k: Int) = if (k < 0) hit else hit + Offset(cos(angle[i % n]), sin(angle[i % n])) * ring[i % n][k]
    val crack = 0.17f
    if (p < crack) {
        val g = p / crack
        // A small jolt, then lines run out from the impact.
        withTransform({ rotate(if (g < 0.5f) 0.7f else -0.5f, hit); scale(1.02f, 1.02f, hit) }) { drawImage(img) }
        for (i in 0 until n) {
            drawLine(Color.White, hit, hit + (at(i, 2) - hit) * g, 2.dp.toPx())
            for (k in 0..1) if (g > 0.3f + k * 0.3f) drawLine(Color.White, at(i, k), at(i + 1, k), 1.5.dp.toPx())
        }
        return
    }
    val t = (p - crack) / (1 - crack)
    for (k in 2 downTo 0) for (i in 0 until n) {
        val piece = if (k == 0) polygon(hit, at(i, 0), at(i + 1, 0)) else polygon(at(i, k - 1), at(i, k), at(i + 1, k), at(i + 1, k - 1))
        val a = angle[i] + PI.toFloat() / n
        val s = Random(i * 7 + k)
        val push = far * (0.25f + s.nextFloat() * 0.35f) * t
        val fall = size.height * (1.7f + s.nextFloat() * 0.7f) * t * t
        val c = hit + Offset(cos(a), sin(a)) * (ring[i][minOf(k, 1)] * 0.8f)
        withTransform({
            translate(cos(a) * push, sin(a) * push + fall)
            rotate((s.nextFloat() - 0.5f) * 260 * t, c)
            // Toward the viewer.
            val z = 1 + t * (0.2f + s.nextFloat() * 0.5f); scale(z, z, c)
        }) {
            clipPath(piece) { drawImage(img); if (s.nextInt(3) == 0) drawRect(if (s.nextBoolean()) Color.White else Ink, alpha = minOf(0.55f, t * 3)) }
            drawPath(piece, Color.White, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Miter))
        }
    }
}

/** A white line cuts the screen in two, the halves fly apart, and the new screen opens through a growing star. */
private fun DrawScope.slash(p: Float, img: ImageBitmap) {
    val w = size.width; val h = size.height
    val a = Offset(-w * 0.05f, h * 0.6f); val b = Offset(w * 1.05f, h * 0.36f)
    val cut = 0.2f
    if (p < cut) {
        drawImage(img)
        val g = Swing.transform(p / cut)
        val tip = a + (b - a) * g
        val fat = Offset(0f, 9.dp.toPx())
        drawPath(polygon(a, a + (tip - a) * 0.55f - fat, tip, a + (tip - a) * 0.5f + fat), Color.White)
        return
    }
    val t = (p - cut) / (1 - cut)
    val hole = star(Offset(w / 2, h * 0.47f), hypot(w, h) * 1.35f * Away.transform(t), t * 50, 0.5f)
    val cover = Path.combine(PathOperation.Difference, Path().apply { addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, Size(w, h))) }, hole)
    drawPath(cover, Ink)
    clipPath(cover) {
        drawPath(hole, P5Red, style = Stroke(56.dp.toPx(), join = StrokeJoin.Miter))
        drawPath(hole, Color.White, style = Stroke(14.dp.toPx(), join = StrokeJoin.Miter))
    }
    val v = CubicBezierEasing(0.3f, 0f, 0.6f, 1f).transform((t / 0.72f).coerceAtMost(1f))
    if (v >= 1f) return
    fun half(sign: Int, piece: Path) = withTransform({ translate(sign * w * 0.35f * v, sign * h * 0.78f * v); rotate(sign * 11f * v, center) }) {
        clipPath(piece) { drawImage(img) }
        drawLine(Color.White, a, b, 6.dp.toPx())
    }
    half(-1, polygon(a, b, Offset(w * 1.05f, -h), Offset(-w * 0.05f, -h)))
    half(1, polygon(a, b, Offset(w * 1.05f, h * 2), Offset(-w * 0.05f, h * 2)))
}
