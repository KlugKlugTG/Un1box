package org.un1box.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The original iPhone as a solid: the phone the app draws when a 3D model is asked for.
 *
 * Every other device in this package is a stack of flat layers, exact from the front and impossible from anywhere
 * else. The 2G is the one whose *back* is the recognisable part -- bead-blasted aluminium, the black plastic foot,
 * the polished stainless band curling from the glass onto the back, the apple over the wordmark -- so it is drawn the
 * way a product photograph is made: the edge's own profile, extruded round a rounded rectangle, projected through a
 * perspective camera, lit by one light, and turned by a finger.
 *
 * The numbers are the hardware's: 61 x 115 x 11.6 mm, a 9.5 mm corner, 2.9 mm of glass margin around the panel, the
 * chrome band's shoulder 1.9 mm in, the black foot starting 79 mm down. The panel, the earpiece and the Home button
 * come from [DeviceSkin], so the model and the flat drawing cannot drift apart.
 *
 * Only the 2G has a model ([hasModel]); another device needs its own numbers, not a stretch of these.
 */
internal object IphoneModel3D {
    const val WIDTH = 61f
    const val HEIGHT = 115f
    const val THICKNESS = 11.6f
    const val CORNER = 9.5f

    /** The front and back planes: the origin sits between them, z towards the viewer. */
    const val FRONT_Z = THICKNESS / 2f
    const val BACK_Z = -THICKNESS / 2f

    /**
     * The glass is inset this far from the widest point of the metal: that inset, chamfered, is the polished chrome
     * ring the 2G is recognised by -- the widest bezel any iPhone shipped with.
     */
    const val GLASS_INSET = 2.45f

    /** The aluminium back, inset further than the glass: the band curves onto it. */
    const val BACK_INSET = 1.6f

    /** The black plastic foot starts here, mm from the top: the last 36 mm of the back. */
    const val BAND_TOP = 79f

    /** A hair above a face, so what is printed on it never sorts into it. */
    const val SKIN = 0.06f

    /** Corner segments. Eight is smooth at the sizes this is drawn and cheap to project. */
    const val ARC_STEPS = 8

    /** The turn a drag gives, and the tilt it stops at: past a right angle there is nothing left to look at. */
    const val YAW_PER_DP = 0.55f
    const val PITCH_PER_DP = 0.38f
    const val PITCH_LIMIT = 62f

    /** The mark, printed to be read from the back, and the ink of everything else printed there. */
    const val APPLE_X = 30.5f
    const val APPLE_Y = 46f
    const val APPLE_SCALE = 0.82f
    val APPLE_INK = Color(0xFF2F3238)

    /** Bead-blasted aluminium, and the plastic of the foot. */
    val ALUMINIUM = Color(0xFFC8CBD0)
    val PLASTIC = Color(0xFF191A1F)

    /** Polished stainless, for a skin whose rim a case did not repaint: light, middle, deep. */
    val CHROME = listOf(Color(0xFFFDFDFF), Color(0xFFA7AAB1), Color(0xFF3A3C43))

    /** A point in the body's frame, millimetres. */
    data class V3(val x: Float, val y: Float, val z: Float)

    /**
     * The edge, from the glass to the back: how far in from the widest point, and how deep. Two chamfers, a shoulder,
     * the flat side and the curve onto the back -- which is what makes the metal read as metal instead of as an inset
     * border.
     */
    internal val PROFILE = listOf(
        2.45f to 5.80f,
        1.20f to 5.00f,
        0.00f to 3.40f,
        0.00f to -2.90f,
        0.70f to -5.20f,
        1.60f to -5.80f,
    )

    /** Which boards have a model: the original iPhone (m68ap) and its sibling, and nothing else yet. */
    fun hasModel(board: String?): Boolean =
        board != null && (board.startsWith("m68") || board.startsWith("n45"))

    /**
     * A rounded rectangle centred on the origin, [inset] smaller on every side, at depth [z]. Clockwise from the top
     * right on a y-down screen; the straight runs are left implicit, because each arc ends where the next begins.
     */
    fun outline(inset: Float = 0f, z: Float = 0f): List<V3> {
        val halfW = WIDTH / 2f - inset
        val halfH = HEIGHT / 2f - inset
        val r = (CORNER - inset).coerceAtLeast(0.4f)
        val centres = listOf(
            (halfW - r) to -(halfH - r),
            (halfW - r) to (halfH - r),
            -(halfW - r) to (halfH - r),
            -(halfW - r) to -(halfH - r),
        )
        val points = ArrayList<V3>(4 * (ARC_STEPS + 1))
        centres.forEachIndexed { index, centre ->
            for (step in 0..ARC_STEPS) {
                val angle = Math.toRadians(270.0 + index * 90.0 + 90.0 * step / ARC_STEPS)
                points += V3(centre.first + r * cos(angle).toFloat(), centre.second + r * sin(angle).toFloat(), z)
            }
        }
        return points
    }

    /** A point from the body's top left corner, in millimetres. */
    fun at(mmX: Float, mmY: Float, z: Float): V3 = V3(mmX - WIDTH / 2f, mmY - HEIGHT / 2f, z)

    /** A disc lying in a face's plane (the front or the back), [radius] millimetres across. */
    fun disc(mmX: Float, mmY: Float, radius: Float, z: Float, steps: Int = 28): List<V3> =
        (0 until steps).map { step ->
            val angle = Math.toRadians(360.0 * step / steps)
            at(mmX + radius * cos(angle).toFloat(), mmY + radius * sin(angle).toFloat(), z)
        }

