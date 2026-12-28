package org.un1box.android

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The original iPhone as a solid: the phone this app draws when a 3D model is asked for.
 *
 * Every other device in this package is a stack of flat layers, exact from the front and impossible from anywhere
 * else. The 2G is the one whose *back* is the recognisable part -- bead-blasted aluminium, the black plastic foot,
 * the polished band curling from the glass round onto the back, the apple over the wordmark -- so it is a real body:
 * the edge's own profile, swept round a rounded rectangle, with every surface kept as a polygon, turned by a finger.
 *
 * **The drawing is a depth sort, not a pile of layers.** Each surface is a polygon in millimetres; every frame each
 * one is turned, back faces are dropped, and the rest are painted from the far side to the near one. That is what
 * makes the phone opaque: the band cannot show through the glass, a button cannot be painted behind the edge it sits
 * on, and a back cannot appear in front of a front. The earlier version painted whole parts in a fixed order and that
 * is exactly why it looked see-through.
 *
 * Buttons, the Home ring, the earpiece, the apple and the print are *part of that mesh* -- buttons are closed solids
 * buried in the body, decals lie a hundredth of a millimetre proud of the face they belong to -- so they cannot come
 * loose from the phone, and the same polygons answer the hit tests.
 *
 * The numbers are the hardware's: 61 x 115 x 11.6 mm, a 9.5 mm corner, 2.45 mm of polished band round the glass, the
 * black foot starting 79 mm down. The panel, the earpiece and the Home button come from [DeviceSkin], so the model and
 * the flat drawing cannot drift apart.
 *
 * Only the 2G has a model ([hasModel]); another device needs its own numbers, not a stretch of these.
 */
internal object IphoneModel3D {
    const val WIDTH = 61f
    const val HEIGHT = 115f
    const val THICKNESS = 11.6f
    const val CORNER = 9.5f
    const val HALF = THICKNESS / 2f
    /** The plastic foot: everything on the body below this line is the black foot, above it is band and aluminium. */
    const val SEAM = 79f
    /** The distance from the eye to the phone, in millimetres. Weak on purpose: a product shot, not a fisheye. */
    const val DEPTH = 430f
    const val YAW_PER_DP = 0.55f
    const val PITCH_PER_DP = 0.38f
    const val PITCH_LIMIT = 62f

    /** How many steps round a corner and along a straight edge; the band's rounding lives in these. */
    private const val ARC = 7
    private const val EDGE = 4
    /** Buttons are small: fewer steps round their ends, or the mesh spends its frame on a button's shoulder. */
    private const val BUTTON_ARC = 4

    /**
     * The edge, as (inset from the widest measure, height across the phone), from the glass round to the back.
     * 2.45 mm of polished band, the widest run in the middle, then the back's own shoulder in to the plate.
     */
    val PROFILE = listOf(
        2.45f to 5.80f, 2.10f to 5.72f, 1.65f to 5.52f, 1.15f to 5.20f, 0.65f to 4.72f,
        0.28f to 4.15f, 0.08f to 3.55f, 0.00f to 3.00f, 0.00f to -3.20f, 0.10f to -4.00f,
        0.45f to -4.75f, 1.00f to -5.35f, 1.60f to -5.80f,
    )
    /** The front glass's edge and the back plate's edge, both as insets from the widest measure. */
    const val GLASS_INSET = 2.45f
    const val BACK_INSET = 1.60f

    val GLASS_TOP = Color(0xFF262933)
    val GLASS_MID = Color(0xFF0A0B0F)
    val ALU_TOP = Color(0xFFE2E4E9)
    val ALU_BOT = Color(0xFF9A9DA4)
    val FOOT_TOP = Color(0xFF26282E)
    val FOOT_BOT = Color(0xFF0F1013)
    val INK = Color(0xFF33363C)
    val WELL = Color(0xFF131418)
    val SLIT = Color(0xFF0B0C10)
    val SLIT_DEEP = Color(0xFF020203)
    val GLINT = Color(0xFFBFC6D4)
    val CHROME = listOf(Color(0xFFFDFDFF), Color(0xFFA7AAB1), Color(0xFF3A3C43))
    val BUTTON_FACE = Color(0xFF22232A)
    val BUTTON_EDGE = Color(0xFF121319)

    private val LIGHT = V3(-0.38f, -0.52f, 0.76f).unit()
    private val HALF_V = (LIGHT + V3(0f, 0f, 1f)).unit()

    /** The 2G and its CDMA twin are the only boards with these numbers behind them. */
    fun hasModel(board: String?): Boolean {
        if (board == null) return false
        return board.startsWith("m68") || board.startsWith("n45")
    }

    data class V3(val x: Float, val y: Float, val z: Float) {
        operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
        operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
        operator fun times(k: Float) = V3(x * k, y * k, z * k)
        fun dot(o: V3) = x * o.x + y * o.y + z * o.z
        fun unit(): V3 {
            val n = sqrt(x * x + y * y + z * z)
            return if (n < 1e-6f) V3(0f, 0f, 1f) else V3(x / n, y / n, z / n)
        }
    }

    /** Which way a polygon faces: Newell's normal, so a slightly bent quad still gets one honest answer. */
    fun normal(points: List<V3>): V3 {
        var nx = 0f
        var ny = 0f
        var nz = 0f
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            nx += (a.y - b.y) * (a.z + b.z)
            ny += (a.z - b.z) * (a.x + b.x)
            nz += (a.x - b.x) * (a.y + b.y)
        }
        return V3(nx, ny, nz).unit()
    }

    /**
     * The camera: turn the body, then look at it from [DEPTH] millimetres away. Not a matrix on purpose -- the
     * whole thing has to agree with the panel's placement to the pixel, and one formula does that best.
     */
    class Camera(val yaw: Float, val pitch: Float, val scale: Float, val origin: Offset) {
        private val cy = cos(Math.toRadians(yaw.toDouble())).toFloat()
        private val sy = sin(Math.toRadians(yaw.toDouble())).toFloat()
        private val cp = cos(Math.toRadians(pitch.toDouble())).toFloat()
        private val sp = sin(Math.toRadians(pitch.toDouble())).toFloat()

        fun turn(p: V3): V3 {
            val x = p.x * cy + p.z * sy
            val z = -p.x * sy + p.z * cy
            return V3(x, p.y * cp - z * sp, p.y * sp + z * cp)
        }

        fun project(p: V3): Offset {
            val v = turn(p)
            val f = DEPTH / (DEPTH - (v.z - HALF))
            return Offset(origin.x + v.x * f * scale, origin.y + v.y * f * scale)
        }

        fun project(x: Float, y: Float, z: Float): Offset = project(V3(x, y, z))

        fun visible(n: V3): Boolean = turn(n).z > 0f

        fun diffuse(n: V3): Float {
            val v = turn(n)
            return max(0f, v.dot(LIGHT))
        }

        fun specular(n: V3): Float {
            val v = turn(n)
            val d = v.dot(HALF_V)
            return if (d <= 0f) 0f else d.pow(34)
        }
    }

    // Materials, as the shading they get rather than as names.
    const val MAT_GLASS = 0
    const val MAT_ALU = 1
    const val MAT_CHROME = 2
    const val MAT_PLASTIC = 3
    const val MAT_INK = 4
    const val MAT_WELL = 5
    const val MAT_SLIT = 6
    const val MAT_BUTTON = 7
    const val MAT_BUTTON_BEVEL = 8
    const val MAT_BUTTON_EDGE = 9
    const val MAT_GLINT = 10
    const val MAT_NONE = 11

    /**
     * One surface of the body. [hit] is the hardware button this polygon answers a press for (-1 for none): the same
     * geometry is drawn and pressed, so a button cannot be somewhere other than where it looks.
     */
    class Poly(
        val pts: List<V3>,
        val mat: Int,
        val hit: Int = -1,
        val stroke: Color? = null,
        val strokeMm: Float = 0f,
    ) {
        val normal: V3 = IphoneModel3D.normal(pts)
        val centre: V3 = pts.reduce { a, b -> a + b } * (1f / pts.size.toFloat())
        var depth: Float = 0f
        var y0: Float = 0f
        var y1: Float = 0f
    }

    // ---- laying the phone out in millimetres ----

    private fun at(mmX: Float, mmY: Float, z: Float) = V3(mmX - WIDTH / 2f, mmY - HEIGHT / 2f, z)

    private fun emit(out: MutableList<Poly>, pts: List<V3>, mat: Int, hint: V3, hit: Int = -1,
                     stroke: Color? = null, strokeMm: Float = 0f) {
        if (normal(pts).dot(hint) < 0f) out.add(Poly(pts.asReversed(), mat, hit, stroke, strokeMm))
        else out.add(Poly(pts, mat, hit, stroke, strokeMm))
    }

    private fun loopAt(inset: Float): List<Pair<Float, Float>> {
        val x0 = inset
        val x1 = WIDTH - inset
        val y0 = inset
        val y1 = HEIGHT - inset
        val r = max(0.05f, CORNER - inset)
        val ys = (0 until EDGE).map { y0 + r + (y1 - r - (y0 + r)) * it / (EDGE - 1f) }.plus(SEAM).sorted()
        val xs = (0 until EDGE).map { x1 - r - (x1 - r - (x0 + r)) * it / (EDGE - 1f) }.sortedDescending()
        val pts = ArrayList<Pair<Float, Float>>(4 * ARC + 2 * EDGE + 2)
        for (y in ys) pts.add(x1 to y)
        for (k in 1..ARC) {
            val a = Math.toRadians(90.0 * k / ARC)
            pts.add((x1 - r + r * cos(a).toFloat()) to (y1 - r + r * sin(a).toFloat()))
        }
        for (x in xs) pts.add(x to y1)
        for (k in 1..ARC) {
            val a = Math.toRadians(90.0 + 90.0 * k / ARC)
            pts.add((x0 + r + r * cos(a).toFloat()) to (y1 - r + r * sin(a).toFloat()))
        }
        for (y in ys.sortedDescending()) pts.add(x0 to y)
        for (k in 1..ARC) {
            val a = Math.toRadians(180.0 + 90.0 * k / ARC)
            pts.add((x0 + r + r * cos(a).toFloat()) to (y0 + r + r * sin(a).toFloat()))
        }
        for (x in xs.sorted()) pts.add(x to y0)
        for (k in 1 until ARC) {
            val a = Math.toRadians(270.0 + 90.0 * k / ARC)
            pts.add((x1 - r + r * cos(a).toFloat()) to (y0 + r + r * sin(a).toFloat()))
        }
        return pts
    }

    /** The body's own outline at its widest: what "on the phone" means for a tap. */
    fun outline(inset: Float = 0f, z: Float = 0f): List<V3> = loopAt(inset).map { (x, y) -> at(x, y, z) }

    private fun disc(mmX: Float, mmY: Float, radius: Float, z: Float, steps: Int = 26): List<V3> =
        (0 until steps).map {
            val a = Math.toRadians(360.0 * it / steps)
            at(mmX + radius * cos(a).toFloat(), mmY + radius * sin(a).toFloat(), z)
        }

    private fun pill(mmX: Float, mmY: Float, w: Float, h: Float, z: Float, steps: Int = 10): List<V3> {
        val r = h / 2f
        val pts = ArrayList<V3>(2 * steps + 2)
        for (k in 0..steps) {
            val a = Math.toRadians(-90.0 + 180.0 * k / steps)
            pts.add(at(mmX + w / 2f - r + r * cos(a).toFloat(), mmY + r * sin(a).toFloat(), z))
        }
        for (k in 0..steps) {
            val a = Math.toRadians(90.0 + 180.0 * k / steps)
            pts.add(at(mmX - w / 2f + r + r * cos(a).toFloat(), mmY + r * sin(a).toFloat(), z))
        }
        return pts
    }

    private fun rect(mmX: Float, mmY: Float, w: Float, h: Float, z: Float): List<V3> =
        listOf(at(mmX, mmY, z), at(mmX + w, mmY, z), at(mmX + w, mmY + h, z), at(mmX, mmY + h, z))

    /**
     * The apple: a body with a bite out of its right and a leaf above it. Drawn as one closed outline rather than a
     * circle with a notch -- the bite *is* the logo, and a polygon gets it right at any size.
     */
    private val APPLE = listOf(
        -3.55f to -1.05f, -3.30f to -2.30f, -2.35f to -2.95f, -1.40f to -2.72f, -0.70f to -2.35f,
        0.00f to -2.62f, 0.72f to -2.35f, 1.45f to -2.72f, 2.38f to -2.90f, 3.30f to -2.25f,
        3.55f to -1.00f, 3.40f to 0.45f, 2.95f to 1.75f, 2.20f to 2.55f, 1.35f to 2.85f,
        0.55f to 2.60f, 0.00f to 2.75f, -0.55f to 2.60f, -1.35f to 2.85f, -2.20f to 2.55f,
        -2.95f to 1.75f, -3.40f to 0.45f,
    )
    private val LEAF = listOf(
        0.35f to -3.35f, 1.05f to -3.95f, 1.85f to -4.15f, 1.55f to -3.55f, 0.95f to -3.25f,
    )

    private fun apple(scale: Float, cy: Float, z: Float): List<V3> =
        APPLE.map { (x, y) -> at(WIDTH / 2f + x * scale, cy + y * scale, z) }

    private fun leaf(scale: Float, cy: Float, z: Float): List<V3> =
        LEAF.map { (x, y) -> at(WIDTH / 2f + x * scale, cy + y * scale, z) }

    /**
     * A hardware button: a closed capsule standing proud of one flat face, with its body buried inside the phone so
     * no gap can open between them at any angle. [plane] is the face it sits on; n grows outwards from that face.
     */
    private fun button(out: MutableList<Poly>, plane: Int, u0: Float, u1: Float, v0: Float, v1: Float,
                       protrude: Float = 0.80f, hit: Int = -1) {
        fun point(u: Float, v: Float, n: Float): V3 = when (plane) {
            0 -> at(WIDTH + n, u, v)      // right edge
            1 -> at(-n, u, v)             // left edge
            2 -> at(u, HEIGHT + n, v)     // bottom edge
            else -> at(u, -n, v)          // top edge
        }
        fun ringFor(inset: Float, n: Float): List<V3> {
            val r = ((v1 - v0) / 2f - inset).coerceAtLeast(0.05f)
            val n4 = BUTTON_ARC
            val pts = ArrayList<V3>(4 * n4)
            val uu0 = u0 + inset
            val uu1 = u1 - inset
            val vv0 = v0 + inset
            val vv1 = v1 - inset
            for (k in 0..n4) {
                val a = Math.toRadians(90.0 * k / n4)
                pts.add(point(uu1 - r + r * cos(a).toFloat(), vv1 - r + r * sin(a).toFloat(), n))
            }
            for (k in 0..n4) {
                val a = Math.toRadians(90.0 + 90.0 * k / n4)
                pts.add(point(uu0 + r + r * cos(a).toFloat(), vv1 - r + r * sin(a).toFloat(), n))
            }
            for (k in 0..n4) {
                val a = Math.toRadians(180.0 + 90.0 * k / n4)
                pts.add(point(uu0 + r + r * cos(a).toFloat(), vv0 + r + r * sin(a).toFloat(), n))
            }
            for (k in 1 until n4) {
                val a = Math.toRadians(270.0 + 90.0 * k / n4)
                pts.add(point(uu1 - r + r * cos(a).toFloat(), vv0 + r + r * sin(a).toFloat(), n))
            }
            return pts
        }
        val hint = when (plane) {
            0 -> V3(1f, 0f, 0f)
            1 -> V3(-1f, 0f, 0f)
            2 -> V3(0f, 1f, 0f)
            else -> V3(0f, -1f, 0f)
        }
        val buried = ringFor(0f, -2.4f)
        val rim = ringFor(0f, 0f)
        val bevel = ringFor(0.22f, protrude * 0.58f)
        val cap = ringFor(0.52f, protrude)
        emit(out, cap, MAT_BUTTON, hint, hit)
        for (i in cap.indices) {
            val j = (i + 1) % cap.size
            emit(out, listOf(bevel[i], bevel[j], cap[j], cap[i]), MAT_BUTTON_BEVEL, hint, hit)
            emit(out, listOf(rim[i], rim[j], bevel[j], bevel[i]), MAT_BUTTON_EDGE, hint, hit)
            emit(out, listOf(buried[i], buried[j], rim[j], rim[i]), MAT_BUTTON_EDGE, hint, hit)
        }
    }

    /**
     * The whole phone, as polygons to be sorted every frame. Built once per skin: the geometry does not change, only
     * which way it is facing does.
     */
    fun build(skin: DeviceSkin): List<Poly> {
        val out = ArrayList<Poly>(900)
        val rings = PROFILE.map { (inset, z) -> loopAt(inset).map { (x, y) -> at(x, y, z) } }
        // The side: strips between consecutive cross-sections, band above the seam, plastic below it.
        for (k in 0 until rings.size - 1) {
            val a = rings[k]
            val b = rings[k + 1]
            for (j in a.indices) {
                val jn = (j + 1) % a.size
                val quad = listOf(a[j], a[jn], b[jn], b[j])
                val c = quad.reduce { p, q -> p + q } * 0.25f
                val mat = if (c.y + HEIGHT / 2f > SEAM) MAT_PLASTIC else MAT_CHROME
                emit(out, quad, mat, V3(c.x, c.y, c.z))
            }
        }
        // The face and the back: one polygon each, so the light runs unbroken across them.
        emit(out, rings.first(), MAT_GLASS, V3(0f, 0f, 1f))
        emit(out, rings.last(), MAT_ALU, V3(0f, 0f, -1f))
        val back = rings.last()
        val seamAt = back.withIndex().filter { abs(it.value.y + HEIGHT / 2f - SEAM) < 1e-3f }.map { it.index }
        if (seamAt.size >= 2) {
            val foot = (seamAt.first()..seamAt.last()).map { back[it] - V3(0f, 0f, 0.05f) }
            emit(out, foot, MAT_PLASTIC, V3(0f, 0f, -1f))
        }

        // ---- the back ----
        val bz = -HALF - 0.04f
        val mirrored = { pts: List<V3> -> pts.map { V3(-it.x, it.y, it.z) } }
        emit(out, mirrored(apple(1.55f, 44f, bz)), MAT_INK, V3(0f, 0f, -1f))
        emit(out, mirrored(leaf(1.48f, 44f, bz)), MAT_INK, V3(0f, 0f, -1f))
        // the wordmark, the model line and the small print under the apple
        for ((y, h) in listOf(61.4f to 0.7f, 64.2f to 0.5f, 67.4f to 0.4f, 69.6f to 0.35f, 71.6f to 0.35f)) {
            val half = if (y < 66f) 9.4f else 11.0f
            emit(out, mirrored(rect(WIDTH / 2f - half, y, half * 2f, h, bz)), MAT_INK, V3(0f, 0f, -1f))
        }
        emit(out, mirrored(rect(WIDTH / 2f - 4.9f, 74.2f, 9.8f, 4.4f, bz)), MAT_NONE, V3(0f, 0f, -1f),
            stroke = Color(0xFF6C6F76), strokeMm = 0.35f)
        // the camera: polished ring, black lens, one glint
        emit(out, mirrored(disc(11.6f, 8.6f, 3.35f, bz - 0.02f)), MAT_CHROME, V3(0f, 0f, -1f))
        emit(out, mirrored(disc(11.6f, 8.6f, 2.30f, bz - 0.06f)), MAT_INK, V3(0f, 0f, -1f))
        emit(out, mirrored(disc(10.7f, 7.7f, 0.85f, bz - 0.08f)), MAT_GLINT, V3(0f, 0f, -1f))

        // ---- the front ----
        val fz = HALF + 0.04f
        val homeY = skin.homeCenterY
        val homeR = skin.homeDiameter / 2f
        emit(out, disc(WIDTH / 2f, homeY, homeR, fz), MAT_CHROME, V3(0f, 0f, 1f), hit = GuestButton.HOME)
        emit(out, disc(WIDTH / 2f, homeY, homeR - 0.55f, fz + 0.02f), MAT_WELL, V3(0f, 0f, 1f), hit = GuestButton.HOME)
        // the glyph, as an outline: a square, not a filled block
        emit(out, rect(WIDTH / 2f - 0.95f, homeY - 0.95f, 1.9f, 1.9f, fz + 0.05f), MAT_WELL, V3(0f, 0f, 1f),
            hit = GuestButton.HOME, stroke = Color(0xFF9EA0A8), strokeMm = 0.55f)
        skin.earpiece?.let { slot ->
            emit(out, pill(slot.x, slot.y, slot.width, slot.height, fz), MAT_SLIT, V3(0f, 0f, 1f))
            emit(out, pill(slot.x, slot.y, slot.width - 1.2f, slot.height - 0.9f, fz + 0.02f), MAT_SLIT, V3(0f, 0f, 1f))
        }

        // ---- the buttons ----
        // the mute switch and the two volume buttons on the left edge, sleep/wake on the top edge
        button(out, 1, 27.4f, 33.6f, -1.5f, 1.5f)
        button(out, 1, 38.0f, 44.6f, -1.5f, 1.5f, hit = GuestButton.VOLUME_UP)
        button(out, 1, 45.6f, 52.6f, -1.5f, 1.5f, hit = GuestButton.VOLUME_DOWN)
        val power = skin.power
        val px = power?.first ?: (WIDTH * 0.62f)
        val pw = power?.second ?: (WIDTH * 0.20f)
        button(out, 3, px, px + pw, -1.5f, 1.5f, hit = GuestButton.POWER)
        return out
    }

    /** Which hardware button, if any, is under the finger: the same polygons that were drawn. */
    fun hitTest(camera: Camera, position: Offset, polys: List<Poly>, slop: Float = 0f): Int? {
        var best: Int? = null
        var nearest = -Float.MAX_VALUE
        for (p in polys) {
            if (p.hit < 0) continue
            if (!camera.visible(p.normal)) continue
            val projected = p.pts.map { camera.project(it) }
            if (!contains(projected, position, slop)) continue
            val d = camera.turn(p.centre).z
            if (d > nearest) {
                nearest = d
                best = p.hit
            }
        }
        return best
    }

    /** Is this point on the phone at all? Two taps on the air around it turn it over; two on it do not. */
    fun overBody(camera: Camera, position: Offset): Boolean =
        contains(outline(0f, 0f).map { camera.project(it) }, position, 0f)

    private fun contains(polygon: List<Offset>, p: Offset, slop: Float): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
            j = i
        }
        if (inside || slop <= 0f) return inside
        // a little reach, so a thumb on the very edge of a button still presses it
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[(i + 1) % polygon.size]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
            val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / (len * len)).coerceIn(0f, 1f)
            val qx = a.x + dx * t - p.x
            val qy = a.y + dy * t - p.y
            if (sqrt(qx * qx + qy * qy) <= slop) return true
        }
        return false
    }

}