    /** A rectangle in a face's plane, from ([mmX], [mmY]) to ([mmX] + [w], [mmY] + [h]). */
    fun rect(mmX: Float, mmY: Float, w: Float, h: Float, z: Float): List<V3> =
        listOf(at(mmX, mmY, z), at(mmX + w, mmY, z), at(mmX + w, mmY + h, z), at(mmX, mmY + h, z))

    /** A rectangle rounded at the ends, as the earpiece slot is: [w] across, [h] tall, [radius] h/2. */
    fun pill(mmX: Float, mmY: Float, w: Float, h: Float, z: Float, steps: Int = 14): List<V3> {
        val r = h / 2f
        val cy = mmY + r
        val points = ArrayList<V3>(2 * (steps + 1))
        for (step in 0..steps) {   // the right cap, top round to bottom
            val angle = Math.toRadians(-90.0 + 180.0 * step / steps)
            points += at(mmX + w - r + r * cos(angle).toFloat(), cy + r * sin(angle).toFloat(), z)
        }
        for (step in 0..steps) {   // the left cap, bottom round to top
            val angle = Math.toRadians(90.0 + 180.0 * step / steps)
            points += at(mmX + r + r * cos(angle).toFloat(), cy + r * sin(angle).toFloat(), z)
        }
        return points
    }

    /** A shape on the top or bottom edge: [z1]..[z2] across the thickness, [x1]..[x2] along the edge. */
    fun edgeQuad(top: Boolean, x1: Float, x2: Float, z1: Float, z2: Float): List<V3> {
        val y = if (top) 0f else HEIGHT
        return listOf(at(x1, y, z1), at(x2, y, z1), at(x2, y, z2), at(x1, y, z2))
    }

    /** A round hole in the top or bottom edge, as the headphone jack is. */
    fun edgeDisc(top: Boolean, mmX: Float, radius: Float, z: Float, steps: Int = 18): List<V3> {
        val y = if (top) 0f else HEIGHT
        return (0 until steps).map { step ->
            val angle = Math.toRadians(360.0 * step / steps)
            V3(mmX - WIDTH / 2f + radius * cos(angle).toFloat(), y - HEIGHT / 2f, z + radius * sin(angle).toFloat())
        }
    }

    /** The back is read as a picture of the back: mm from the top left *of the back*, the mirror of the front's x. */
    fun atBack(mmX: Float, mmY: Float, z: Float): V3 = at(WIDTH - mmX, mmY, z)

    fun rectBack(mmX: Float, mmY: Float, w: Float, h: Float, z: Float): List<V3> =
        rect(WIDTH - mmX - w, mmY, w, h, z)

    /** The 2007 apple: shoulders, the dip at the top, the taper to the base and the bite out of the right. */
    val APPLE: List<Pair<Float, Float>> = listOf(
        0.0f to -7.5f, 2.4f to -8.5f, 4.8f to -8.0f, 6.6f to -6.3f, 7.4f to -3.6f,
        7.5f to -1.2f, 6.0f to -0.1f, 7.3f to 1.3f, 7.4f to 3.4f, 6.6f to 5.8f,
        4.5f to 7.7f, 2.2f to 8.4f, 0.0f to 8.5f, -2.2f to 8.4f, -4.5f to 7.7f,
        -6.6f to 5.8f, -7.4f to 3.4f, -7.5f to -1.2f, -6.6f to -4.4f, -5.0f to -7.0f,
        -2.6f to -8.3f,
    )

    /** The apple as the back sees it: the mark is printed to be read from behind, so the bite is on its right. */
    fun appleBack(z: Float): List<V3> = APPLE.map { (x, y) ->
        atBack(APPLE_X + x * APPLE_SCALE, APPLE_Y + y * APPLE_SCALE, z)
    }

    /** The leaf, tipped off the apple's top left and clear of its shoulders. */
    fun leafBack(z: Float): List<V3> {
        val tilt = Math.toRadians(-32.0)
        val cx = APPLE_X - 1.0f
        val cy = APPLE_Y - 9.2f
        return (0 until 18).map { step ->
            val angle = Math.toRadians(360.0 * step / 18)
            val ex = 1.55f * cos(angle).toFloat()
            val ey = 0.66f * sin(angle).toFloat()
            atBack(cx + (ex * cos(tilt) - ey * sin(tilt)).toFloat(), cy + (ex * sin(tilt) + ey * cos(tilt)).toFloat(), z)
        }
    }

    /** A face of the solid: its loop and its outward normal, both in the body's frame. */
    data class Face(val points: List<V3>, val normal: V3)

    /**
     * The outward normal of a closed loop, given the body's centre as "inside". Newell over the whole loop rather
     * than a cross product of three points: on the rounding three points can be collinear and give a null normal.
     */
    fun normal(points: List<V3>): V3 {
        var nx = 0f
        var ny = 0f
        var nz = 0f
        for (i in points.indices) {
            val p = points[i]
            val q = points[(i + 1) % points.size]
            nx += (p.y - q.y) * (p.z + q.z)
            ny += (p.z - q.z) * (p.x + q.x)
            nz += (p.x - q.x) * (p.y + q.y)
        }
        val length = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
        var n = V3(nx / length, ny / length, nz / length)
        val cx = points.map { it.x }.average().toFloat()
        val cy = points.map { it.y }.average().toFloat()
        val cz = points.map { it.z }.average().toFloat()
        if (n.x * cx + n.y * cy + n.z * cz < 0f) n = V3(-n.x, -n.y, -n.z)
        return n
    }

    /** The strips joining one ring of the edge to the next, each with its own normal. */
    fun strips(outer: List<V3>, inner: List<V3>): List<Face> = outer.indices.map { i ->
        val next = (i + 1) % outer.size
        val loop = listOf(outer[i], outer[next], inner[next], inner[i])
        Face(loop, normal(loop))
    }