// ---- shading: one light in a studio, and what each material does with it ----

private fun scale(c: Color, k: Float) = Color(
    (c.red * k).coerceIn(0f, 1f), (c.green * k).coerceIn(0f, 1f), (c.blue * k).coerceIn(0f, 1f), c.alpha)

private fun metal(camera: IphoneModel3D.Camera, normal: IphoneModel3D.V3, chrome: List<Color>, hy: Float): Color {
    val light = chrome.first()
    val mid = chrome.getOrElse(1) { chrome.last() }
    val deep = chrome.last()
    val t = 0.20f + 0.80f * camera.diffuse(normal)
    val base = lerp(lerp(deep, mid, 0.30f + 0.70f * t), light, t * t * 0.30f)
    // the room: brighter above, darker below, so a polished edge reads as polished rather than as grey paint
    val room = scale(base, 1.10f - 0.42f * hy)
    return lerp(room, Color.White, camera.specular(normal) * 0.50f)
}

private fun plastic(camera: IphoneModel3D.Camera, normal: IphoneModel3D.V3, hy: Float, base: Color): Color {
    val t = camera.diffuse(normal)
    val shaded = lerp(lerp(base, Color.Black, 0.30f), lerp(base, Color.White, 0.26f), t)
    return scale(lerp(shaded, Color.White, camera.specular(normal) * 0.10f), 1.05f - 0.20f * hy)
}