    /** The edge's rings, from the glass (first) to the back (last), built once: they never change. */
    internal val RINGS: List<List<V3>> = PROFILE.map { (inset, z) -> outline(inset, z) }

    /** The whole band, ring against ring: what the metal is drawn from. */
    internal val BAND: List<Face> = RINGS.zipWithNext().flatMap { (front, back) -> strips(front, back) }

    /** The front's glass, edge to edge, and the aluminium back. */
    internal val GLASS: List<V3> = RINGS.first()
    internal val ALU: List<V3> = RINGS.last()

    /**
     * The band's outer surface below the seam: the plastic foot carried round the bottom edge and up the sides. A
     * closed ribbon, because the seam has to land exactly on [BAND_TOP] and a strip is half a corner wide.
     */
    fun footRibbon(bandY: Float = BAND_TOP): List<V3> {
        val seam = bandY - HEIGHT / 2f
        val shoulder = RINGS[2]
        val back = RINGS[4]
        return listOf(at(WIDTH - PROFILE[2].first, bandY, PROFILE[2].second)) +
            shoulder.filter { it.y > seam } +
            listOf(at(PROFILE[2].first, bandY, PROFILE[2].second), at(PROFILE[4].first, bandY, PROFILE[4].second)) +
            back.filter { it.y > seam }.reversed() +
            listOf(at(WIDTH - PROFILE[4].first, bandY, PROFILE[4].second))
    }