private fun loop(camera: IphoneModel3D.Camera, points: List<IphoneModel3D.V3>, into: Path): Path {
    into.reset()
    for (i in points.indices) {
        val p = camera.project(points[i])
        if (i == 0) into.moveTo(p.x, p.y) else into.lineTo(p.x, p.y)
    }
    into.close()
    return into
}

/** Paints one surface: a gradient for the broad faces, a lit colour for the metal, a stroke for the engraving. */
private fun DrawScope.face(camera: IphoneModel3D.Camera, poly: IphoneModel3D.Poly, path: Path,
                           hy: Float, chrome: List<Color>) {
    val y0 = poly.y0
    val y1 = poly.y1
    when (poly.mat) {
        IphoneModel3D.MAT_GLASS -> drawPath(path, Brush.verticalGradient(
            listOf(IphoneModel3D.GLASS_TOP, IphoneModel3D.GLASS_MID), startY = y0, endY = max(y1, y0 + 1f)))
        IphoneModel3D.MAT_ALU -> drawPath(path, Brush.verticalGradient(
            listOf(IphoneModel3D.ALU_TOP, IphoneModel3D.ALU_BOT), startY = y0, endY = max(y1, y0 + 1f)))
        IphoneModel3D.MAT_PLASTIC -> drawPath(path, Brush.verticalGradient(
            listOf(IphoneModel3D.FOOT_TOP, IphoneModel3D.FOOT_BOT), startY = y0, endY = max(y1, y0 + 1f)))
        IphoneModel3D.MAT_CHROME -> drawPath(path, metal(camera, poly.normal, chrome, hy))
        IphoneModel3D.MAT_INK -> drawPath(path, IphoneModel3D.INK)
        IphoneModel3D.MAT_WELL -> drawPath(path, IphoneModel3D.WELL)
        IphoneModel3D.MAT_SLIT -> drawPath(path, IphoneModel3D.SLIT)
        IphoneModel3D.MAT_GLINT -> drawPath(path, IphoneModel3D.GLINT)
        IphoneModel3D.MAT_BUTTON -> drawPath(path, plastic(camera, poly.normal, hy, IphoneModel3D.BUTTON_FACE))
        IphoneModel3D.MAT_BUTTON_BEVEL -> drawPath(path, metal(camera, poly.normal, chrome, hy))
        IphoneModel3D.MAT_NONE -> Unit
        else -> drawPath(path, plastic(camera, poly.normal, hy, IphoneModel3D.BUTTON_EDGE))
    }
    poly.stroke?.let { stroke ->
        if (poly.strokeMm > 0f) drawPath(path, stroke, style = Stroke(width = max(1f, poly.strokeMm * camera.scale)))
    }
}