    /** A rounded rectangle in the side's own plane, from [y1] to [y2] and [z1] to [z2], [r] at the corners. */
    private fun rounded(y1: Float, y2: Float, z1: Float, z2: Float, r: Float, steps: Int = 5):
        List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>(4 * (steps + 1))
        fun arc(cy: Float, cz: Float, from: Double, to: Double) {
            for (i in 0..steps) {
                val a = Math.toRadians(from + (to - from) * i / steps)
                out += (cy + r * cos(a).toFloat()) to (cz + r * sin(a).toFloat())
            }
        }
        arc(y1 + r, z1 - r, 180.0, 270.0)
        arc(y2 - r, z1 - r, 270.0, 360.0)
        arc(y2 - r, z2 + r, 0.0, 90.0)
        arc(y1 + r, z2 + r, 90.0, 180.0)
        return out
    }

    /**
     * A side button: black plastic, [y1]..[y2] down the edge, bowed [bulge] millimetres proud of the widest point --
     * which is what a button is, and why it reads as one at a glancing angle.
     */
    fun sideButton(left: Boolean, y1: Float, y2: Float, bulge: Float = 0.35f): List<V3> {
        val x = if (left) -(WIDTH / 2f + bulge) else WIDTH / 2f + bulge
        return rounded(y1, y2, 2.75f, -2.75f, 1.15f).map { (y, z) -> V3(x, y - HEIGHT / 2f, z) }
    }

    /** Sleep/Wake on the top edge: the same button, lying across it. */
    fun topButton(skin: DeviceSkin): List<V3> {
        val power = skin.power ?: (WIDTH * 0.62f to WIDTH * 0.2f)
        return rounded(power.first, power.first + power.second, 2.2f, -2.2f, 1.1f)
            .map { (x, z) -> V3(x - WIDTH / 2f, -(HEIGHT / 2f + 0.35f), z) }
    }

    /** The three buttons that can be pressed, as the loops they are drawn and hit from. */
    fun controls(skin: DeviceSkin): List<Pair<Int, List<V3>>> {
        val side = HEIGHT * 0.065f
        val up = skin.volumeUp ?: (HEIGHT * 0.13f to side)
        val down = skin.volumeDown ?: (HEIGHT * 0.21f to side)
        val left = !skin.volumeRight
        return listOf(
            GuestButton.POWER to topButton(skin),
            GuestButton.VOLUME_UP to sideButton(left, up.first, up.first + up.second),
            GuestButton.VOLUME_DOWN to sideButton(left, down.first, down.first + down.second),
        )
    }

    /** The mute switch above them: decoration, as it has no guest button behind it. */
    fun muteButton(skin: DeviceSkin): List<V3> {
        val up = skin.volumeUp ?: (HEIGHT * 0.13f to HEIGHT * 0.065f)
        val top = maxOf(up.first - 8.0f, 2.0f)
        return sideButton(!skin.volumeRight, top, top + 4.4f, 0.28f)
    }

    /**
     * What the guest presses, if anything, at a point of the canvas: a button's seat, grown by [slop] pixels so it can
     * still be hit when the edge is nearly edge-on, then the Home button's disc.
     */
    fun hitTest(camera: Camera, position: Offset, skin: DeviceSkin, slop: Float = 0f): Int? {
        for ((id, quad) in controls(skin)) if (within(camera, quad, position, slop)) return id
        val centre = camera.project(at(WIDTH / 2f, skin.homeCenterY, FRONT_Z + SKIN))
        val radius = skin.homeDiameter / 2f * camera.scale
        return if ((position - centre).getDistance() <= radius + slop) GuestButton.HOME else null
    }

    /**
     * True when a point of the canvas is over the phone at all -- what a double tap must not be, to turn it over. The
     * body is convex, so a point inside any of its cross-sections is inside its silhouette.
     */
    fun overBody(camera: Camera, position: Offset): Boolean =
        RINGS.any { ring -> contains(ring.map { camera.project(it) }, position) }

    private fun contains(polygon: List<Offset>, p: Offset): Boolean {
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
            j = i
        }
        return inside
    }

    /** Inside a projected quad, or within [slop] px of it. */
    private fun within(camera: Camera, quad: List<V3>, p: Offset, slop: Float): Boolean {
        val projected = quad.map { camera.project(it) }
        if (contains(projected, p)) return true
        if (slop <= 0f) return false
        for (i in projected.indices) {
            val a = projected[i]
            val b = projected[(i + 1) % projected.size]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val length = dx * dx + dy * dy
            val t = if (length < 1e-4f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0f, 1f)
            if ((Offset(a.x + dx * t, a.y + dy * t) - p).getDistance() <= slop) return true
        }
        return false
    }

    /**
     * A perspective camera [depth] millimetres from the origin, turned by [yaw] and [pitch]. The front's plane is the
     * one drawn at exactly [scale] pixels per millimetre -- so a live panel can be placed on the model's own glass --
     * and everything behind it shrinks a little, which is what makes the solid read as one.
     */
    class Camera(
        yaw: Float,
        pitch: Float,
        /** Pixels per millimetre on the front's plane. */
        val scale: Float,
        private val origin: Offset,
        private val depth: Float = 430f,
    ) {
        private val cy = cos(Math.toRadians(yaw.toDouble())).toFloat()
        private val sy = sin(Math.toRadians(yaw.toDouble())).toFloat()
        private val cp = cos(Math.toRadians(pitch.toDouble())).toFloat()
        private val sp = sin(Math.toRadians(pitch.toDouble())).toFloat()

        /** Turns a point -- or a direction -- into the camera's frame: yaw about y, then pitch about x. */
        fun turn(p: V3): V3 {
            val x = p.x * cy + p.z * sy
            val z = -p.x * sy + p.z * cy
            return V3(x, p.y * cp - z * sp, p.y * sp + z * cp)
        }

        /** Where a body point lands on the canvas, in pixels. */
        fun project(p: V3): Offset {
            val v = turn(p)
            val f = depth / (depth - (v.z - FRONT_Z))
            return Offset(origin.x + v.x * f * scale, origin.y + v.y * f * scale)
        }

        /** True when a face with this normal is turned towards the camera, so it may be drawn. */
        fun faces(normal: V3): Boolean = turn(normal).z > 0.015f

        /** How square a face stands to the light: 0 away, 1 square on. */
        fun diffuse(normal: V3): Float {
            val n = turn(normal)
            return max(0f, n.x * LIGHT.x + n.y * LIGHT.y + n.z * LIGHT.z)
        }

        /** The hot spot: how close the face stands to the half-way line between the light and the eye. */
        fun specular(normal: V3): Float {
            val n = turn(normal)
            val h = n.x * HALF.x + n.y * HALF.y + n.z * HALF.z
            return if (h <= 0f) 0f else h.pow(38)
        }

        private companion object {
            /** Up and to the left, in front: the one light every drawing in this package assumes. */
            val LIGHT: V3 = normalise(V3(-0.40f, -0.55f, 0.73f))

            /** Half-way between that light and the eye, for the metal's hot spot. */
            val HALF: V3 = normalise(V3(-0.40f, -0.55f, 1.73f))

            fun normalise(v: V3): V3 {
                val length = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
                return V3(v.x / length, v.y / length, v.z / length)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------- the paint

/**
 * Polished metal, as a studio shows it: the light on the faces that meet it, and -- because a mirror has no colour of
 * its own -- the room reflected in it, bright above the horizon line and dark below. Without the second half a band is
 * one flat grey on every side, which is what makes a drawn phone look printed.
 */
private fun metal(camera: IphoneModel3D.Camera, normal: IphoneModel3D.V3, chrome: List<Color>,
                  at: Offset, canvas: Size): Color {
    val light = chrome.first()
    val mid = chrome.getOrElse(1) { chrome.last() }
    val deep = chrome.last()
    val t = camera.diffuse(normal)
    val base = lerp(deep, mid, 0.30f + 0.55f * t)
    val face = lerp(base, light, t * t * 0.45f)
    val horizon = (at.y / canvas.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val reflected = if (horizon < 0.40f) lerp(face, Color.White, (0.40f - horizon) * 0.70f)
    else lerp(face, Color.Black, (horizon - 0.40f) * 0.80f)
    return lerp(reflected, Color.White, camera.specular(normal) * 0.45f)
}

/** Plastic: the same light, none of the polish. */
private fun plastic(camera: IphoneModel3D.Camera, normal: IphoneModel3D.V3, base: Color = IphoneModel3D.PLASTIC): Color {
    val t = camera.diffuse(normal)
    val shaded = lerp(lerp(base, Color.Black, 0.45f), lerp(base, Color.White, 0.22f), t)
    return lerp(shaded, Color.White, camera.specular(normal) * 0.18f)
}

/** A projected loop of body points, as a closed path. */
private fun loop(camera: IphoneModel3D.Camera, points: List<IphoneModel3D.V3>): Path {
    val path = Path()
    points.forEachIndexed { index, point ->
        val at = camera.project(point)
        if (index == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
    }
    path.close()
    return path
}

/** The soft shadow the phone stands in: an oval under it that narrows as it turns edge-on. */
private fun DrawScope.ground(camera: IphoneModel3D.Camera, yaw: Float) {
    val edgeOn = 1f - abs(cos(Math.toRadians(yaw.toDouble()))).toFloat() * 0.32f
    val w = IphoneModel3D.WIDTH * camera.scale * 1.28f * edgeOn
    val h = IphoneModel3D.THICKNESS * camera.scale * 1.9f + 7.dp.toPx()
    val centre = Offset(size.width / 2f, size.height / 2f + IphoneModel3D.HEIGHT * camera.scale * 0.485f)
    drawOval(
        Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.26f), Color.Black.copy(alpha = 0.10f),
            Color.Black.copy(alpha = 0f)), center = centre, radius = max(w, h) * 0.6f),
        topLeft = Offset(centre.x - w / 2f, centre.y - h / 2f),
        size = Size(w, h),
    )
}

/** The band: every strip whose normal faces the camera, lit as metal. */
private fun DrawScope.band(camera: IphoneModel3D.Camera, chrome: List<Color>) {
    for (face in IphoneModel3D.BAND) {
        if (!camera.faces(face.normal)) continue
        val path = loop(camera, face.points)
        val middle = path.getBounds().center
        drawPath(path, metal(camera, face.normal, chrome, middle, size))
    }
}

/** The plastic foot carried round the bottom edge, cut exactly at the seam. */
private fun DrawScope.foot(camera: IphoneModel3D.Camera) {
    val ribbon = loop(camera, IphoneModel3D.footRibbon())
    val top = camera.project(IphoneModel3D.at(0f, IphoneModel3D.BAND_TOP, IphoneModel3D.BACK_Z))
    val bottom = camera.project(IphoneModel3D.at(IphoneModel3D.WIDTH, IphoneModel3D.HEIGHT, IphoneModel3D.BACK_Z))
    drawPath(ribbon, Brush.linearGradient(listOf(lerp(IphoneModel3D.PLASTIC, Color.White, 0.16f),
        IphoneModel3D.PLASTIC, lerp(IphoneModel3D.PLASTIC, Color.Black, 0.45f)), top, bottom))
    // The seam: a hair of light on the metal above it, and the shadow the plastic casts below.
    drawPath(ribbon, Color.White.copy(alpha = 0.20f), style = Stroke(width = max(1f, 0.1f * camera.scale)))
}

/**
 * A button in the band: black plastic with a light along its outer edge and a shadow under it. The mute switch, the
 * volume rocker and Sleep/Wake are all this, differing only in where they lie.
 */
private fun DrawScope.button(camera: IphoneModel3D.Camera, points: List<IphoneModel3D.V3>, metal: Boolean,
                             chrome: List<Color>) {
    val normal = IphoneModel3D.normal(points)
    if (!camera.faces(normal)) return
    val path = loop(camera, points)
    val middle = path.getBounds().center
    // A button sits in a shadow of its own: the band around it is darker than the band away from it.
    drawPath(path, Color.Black.copy(alpha = 0.35f), style = Stroke(width = max(1f, 0.5f * camera.scale)))
    drawPath(path, if (metal) metal(camera, normal, chrome, middle, size) else plastic(camera, normal))
    val edge = if (metal) Color.White.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.22f)
    drawPath(path, edge, style = Stroke(width = max(1f, 0.12f * camera.scale)))
}

/** The buttons in the band: the mute switch, the volume rocker and Sleep/Wake. */
private fun DrawScope.hardware(camera: IphoneModel3D.Camera, skin: DeviceSkin, chrome: List<Color>) {
    button(camera, IphoneModel3D.muteButton(skin), metal = false, chrome = chrome)
    for ((id, points) in IphoneModel3D.controls(skin)) {
        button(camera, points, metal = id == GuestButton.POWER, chrome = chrome)
    }
}

/** The headphone jack, the SIM tray and the connector: the holes in the ends of the phone. */
private fun DrawScope.ends(camera: IphoneModel3D.Camera, chrome: List<Color>) {
    // The jack, top left: a barrel with a bright lip.
    val jack = IphoneModel3D.edgeDisc(true, 8.2f, 1.95f, 0.4f)
    if (camera.faces(IphoneModel3D.normal(jack))) {
        drawPath(loop(camera, jack), lerp(chrome.getOrElse(1) { chrome.last() }, Color.Black, 0.15f))
        drawPath(loop(camera, IphoneModel3D.edgeDisc(true, 8.2f, 1.35f, 0.4f)), Color(0xFF07080A))
    }
    // The pin hole beside it, and the SIM tray's line.
    val pin = IphoneModel3D.edgeDisc(true, 13.2f, 0.55f, 0.2f, 12)
    if (camera.faces(IphoneModel3D.normal(pin))) drawPath(loop(camera, pin), Color(0xFF0A0B0D))
    val tray = IphoneModel3D.edgeQuad(true, 24.5f, 40.5f, 1.6f, -0.4f)
    if (camera.faces(IphoneModel3D.normal(tray))) {
        drawPath(loop(camera, tray), Color(0xFF101216))
        drawPath(loop(camera, tray), Color.White.copy(alpha = 0.16f), style = Stroke(width = max(1f, 0.1f * camera.scale)))
    }
    // The 30-pin connector and the speaker, bottom.
    val plug = IphoneModel3D.edgeQuad(false, 19.0f, 42.0f, 2.0f, -2.2f)
    if (camera.faces(IphoneModel3D.normal(plug))) {
        drawPath(loop(camera, plug), Color(0xFF0B0C0F))
        drawPath(loop(camera, IphoneModel3D.edgeQuad(false, 20.2f, 40.8f, 1.2f, -1.4f)), Color(0xFF040507))
        drawPath(loop(camera, plug), Color.White.copy(alpha = 0.14f), style = Stroke(width = max(1f, 0.1f * camera.scale)))
    }
    for (side in listOf(7.5f, 46.5f)) {
        for (i in 0 until 3) {
            val hole = IphoneModel3D.edgeDisc(false, side + i * 2.1f, 0.55f, 0.3f, 10)
            if (camera.faces(IphoneModel3D.normal(hole))) drawPath(loop(camera, hole), Color(0xFF08090B))
        }
    }
}

/** The front: glass edge to edge, the panel, the earpiece and the Home button. */
private fun DrawScope.frontFace(camera: IphoneModel3D.Camera, skin: DeviceSkin, chrome: List<Color>) {
    val glass = loop(camera, IphoneModel3D.GLASS)
    val top = camera.project(IphoneModel3D.at(0f, 0f, IphoneModel3D.FRONT_Z))
    val bottom = camera.project(IphoneModel3D.at(IphoneModel3D.WIDTH, IphoneModel3D.HEIGHT, IphoneModel3D.FRONT_Z))
    // The glass is black whatever the case is -- every 2G shipped with a black front -- and it is darkest at the
    // bottom, where the studio light has fallen away.
    drawPath(glass, Brush.linearGradient(listOf(Color(0xFF23262E), Color(0xFF0C0E13), Color(0xFF040507)),
        top, bottom))
    clipPath(glass) {
        // Two reflections: a broad one across the upper left, and the sweep of the light down the diagonal.
        val w = size.width
        val h = size.height
        drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.04f),
            Color.Transparent), center = Offset(w * 0.28f, h * 0.13f), radius = max(w, h) * 0.70f))
        drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.07f), 0.30f to Color.Transparent,
            0.70f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.34f),
            start = Offset(w * 0.1f, 0f), end = Offset(w * 0.9f, h)))
        // The panel, sunk into the glass, off: a shade lighter than the glass and a shadow of its own.
        val panel = loop(camera, IphoneModel3D.rect(skin.screenLeft, skin.screenTop, skin.screenWidth,
            skin.screenHeight, IphoneModel3D.FRONT_Z + IphoneModel3D.SKIN))
        drawPath(panel, Color(0xFF0A0C11))
        drawPath(panel, Color.Black.copy(alpha = 0.55f), style = Stroke(width = max(1f, 0.35f * camera.scale)))
        // The earpiece: a slot cut in the glass, with its grille and the lip that catches the light.
        skin.earpiece?.let { slot ->
            val pill = loop(camera, IphoneModel3D.pill(slot.x - slot.width / 2f, slot.y - slot.height / 2f,
                slot.width, slot.height, IphoneModel3D.FRONT_Z + IphoneModel3D.SKIN))
            drawPath(pill, Brush.linearGradient(listOf(Color(0xFF21232A), Color(0xFF050608)),
                camera.project(IphoneModel3D.at(slot.x - slot.width / 2f, slot.y - slot.height / 2f,
                    IphoneModel3D.FRONT_Z)),
                camera.project(IphoneModel3D.at(slot.x + slot.width / 2f, slot.y + slot.height / 2f,
                    IphoneModel3D.FRONT_Z))))
            val grille = loop(camera, IphoneModel3D.pill(slot.x - slot.width / 2f + 0.7f,
                slot.y - slot.height / 2f + 0.55f, slot.width - 1.4f, slot.height - 1.1f,
                IphoneModel3D.FRONT_Z + IphoneModel3D.SKIN * 2))
            drawPath(grille, Color(0xFF020304))
            drawPath(pill, Color.White.copy(alpha = 0.07f), style = Stroke(width = max(1f, 0.07f * camera.scale)))
        }
        home(camera, skin)
    }
    // The polished edge of the glass, where it meets the band.
    drawPath(glass, Color.White.copy(alpha = 0.16f), style = Stroke(width = max(1f, 0.1f * camera.scale)))
}