/**
 * The phone stood on the page: the guest's own surface laid on the glass while it faces the viewer, a finger to turn
 * it, two taps on the air around it to see the back, and a spring that brings it back square when the finger lifts so
 * the screen is never left hanging off the edge.
 */
@Composable
internal fun Model3DView(
    skin: DeviceSkin,
    modifier: Modifier = Modifier,
    scale: Float? = null,
    centredOnScreen: Boolean = false,
    screen: (@Composable (Modifier) -> Unit)? = null,
    screenSize: Pair<Dp, Dp>? = null,
    controls: Boolean = false,
    enabled: Boolean = false,
    button: (Int, Boolean) -> Unit = { _, _ -> },
    haptic: () -> Unit = {},
    startYaw: Float = 0f,
    startPitch: Float = 0f,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val roomW = constraints.maxWidth.toFloat()
        val roomH = constraints.maxHeight.toFloat()
        val diagonal = sqrt(IphoneModel3D.WIDTH * IphoneModel3D.WIDTH + IphoneModel3D.HEIGHT * IphoneModel3D.HEIGHT +
            IphoneModel3D.THICKNESS * IphoneModel3D.THICKNESS)
        val pxPerMm = with(density) { scale?.dp?.toPx() } ?: (minOf(roomW, roomH) / diagonal * 0.95f)
        val dx = if (centredOnScreen) -(skin.screenLeft + skin.screenWidth / 2f - IphoneModel3D.WIDTH / 2f) * pxPerMm else 0f
        val origin = Offset(roomW / 2f + dx, roomH / 2f)

        var yaw by remember { mutableStateOf(startYaw) }
        var pitch by remember { mutableStateOf(startPitch) }
        var slide by remember { mutableStateOf<Job?>(null) }
        val scope = rememberCoroutineScope()
        val polys = remember(skin) { IphoneModel3D.build(skin) }
        val order = remember(polys) { IntArray(polys.size) }
        val chrome = remember(skin) { skin.rim.ifEmpty { IphoneModel3D.CHROME } }
        val path = remember { Path() }
        val feedback = LocalHapticFeedback.current
        val buzz = { if (controls) feedback.performHapticFeedback(HapticFeedbackType.LongPress) }
        // The panel is a TextureView, so it can be turned *with* the glass: it stays on the phone until the glass has
        // gone round the edge, where it would be the back of a screen rather than a screen.
        val facing = abs(((yaw + 180f) % 360f + 360f) % 360f - 180f) < 78f && abs(pitch) < 72f
        val camera = IphoneModel3D.Camera(yaw, pitch, pxPerMm, origin)

        // Turn to a view and hold it there. One job, so a finger on the glass always wins over a spring.
        fun spin(yawTo: Float, pitchTo: Float, stiffness: Float) {
            val spec = spring<Float>(dampingRatio = 0.78f, stiffness = stiffness)
            slide?.cancel()
            slide = scope.launch {
                launch {
                    animate(pitch, pitchTo, animationSpec = spec) { v: Float, _: Float -> pitch = v }
                }
                animate(yaw, yawTo, animationSpec = spec) { v: Float, _: Float -> yaw = v }
            }
        }


        Canvas(Modifier.fillMaxSize().testTag("model_3d").semantics {
            contentDescription = "The emulated iPhone as a 3D model; turn it with a drag, turn it over with a double tap"
        }.pointerInput(controls, enabled) {
            detectTapGestures(onPress = { position ->
                val hit = if (controls && enabled) IphoneModel3D.hitTest(
                    IphoneModel3D.Camera(yaw, pitch, pxPerMm, origin), position, polys, 6.dp.toPx()) else null
                if (hit != null) {
                    buzz()
                    button(hit, true)
                    try {
                        tryAwaitRelease()
                    } finally {
                        button(hit, false)
                    }
                }
            }, onDoubleTap = { position ->
                // Two taps on the air around it turn it over, and nothing else does: a double tap on the phone is a
                // double tap on a phone, not a way to drop it.
                val cam = IphoneModel3D.Camera(yaw, pitch, pxPerMm, origin)
                if (!IphoneModel3D.overBody(cam, position)) {
                    val back = abs(((yaw + 180f) % 360f + 360f) % 360f) > 90f
                    val half = if (back) 0f else 180f
                    spin(((yaw - half) / 360f).roundToInt() * 360f + half, 0f, 200f)
                }
            })
        }.pointerInput(Unit) {
            detectDragGestures(onDragStart = { slide?.cancel() }) { change, drag ->
                change.consume()
                yaw += drag.x / density.density * IphoneModel3D.YAW_PER_DP
                pitch = (pitch + drag.y / density.density * IphoneModel3D.PITCH_PER_DP)
                    .coerceIn(-IphoneModel3D.PITCH_LIMIT, IphoneModel3D.PITCH_LIMIT)
            }
        }) {
            // Turn, drop what faces away, then paint from the far side of the phone to the near one.
            var top = Float.MAX_VALUE
            var bottom = -Float.MAX_VALUE
            for (i in polys.indices) {
                val p = polys[i]
                order[i] = i
                if (!camera.visible(p.normal)) {
                    p.depth = Float.NEGATIVE_INFINITY
                    continue
                }
                var d = 0f
                var lo = Float.MAX_VALUE
                var hi = -Float.MAX_VALUE
                for (v in p.pts) {
                    d += camera.turn(v).z
                    val y = camera.project(v).y
                    if (y < lo) lo = y
                    if (y > hi) hi = y
                }
                p.depth = d / p.pts.size
                p.y0 = lo
                p.y1 = hi
                if (lo < top) top = lo
                if (hi > bottom) bottom = hi
            }
            // insertion sort: the order barely changes between frames, so this is nearly linear
            for (i in 1 until order.size) {
                val key = order[i]
                val kd = polys[key].depth
                var j = i - 1
                while (j >= 0 && polys[order[j]].depth > kd) {
                    order[j + 1] = order[j]
                    j--
                }
                order[j + 1] = key
            }
            val span = (bottom - top).coerceAtLeast(1f)
            for (i in order) {
                val p = polys[i]
                if (p.depth == Float.NEGATIVE_INFINITY) continue
                val hy = ((camera.project(p.centre).y - top) / span).coerceIn(0f, 1f)
                face(camera, p, loop(camera, p.pts, path), hy, chrome)
            }
        }

        // The panel, while the phone faces the viewer: exactly where the model's glass is, so it is the app's own
        // surface and not a picture of one.
        if (screen != null && facing) {
            val w = screenSize?.let { with(density) { it.first.toPx() } } ?: (skin.screenWidth * pxPerMm)
            val h = screenSize?.let { with(density) { it.second.toPx() } } ?: (skin.screenHeight * pxPerMm)
            val centre = camera.project(
                IphoneModel3D.V3(skin.screenLeft + skin.screenWidth / 2f - IphoneModel3D.WIDTH / 2f,
                    skin.screenTop + skin.screenHeight / 2f - IphoneModel3D.HEIGHT / 2f,
                    IphoneModel3D.HALF + 0.06f))
            // The same rotation the body is drawn with, about the panel's own middle: the layer's perspective camera
            // sits exactly where the model's does, so the glass and the screen in it are one surface, not two.
            val turn = Modifier.graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 0.5f)
                rotationY = yaw
                rotationX = pitch
                cameraDistance = IphoneModel3D.DEPTH * pxPerMm / density.density
            }
            Box(Modifier.offset { IntOffset((centre.x - w / 2f).roundToInt(), (centre.y - h / 2f).roundToInt()) }
                .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                .then(turn)
                .testTag("model_panel")) {
                screen(Modifier.fillMaxSize())
            }
        }
    }
}