/** The Home button: the metal ring it is set into, the dished well, and the square cut into it. */
private fun DrawScope.home(camera: IphoneModel3D.Camera, skin: DeviceSkin) {
    val cx = IphoneModel3D.WIDTH / 2f
    val cy = skin.homeCenterY
    val radius = skin.homeDiameter / 2f
    val z = IphoneModel3D.FRONT_Z + IphoneModel3D.SKIN
    val ornament = homeOrnament(skin.home, skin.case)
    val centre = camera.project(IphoneModel3D.at(cx, cy, z))
    val px = radius * camera.scale
    // The ring: a sweep of the case's own metal, bright at the top left where the light falls.
    drawPath(loop(camera, IphoneModel3D.disc(cx, cy, radius, z)),
        Brush.sweepGradient(ornament.ring, center = centre))
    // The ring is polished but satin: it does not glow, it turns. A hairline of shadow inside it, and one of light
    // outside, are what make it a ring set into the glass.
    drawCircle(Color.Black.copy(alpha = 0.6f), px, centre, style = Stroke(width = max(1f, 0.14f * camera.scale)))
    drawCircle(Color.White.copy(alpha = 0.16f), px + 0.1f * camera.scale, centre,
        style = Stroke(width = max(1f, 0.1f * camera.scale)))
    // The well: glass, dished, its highlight off-centre.
    drawPath(loop(camera, IphoneModel3D.disc(cx, cy, radius - 0.75f, z + IphoneModel3D.SKIN)),
        Brush.radialGradient(ornament.well, center = Offset(centre.x - px * 0.25f, centre.y - px * 0.30f),
            radius = px * 1.15f))
    drawCircle(Color.White.copy(alpha = 0.12f), px - 0.85f * camera.scale, centre,
        style = Stroke(width = max(1f, 0.1f * camera.scale)))
    // The glyph: the rounded square, drawn as an outline and shadowed a hair to sit in the glass.
    val half = skin.homeDiameter * 0.185f
    val glyph = loop(camera, IphoneModel3D.rect(cx - half, cy - half, half * 2f, half * 2f,
        z + IphoneModel3D.SKIN * 3))
    drawPath(glyph, Color.Black.copy(alpha = 0.35f), style = Stroke(width = max(1f, 0.42f * camera.scale)))
    drawPath(glyph, lerp(ornament.glyph, Color.White, 0.15f), style = Stroke(width = max(1f, 0.24f * camera.scale)))
}

/** The back: bead-blasted aluminium, the black foot, the camera and the marks printed between them. */
private fun DrawScope.backFace(camera: IphoneModel3D.Camera, skin: DeviceSkin, chrome: List<Color>) {
    val z = IphoneModel3D.BACK_Z - IphoneModel3D.SKIN
    val body = loop(camera, IphoneModel3D.ALU)
    val top = camera.project(IphoneModel3D.at(0f, 0f, IphoneModel3D.BACK_Z))
    val bottom = camera.project(IphoneModel3D.at(IphoneModel3D.WIDTH, IphoneModel3D.HEIGHT, IphoneModel3D.BACK_Z))
    val aluminium = if (skin.case == CaseColour.ORIGINAL) IphoneModel3D.ALUMINIUM
    else lerp(skin.case.face, IphoneModel3D.ALUMINIUM, 0.55f)
    drawPath(body, Brush.linearGradient(listOf(lerp(aluminium, Color.White, 0.26f), aluminium,
        lerp(aluminium, Color.Black, 0.14f)), top, bottom))
    clipPath(body) {
        val w = size.width
        val h = size.height
        // The light across the metal: broad, soft, running down the diagonal, as a bead-blasted back holds it.
        drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.10f), 0.30f to Color.White.copy(alpha = 0.03f),
            0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.10f),
            start = Offset(0f, 0f), end = Offset(w, h)))
        // The edge of the metal curving away: the vignette that gives the face its round.
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.13f)),
            center = Offset(w / 2f, h * 0.45f), radius = max(w, h) * 0.72f))

        // The black plastic foot: the last 36 mm, its own gradient, the seam above it.
        val seamY = camera.project(IphoneModel3D.at(0f, IphoneModel3D.BAND_TOP, z)).y
        val footPolygon = IphoneModel3D.ALU.filter { camera.project(it).y > seamY - 0.5f }
        if (footPolygon.isEmpty()) return@clipPath
        val foot = loop(camera, footPolygon)
        drawRect(Brush.verticalGradient(listOf(lerp(IphoneModel3D.PLASTIC, Color.White, 0.18f),
            IphoneModel3D.PLASTIC, lerp(IphoneModel3D.PLASTIC, Color.Black, 0.55f)), startY = seamY,
            endY = camera.project(IphoneModel3D.at(0f, IphoneModel3D.HEIGHT, z)).y), topLeft = Offset(0f, seamY),
            size = Size(w, h - seamY))

        // The camera, top left of the back: chrome ring, deep barrel, the lens and its one catch of light.
        val camX = 11.4f
        val camY = 8.8f
        val ringPath = loop(camera, IphoneModel3D.disc(IphoneModel3D.WIDTH - camX, camY, 4.15f, z))
        val ringTop = camera.project(IphoneModel3D.atBack(camX - 3.4f, camY - 3.4f, z))
        drawPath(ringPath, Brush.linearGradient(listOf(lerp(chrome.first(), Color.White, 0.35f),
            chrome.getOrElse(1) { chrome.last() }, lerp(chrome.last(), Color.Black, 0.25f)), ringTop,
            camera.project(IphoneModel3D.atBack(camX + 3.4f, camY + 3.4f, z))))
        val camCentre = camera.project(IphoneModel3D.atBack(camX, camY, z))
        drawPath(loop(camera, IphoneModel3D.disc(IphoneModel3D.WIDTH - camX, camY, 3.15f, z)), Color(0xFF0B0D11))
        drawPath(loop(camera, IphoneModel3D.disc(IphoneModel3D.WIDTH - camX, camY, 2.05f, z)),
            Brush.radialGradient(listOf(Color(0xFF31435E), Color(0xFF0A1018), Color(0xFF03060A)),
                center = Offset(camCentre.x - 2f, camCentre.y - 2f), radius = 2.05f * camera.scale))
        drawCircle(Color.White.copy(alpha = 0.55f), 0.55f * camera.scale,
            Offset(camCentre.x - 0.9f * camera.scale, camCentre.y - 1.0f * camera.scale))
        drawPath(loop(camera, IphoneModel3D.disc(IphoneModel3D.WIDTH - camX, camY, 4.15f, z)),
            Color.White.copy(alpha = 0.18f), style = Stroke(width = max(1f, 0.1f * camera.scale)))

        // The apple, its leaf, and the print: `iPhone`, three lines about the phone, `8GB` in its box.
        val ink = IphoneModel3D.APPLE_INK.copy(alpha = 0.9f)
        drawPath(loop(camera, IphoneModel3D.appleBack(z)), ink)
        drawPath(loop(camera, IphoneModel3D.leafBack(z)), ink)
        bar(camera, IphoneModel3D.rectBack(22.6f, 61.2f, 15.8f, 2.5f, z), 0.62f)
        bar(camera, IphoneModel3D.rectBack(17.4f, 68.3f, 26.2f, 0.75f, z), 0.42f)
        bar(camera, IphoneModel3D.rectBack(19.0f, 71.0f, 23.0f, 0.75f, z), 0.42f)
        bar(camera, IphoneModel3D.rectBack(21.0f, 72.8f, 19.0f, 0.75f, z), 0.38f)
        val box = loop(camera, IphoneModel3D.rectBack(24.3f, 74.4f, 12.4f, 4.6f, z))
        drawPath(box, IphoneModel3D.APPLE_INK.copy(alpha = 0.55f), style = Stroke(width = max(1f, 0.26f * camera.scale)))
        bar(camera, IphoneModel3D.rectBack(26.6f, 75.9f, 7.8f, 1.6f, z), 0.6f)

        // The seam, drawn last so it lies over the foot it divides.
        val left = camera.project(IphoneModel3D.atBack(0f, IphoneModel3D.BAND_TOP, z))
        val right = camera.project(IphoneModel3D.atBack(IphoneModel3D.WIDTH, IphoneModel3D.BAND_TOP, z))
        drawLine(Color.White.copy(alpha = 0.30f), left, right, strokeWidth = max(1f, 0.14f * camera.scale))
        drawLine(Color.Black.copy(alpha = 0.55f), Offset(left.x, left.y + max(1f, 0.14f * camera.scale)),
            Offset(right.x, right.y + max(1f, 0.14f * camera.scale)), strokeWidth = max(1f, 0.22f * camera.scale))
    }
    // The band's edge, catching the light round the back: the metal is one piece wrapping the phone.
    drawPath(body, Color.White.copy(alpha = 0.20f), style = Stroke(width = max(1f, 0.16f * camera.scale)))
}

/** A line of print, as ink on the metal. */
private fun DrawScope.bar(camera: IphoneModel3D.Camera, where: List<IphoneModel3D.V3>, strength: Float) {
    drawPath(loop(camera, where), IphoneModel3D.APPLE_INK.copy(alpha = strength * 0.5f))
}

/**
 * The 2G as a solid: drawn, turned by a drag, and turned over by a double tap on the air around it. [screen] is the
 * guest's panel, laid on the model's own glass while the phone faces the viewer -- a live surface cannot be projected
 * onto a turning one, so it is placed exactly, and it is honest about when it is not there.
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
        val dx = if (centredOnScreen) -(skin.screenLeft + skin.screenWidth / 2f - IphoneModel3D.WIDTH / 2f) * pxPerMm
        else 0f
        val origin = Offset(roomW / 2f + dx, roomH / 2f)

        val turn = remember { Animatable(startYaw) }
        var tilted by remember { mutableStateOf(startPitch) }
        val scope = rememberCoroutineScope()
        val chrome = remember(skin) { skin.rim.ifEmpty { IphoneModel3D.CHROME } }
        val feedback = LocalHapticFeedback.current
        val buzz = { if (controls) feedback.performHapticFeedback(HapticFeedbackType.LongPress) }
        // The panel only makes sense while the phone is facing the viewer: past a few degrees it is the back of a
        // screen, so it is not drawn at all rather than drawn wrong.
        val facing = cos(Math.toRadians(turn.value.toDouble())) > 0.985 && abs(tilted) < 9f

        Canvas(Modifier.fillMaxSize().testTag("model_3d").semantics {
            contentDescription = "The emulated iPhone as a 3D model; turn it with a drag, turn it over with a double tap"
        }.pointerInput(controls, enabled) {
            detectTapGestures(onPress = { position ->
                val camera = IphoneModel3D.Camera(turn.value, tilted, pxPerMm, origin)
                val hit = if (controls && enabled) IphoneModel3D.hitTest(camera, position, skin, 6.dp.toPx()) else null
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
                val camera = IphoneModel3D.Camera(turn.value, tilted, pxPerMm, origin)
                if (!IphoneModel3D.overBody(camera, position)) {
                    val back = cos(Math.toRadians(turn.value.toDouble())) < 0.0
                    val half = if (back) 0f else 180f
                    val target = Math.round((turn.value - half) / 360f) * 360f + half
                    tilted = 0f
                    scope.launch { turn.animateTo(target, tween(520)) }
                }
            })
        }.pointerInput(Unit) {
            detectDragGestures { change, drag ->
                change.consume()
                val next = turn.value + drag.x / density.density * IphoneModel3D.YAW_PER_DP
                scope.launch { turn.snapTo(next) }
                tilted = (tilted + drag.y / density.density * IphoneModel3D.PITCH_PER_DP)
                    .coerceIn(-IphoneModel3D.PITCH_LIMIT, IphoneModel3D.PITCH_LIMIT)
            }
        }) {
            val camera = IphoneModel3D.Camera(turn.value, tilted, pxPerMm, origin)
            ground(camera, turn.value)
            band(camera, chrome)
            foot(camera)
            hardware(camera, skin, chrome)
            ends(camera, chrome)
            if (camera.faces(IphoneModel3D.V3(0f, 0f, -1f))) backFace(camera, skin, chrome)
            else if (camera.faces(IphoneModel3D.V3(0f, 0f, 1f))) frontFace(camera, skin, chrome)
        }

        // The panel, while the phone is facing the viewer: exactly where the model's glass is, so it is the app's own
        // surface and not a picture of one.
        if (screen != null && facing) {
            val w = screenSize?.let { with(density) { it.first.toPx() } } ?: (skin.screenWidth * pxPerMm)
            val h = screenSize?.let { with(density) { it.second.toPx() } } ?: (skin.screenHeight * pxPerMm)
            val centreX = origin.x + (skin.screenLeft + skin.screenWidth / 2f - IphoneModel3D.WIDTH / 2f) * pxPerMm
            val centreY = origin.y + (skin.screenTop + skin.screenHeight / 2f - IphoneModel3D.HEIGHT / 2f) * pxPerMm
            Box(Modifier.offset { IntOffset((centreX - w / 2f).roundToInt(), (centreY - h / 2f).roundToInt()) }
                .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                .testTag("model_panel")) {
                screen(Modifier.fillMaxSize())
            }
        }
    }
}
