package org.un1box.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The original iPhone as a solid, drawn from its own measurements.
 *
 * Everything else in this package draws a device as flat layers -- a body, a glass inset, a panel -- which is exact
 * from the front and impossible from anywhere else. The 2G is the one device here whose *back* is the recognisable
 * part: bead-blasted aluminium, the black plastic foot that wraps round the bottom, the polished stainless band
 * curling from the front glass onto the back, the camera in the corner and the apple above the wordmark. So this one
 * is an outline extruded to the phone's thickness, projected through a perspective camera, shaded per face, and
 * turned by a drag.
 *
 * Coordinates are millimetres of the body: x to the right, y down, z towards the viewer, the origin in the middle of
 * the front. The numbers are the hardware's -- 61 x 115 x 11.6 mm, a 9.5 mm corner -- and the bezel, the panel, the
 * earpiece and the Home button come from [DeviceSkin], so the model and the flat drawing cannot drift apart.
 *
 * Only the 2G has a model ([hasModel]). A second device needs its own numbers, not a stretch of these.
 */
internal object IphoneModel3D {
    const val WIDTH = 61f
    const val HEIGHT = 115f
    const val THICKNESS = 11.6f
    const val CORNER = 9.5f

    /** The front plane the glass, the earpiece, the panel and the Home button live on, and the back's. */
    const val FRONT_Z = THICKNESS / 2f
    const val BACK_Z = -THICKNESS / 2f

    /** Where the front's flat turns onto the curve, and how much smaller the back is: the metal wraps round. */
    const val SHOULDER_INSET = 0.5f
    const val SHOULDER_Z = FRONT_Z - 1.6f
    const val BACK_INSET = 1.7f

    /** The black plastic foot begins here, mm from the top: the last 36 mm of the back, as on the hardware. */
    const val BAND_TOP = 79f

    /** A hair above a face, so a detail drawn on it never sorts into it. */
    const val SKIN = 0.08f

    /** Corner segments: a 9.5 mm radius reads as round from twenty-four points, and they project cheaply. */
    private const val ARC_STEPS = 6

    /** The apple's centre on the back, mm from the top left -- level with the middle of the aluminium -- and the ink
     * of every mark printed there. */
    const val APPLE_X = 30.5f
    const val APPLE_Y = 46f
    val APPLE_INK = Color(0xFF33363B)

    /** Bead-blasted aluminium, the colour the 2G's back was; a chosen case tints it. */
    val ALUMINIUM = Color(0xFFC6C9CE)

    /** Polished stainless, for a skin whose rim the case did not repaint: light, middle, deep. */
    val CHROME = listOf(Color(0xFFF8F9FB), Color(0xFFABADB4), Color(0xFF4A4D54))

    /** The turn per dp of drag, and the pitch it stops at: past a right angle there is nothing left to look at. */
    const val YAW_PER_DP = 0.62f
    const val PITCH_PER_DP = 0.42f
    const val PITCH_LIMIT = 68f

    /** A point in the body's frame, millimetres. */
    data class V3(val x: Float, val y: Float, val z: Float)

    /** Which boards have a model: the original iPhone (m68ap) and its sibling, and nothing else yet. */
    fun hasModel(board: String?): Boolean =
        board != null && (board.startsWith("m68") || board.startsWith("n45"))

    /**
     * A rounded rectangle centred on the origin, [inset] smaller on every side, at depth [z]. Traversed clockwise on
     * a y-down screen, with the straight runs left implicit: each arc ends on the tangent the next one starts from.
     */
    fun outline(inset: Float = 0f, z: Float = 0f): List<V3> {
        val halfW = WIDTH / 2f - inset
        val halfH = HEIGHT / 2f - inset
        val r = (CORNER - inset).coerceAtLeast(0.6f)
        val centres = listOf(
            (halfW - r) to -(halfH - r),
            (halfW - r) to (halfH - r),
            -(halfW - r) to (halfH - r),
            -(halfW - r) to -(halfH - r),
        )
        val points = ArrayList<V3>(4 * (ARC_STEPS + 1))
        centres.forEachIndexed { index, centre ->
            for (step in 0..ARC_STEPS) {
                // The first centre is the top right, whose corner runs from the top edge (270) round to the right
                // edge (360); the rest follow it a quadrant at a time.
                val angle = Math.toRadians(270.0 + index * 90.0 + 90.0 * step / ARC_STEPS)
                points += V3(centre.first + r * cos(angle).toFloat(), centre.second + r * sin(angle).toFloat(), z)
            }
        }
        return points
    }

    /** A point from the body's top left corner, in millimetres of the back or the front. */
    fun at(mmX: Float, mmY: Float, z: Float): V3 = V3(mmX - WIDTH / 2f, mmY - HEIGHT / 2f, z)

    /** A disc in a face's plane, [radius] millimetres, centred on ([mmX], [mmY]). */
    fun disc(mmX: Float, mmY: Float, radius: Float, z: Float, steps: Int = 24): List<V3> =
        (0 until steps).map { step ->
            val angle = Math.toRadians(360.0 * step / steps)
            at(mmX + radius * cos(angle).toFloat(), mmY + radius * sin(angle).toFloat(), z)
        }

    /** A rectangle in a face's plane, from ([mmX], [mmY]) to ([mmX] + [w], [mmY] + [h]). */
    fun rect(mmX: Float, mmY: Float, w: Float, h: Float, z: Float): List<V3> =
        listOf(at(mmX, mmY, z), at(mmX + w, mmY, z), at(mmX + w, mmY + h, z), at(mmX, mmY + h, z))

    /**
     * The back is read as a picture of the back -- millimetres from the top left *of the back* -- which is the mirror
     * of the front's x, because it is the same phone seen from the other side. The camera is in the top left of the
     * back and the apple's bite is on the right of it; both are on the other side in the front's frame.
     */
    fun atBack(mmX: Float, mmY: Float, z: Float): V3 = at(WIDTH - mmX, mmY, z)

    fun rectBack(mmX: Float, mmY: Float, w: Float, h: Float, z: Float): List<V3> =
        rect(WIDTH - mmX - w, mmY, w, h, z)

    /** The apple and its leaf as the back sees them: the mark is printed to be read from behind. */
    fun appleBack(z: Float): List<V3> = apple(z).map { V3(-it.x, it.y, it.z) }

    fun leafBack(z: Float): List<V3> = leaf(z).map { V3(-it.x, it.y, it.z) }

    /**
     * The band's outer surface below the seam: the plastic foot carried round the bottom edge and up the sides. A
     * closed ribbon rather than coloured strips, because the seam has to land exactly on [BAND_TOP] and a strip is
     * half a corner wide.
     */
    fun footRibbon(bandY: Float = BAND_TOP): List<V3> {
        val seam = bandY - HEIGHT / 2f
        val shoulder = outline(SHOULDER_INSET, SHOULDER_Z)
        val back = outline(BACK_INSET, BACK_Z)
        return listOf(at(WIDTH - SHOULDER_INSET, bandY, SHOULDER_Z)) +
            shoulder.filter { it.y > seam } +
            listOf(at(SHOULDER_INSET, bandY, SHOULDER_Z), at(BACK_INSET, bandY, BACK_Z)) +
            back.filter { it.y > seam }.reversed() +
            listOf(at(WIDTH - BACK_INSET, bandY, BACK_Z))
    }

    /**
     * A control's seat in the band, [y1] to [y2] mm down one side edge: the outer surface between the band's two
     * rings, so a button sits *in* the metal instead of on top of the drawing.
     */
    fun sideBand(left: Boolean, y1: Float, y2: Float): List<V3> {
        val shoulderX = if (left) SHOULDER_INSET else WIDTH - SHOULDER_INSET
        val backX = if (left) BACK_INSET else WIDTH - BACK_INSET
        return listOf(at(shoulderX, y1, SHOULDER_Z), at(shoulderX, y2, SHOULDER_Z),
            at(backX, y2, BACK_Z), at(backX, y1, BACK_Z))
    }

    /** The same along the top or bottom edge, [x1] to [x2] mm across. */
    fun edgeBand(top: Boolean, x1: Float, x2: Float): List<V3> {
        val shoulderY = if (top) SHOULDER_INSET else HEIGHT - SHOULDER_INSET
        val backY = if (top) BACK_INSET else HEIGHT - BACK_INSET
        return listOf(at(x1, shoulderY, SHOULDER_Z), at(x2, shoulderY, SHOULDER_Z),
            at(x2, backY, BACK_Z), at(x1, backY, BACK_Z))
    }

    /**
     * The 2007 apple, a closed outline around its own origin: the two shoulders, the dip at the top, the taper to the
     * base and the bite out of the right. A polygon rather than two discs, because a boolean would have to be done in
     * the plane before the projection and there is no need for one.
     */
    val APPLE: List<Pair<Float, Float>> = listOf(
        0.0f to -7.5f, 2.4f to -8.5f, 4.8f to -8.0f, 6.6f to -6.3f, 7.4f to -3.6f,
        7.5f to -1.2f, 6.0f to -0.1f, 7.3f to 1.3f, 7.4f to 3.4f, 6.6f to 5.8f,
        4.5f to 7.7f, 2.2f to 8.4f, 0.0f to 8.5f, -2.2f to 8.4f, -4.5f to 7.7f,
        -6.6f to 5.8f, -7.4f to 3.4f, -7.5f to -1.2f, -6.6f to -4.4f, -5.0f to -7.0f,
        -2.6f to -8.3f,
    )

    /** The mark is about 13 mm across on the hardware; the outline above is drawn larger and scaled down here. */
    const val APPLE_SCALE = 0.82f

    /** The apple in the body's frame, on the face at depth [z]. */
    fun apple(z: Float): List<V3> =
        APPLE.map { (x, y) -> at(APPLE_X + x * APPLE_SCALE, APPLE_Y + y * APPLE_SCALE, z) }

    /** The leaf: an ellipse tipped off the apple's top left, as on the mark. */
    fun leaf(z: Float): List<V3> {
        val tilt = Math.toRadians(-34.0)
        // Clear of the apple's shoulders: the leaf floats above them, it does not grow out of them.
        val cx = APPLE_X + 1.1f
        val cy = APPLE_Y - 9.1f
        return (0 until 14).map { step ->
            val angle = Math.toRadians(360.0 * step / 14)
            val ex = 1.45f * cos(angle).toFloat()
            val ey = 0.62f * sin(angle).toFloat()
            at(cx + (ex * cos(tilt) - ey * sin(tilt)).toFloat(), cy + (ex * sin(tilt) + ey * cos(tilt)).toFloat(), z)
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

    /** The strips joining one outline to the next, each with its own normal: the polished band, in two rings. */
    fun strips(outer: List<V3>, inner: List<V3>): List<Face> = outer.indices.map { i ->
        val next = (i + 1) % outer.size
        val loop = listOf(outer[i], outer[next], inner[next], inner[i])
        Face(loop, normal(loop))
    }

    /** The band's first ring: the front's flat turning onto the curve. */
    fun chamfer(): List<Face> = strips(outline(0f, FRONT_Z), outline(SHOULDER_INSET, SHOULDER_Z))

    /** The band's second ring: the curve turning onto the back. */
    fun wrap(): List<Face> = strips(outline(SHOULDER_INSET, SHOULDER_Z), outline(BACK_INSET, BACK_Z))

    /**
     * A perspective camera [depth] millimetres from the origin, turned by [yaw] about the vertical axis and [pitch]
     * about the horizontal one. A long lens, as a product photograph uses: the far edge of the phone comes out a few
     * per cent smaller, which is what makes it read as a solid rather than as a card bent in the middle.
     */
    class Camera(
        yaw: Float,
        pitch: Float,
        /** Pixels per millimetre at the origin. */
        val scale: Float,
        private val origin: Offset,
        private val depth: Float = 420f,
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
            val f = depth / (depth - v.z)
            return Offset(origin.x + v.x * f * scale, origin.y + v.y * f * scale)
        }

        /** True when a face with this normal is turned towards the camera, so it may be drawn. */
        fun faces(normal: V3): Boolean = turn(normal).z > 0.02f

        /** How squarely a face stands to the light, -1 (away) to 1 (square on): one light for the whole solid. */
        fun lit(normal: V3): Float {
            val n = turn(normal)
            val length = sqrt(n.x * n.x + n.y * n.y + n.z * n.z).coerceAtLeast(1e-4f)
            return ((n.x * LIGHT.x + n.y * LIGHT.y + n.z * LIGHT.z) / length).coerceIn(-1f, 1f)
        }

        private companion object {
            /** Up and to the left, a little in front: the studio light every drawing in this package assumes. */
            val LIGHT: V3 = run {
                val v = V3(-0.35f, -0.62f, 0.70f)
                val len = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
                V3(v.x / len, v.y / len, v.z / len)
            }
        }
    }
}

/**
 * The 2G as a model, turned by a drag: the front with its polished bezel and glass, and the back with the metal, the
 * black foot and the marks. Nothing here is an image; every line is projected from [IphoneModel3D].
 */
@Composable
internal fun Model3DView(skin: DeviceSkin, modifier: Modifier = Modifier,
                         startYaw: Float = -26f, startPitch: Float = -9f) {
    // The turn is an animation so a tap can carry the phone over; a drag snaps it, a tap eases it.
    val turn = remember { Animatable(startYaw) }
    var tilted by remember { mutableStateOf(startPitch) }
    val scope = rememberCoroutineScope()
    val chrome = remember(skin) { skin.rim.ifEmpty { IphoneModel3D.CHROME } }
    // A chosen case paints the metal, as it does in the flat drawing; Original leaves the aluminium as it was.
    val aluminium = remember(skin) {
        if (skin.case == CaseColour.ORIGINAL) IphoneModel3D.ALUMINIUM
        else lerp(skin.case.face, IphoneModel3D.ALUMINIUM, 0.45f)
    }
    val plastic = Color(0xFF17181C)
    val glass = skin.front

    Canvas(modifier.testTag("model_3d").semantics {
        contentDescription = "The emulated iPhone as a 3D model; drag to turn it"
    }.pointerInput(Unit) {
        detectDragGestures { change, drag ->
            change.consume()
            // A drag turns the phone under the finger the way a globe turns: to the right shows the left side.
            val yaw = turn.value + drag.x / density * IphoneModel3D.YAW_PER_DP
            scope.launch { turn.snapTo(yaw) }
            tilted = (tilted + drag.y / density * IphoneModel3D.PITCH_PER_DP)
                .coerceIn(-IphoneModel3D.PITCH_LIMIT, IphoneModel3D.PITCH_LIMIT)
        }
    }.pointerInput(Unit) {
        detectTapGestures {
            // A tap turns it over and back, by the shorter way round, and puts the tilt back where it started:
            // the back is the half nobody sees, so it needs to be one gesture away rather than a lucky drag.
            val showingBack = cos(Math.toRadians(turn.value.toDouble())) < 0.0
            val half = if (showingBack) 0f else 180f
            val target = Math.round((turn.value - half) / 360f) * 360f + half
            tilted = startPitch
            scope.launch { turn.animateTo(target, tween(420)) }
        }
    }) {
        // Room for the solid at any angle: its own diagonal, so a turned phone never clips the canvas.
        val diagonal = sqrt(IphoneModel3D.WIDTH * IphoneModel3D.WIDTH +
            IphoneModel3D.HEIGHT * IphoneModel3D.HEIGHT +
            IphoneModel3D.THICKNESS * IphoneModel3D.THICKNESS)
        val pxPerMm = minOf(size.width, size.height) / diagonal * 0.94f
        val yaw = turn.value
        val camera = IphoneModel3D.Camera(yaw, tilted, pxPerMm, Offset(size.width / 2f, size.height / 2f))

        // The shadow it sits over: an ellipse that narrows as the phone turns edge-on, so it reads as an object in a
        // room rather than a sticker on the page.
        val edgeOn = 1f - abs(cos(Math.toRadians(yaw.toDouble()))).toFloat() * 0.35f
        val shadowW = IphoneModel3D.WIDTH * pxPerMm * 1.35f * edgeOn
        val shadowH = IphoneModel3D.THICKNESS * pxPerMm * 1.7f + 6.dp.toPx()
        val shadowCentre = Offset(size.width / 2f, size.height / 2f + IphoneModel3D.HEIGHT * pxPerMm * 0.47f)
        drawOval(
            Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.28f), Color.Black.copy(alpha = 0f)),
                center = shadowCentre, radius = maxOf(shadowW, shadowH) * 0.62f),
            topLeft = Offset(shadowCentre.x - shadowW / 2f, shadowCentre.y - shadowH / 2f),
            size = Size(shadowW, shadowH),
        )

        val frontNormal = IphoneModel3D.V3(0f, 0f, 1f)
        val backNormal = IphoneModel3D.V3(0f, 0f, -1f)

        // The band: both rings, each strip culled by its own normal. On a convex solid the strips facing the camera
        // are exactly the visible ones, so they go down first and the face lies on top of them.
        for (face in IphoneModel3D.chamfer()) if (camera.faces(face.normal)) bandStrip(this, camera, face, chrome)
        for (face in IphoneModel3D.wrap()) if (camera.faces(face.normal)) bandStrip(this, camera, face, chrome)

        // The metal stops at the seam: below it the band is plastic, carried round the bottom edge and up the sides.
        val ribbon = loop(camera, IphoneModel3D.footRibbon())
        drawPath(ribbon, Brush.linearGradient(listOf(lerp(plastic, Color.White, 0.12f), plastic,
            lerp(plastic, Color.Black, 0.35f)),
            camera.project(IphoneModel3D.at(0f, IphoneModel3D.BAND_TOP, IphoneModel3D.BACK_Z)),
            camera.project(IphoneModel3D.at(IphoneModel3D.WIDTH, IphoneModel3D.HEIGHT, IphoneModel3D.BACK_Z))))
        drawPath(ribbon, Color.Black.copy(alpha = 0.30f), style = Stroke(width = maxOf(1f, 0.14f * camera.scale)))

        for ((side, span, metal) in CONTROLS) {
            val quad = if (side) IphoneModel3D.sideBand(true, span.first, span.second)
            else IphoneModel3D.edgeBand(true, span.first, span.second)
            control(this, camera, quad, chrome, metal)
        }

        // Front and back are opposite normals, so at most one is towards the camera; edge-on, only the band shows.
        when {
            camera.faces(backNormal) -> backFace(this, camera, aluminium, plastic, chrome)
            camera.faces(frontNormal) -> frontFace(this, camera, skin, chrome, glass)
        }
    }
}

/** The controls cut into the band: the mute switch and the volume rocker on the left, sleep/wake on the top. */
private val CONTROLS: List<Triple<Boolean, Pair<Float, Float>, Boolean>> = listOf(
    // (left side rather than the top edge, the span along it, metal rather than plastic)
    Triple(true, 27.4f to 33.6f, false),
    Triple(true, 38.0f to 52.6f, false),
    Triple(false, 41.0f to 52.0f, true),
)

/** One control, seated in the band: culled by its own normal like a strip, drawn a shade under the metal. */
private fun control(draw: DrawScope, camera: IphoneModel3D.Camera, quad: List<IphoneModel3D.V3>,
                    chrome: List<Color>, metal: Boolean) {
    val normal = IphoneModel3D.normal(quad)
    if (!camera.faces(normal)) return
    val t = ((camera.lit(normal) + 1f) / 2f).coerceIn(0f, 1f)
    val base = if (metal) chrome.getOrElse(1) { chrome.last() } else Color(0xFF202126)
    val colour = if (metal) lerp(base, chrome.first(), t * 0.7f) else lerp(base, Color.White, t * 0.12f)
    draw.drawPath(loop(camera, quad), colour)
    draw.drawPath(loop(camera, quad), Color.Black.copy(alpha = 0.45f),
        style = Stroke(width = maxOf(1f, 0.12f * camera.scale)))
}

/** One strip of the polished band, shaded by how square it stands to the light. */
private fun bandStrip(draw: DrawScope, camera: IphoneModel3D.Camera, face: IphoneModel3D.Face,
                      chrome: List<Color>) {
    val light = chrome.first()
    val mid = chrome.getOrElse(1) { chrome.last() }
    val deep = chrome.last()
    val t = ((camera.lit(face.normal) + 1f) / 2f).coerceIn(0f, 1f)
    val colour = if (t > 0.5f) lerp(mid, light, (t - 0.5f) * 2f) else lerp(mid, deep, (0.5f - t) * 2f)
    draw.drawPath(loop(camera, face.points), colour)
}

/** The front: the polished bezel as one face, then the glass, the panel, the earpiece and the Home button. */
private fun frontFace(draw: DrawScope, camera: IphoneModel3D.Camera, skin: DeviceSkin,
                      chrome: List<Color>, glass: Color) {
    val body = loop(camera, IphoneModel3D.outline(0f, IphoneModel3D.FRONT_Z))
    val top = camera.project(IphoneModel3D.at(0f, 0f, IphoneModel3D.FRONT_Z))
    val bottom = camera.project(IphoneModel3D.at(IphoneModel3D.WIDTH, IphoneModel3D.HEIGHT, IphoneModel3D.FRONT_Z))
    val mid = chrome.getOrElse(1) { chrome.last() }
    // The bezel: a sweep of light across the ring, bright at the top left, deep at the bottom right.
    draw.drawPath(body, Brush.linearGradient(listOf(chrome.first(), mid, chrome.last()), top, bottom))
    draw.clipPath(body) {
        val z = IphoneModel3D.FRONT_Z + IphoneModel3D.SKIN
        // The glass, inset by the skin's own bezel -- so the model and the flat drawing have the same ring -- and black
        // whichever colour the case is: every 2G shipped with a black front.
        draw.drawPath(loop(camera, IphoneModel3D.outline(skin.bezel, z)), glass)
        // The studio light across the glass: one soft band down the diagonal, which is what reads as glass and not
        // as a hole cut in the metal.
        val inset = skin.bezel
        val left = skin.screenLeft - inset
        val right = skin.screenLeft + skin.screenWidth + inset
        val sheen = listOf(
            IphoneModel3D.at(left, skin.screenTop - inset, z),
            IphoneModel3D.at(right, skin.screenTop - inset + skin.screenHeight * 0.35f, z),
            IphoneModel3D.at(right, skin.screenTop - inset + skin.screenHeight * 0.55f, z),
            IphoneModel3D.at(left, skin.screenTop + skin.screenHeight * 0.20f, z),
        )
        draw.drawPath(loop(camera, sheen), Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0f)), top, bottom))
        // The panel: the guest's screen, off. A model shows the hardware; the device page already draws the real
        // screen, and a copy of it here would be a screenshot standing in for a solid.
        val panelTop = IphoneModel3D.rect(skin.screenLeft, skin.screenTop, skin.screenWidth, skin.screenHeight,
            z + IphoneModel3D.SKIN)
        val panel = loop(camera, panelTop)
        // An LCD behind glass, off: a shade lighter than the black glass round it, which is the only trace a dark
        // screen leaves.
        draw.drawPath(panel, Color(0xFF0C0E14))
        draw.drawPath(panel, Color.Black.copy(alpha = 0.55f), style = Stroke(width = maxOf(1f, 0.16f * camera.scale)))
        // The earpiece slot, from the skin, sitting in the bezel above the glass where the hardware had it.
        skin.earpiece?.let { slot ->
            val pill = loop(camera, IphoneModel3D.rect(slot.x - slot.width / 2f, slot.y - slot.height / 2f,
                slot.width, slot.height, z))
            draw.drawPath(pill, Color(0xFF101116))
            // The grille's lip: a bright hair along the top of the cut and its shadow along the bottom, which is
            // what makes a slot in black glass visible at all.
            draw.drawPath(pill, chrome.first().copy(alpha = 0.18f), style = Stroke(width = maxOf(1f, 0.1f * camera.scale)))
            draw.drawLine(Color.Black.copy(alpha = 0.8f),
                camera.project(IphoneModel3D.at(slot.x - slot.width / 2f + 0.4f, slot.y + slot.height / 2f, z)),
                camera.project(IphoneModel3D.at(slot.x + slot.width / 2f - 0.4f, slot.y + slot.height / 2f, z)),
                strokeWidth = maxOf(1f, 0.12f * camera.scale))
        }
        // The Home button: the polished ring, the dished glass in the chosen colour, and the square cut into it.
        val cx = IphoneModel3D.WIDTH / 2f
        val cy = skin.homeCenterY
        val radius = skin.homeDiameter / 2f
        val ornament = homeOrnament(skin.home, skin.case)
        val outer = loop(camera, IphoneModel3D.disc(cx, cy, radius, z))
        draw.drawPath(outer, Brush.sweepGradient(ornament.ring,
            center = camera.project(IphoneModel3D.at(cx, cy, z))))
        draw.drawPath(outer, Color.Black.copy(alpha = 0.35f),
            style = Stroke(width = maxOf(1f, 0.12f * camera.scale)))
        draw.drawPath(loop(camera, IphoneModel3D.disc(cx, cy, radius - 0.6f, z + IphoneModel3D.SKIN)),
            Brush.radialGradient(ornament.well,
                center = camera.project(IphoneModel3D.at(cx, cy - 0.8f, z)), radius = radius * camera.scale))
        val half = skin.homeDiameter * 0.19f
        draw.drawPath(loop(camera, IphoneModel3D.rect(cx - half, cy - half, half * 2f, half * 2f,
            z + IphoneModel3D.SKIN * 3f)), ornament.glyph, style = Stroke(width = maxOf(1f, 0.3f * camera.scale)))
    }
}

/** The back: aluminium, the black foot that wraps the bottom, and the marks printed on them. */
private fun backFace(draw: DrawScope, camera: IphoneModel3D.Camera, aluminium: Color, plastic: Color,
                     chrome: List<Color>) {
    val z = IphoneModel3D.BACK_Z - IphoneModel3D.SKIN
    val inset = IphoneModel3D.BACK_INSET
    // Everything printed on the back is placed as the back is seen: mm from the top left of the back.
    fun disc(mmX: Float, mmY: Float, radius: Float) =
        IphoneModel3D.disc(IphoneModel3D.WIDTH - mmX, mmY, radius, z)
    fun rect(mmX: Float, mmY: Float, w: Float, h: Float) = IphoneModel3D.rectBack(mmX, mmY, w, h, z)
    val outline = IphoneModel3D.outline(inset, z)
    val body = loop(camera, outline)
    val top = camera.project(IphoneModel3D.at(0f, 0f, z))
    val bottom = camera.project(IphoneModel3D.at(IphoneModel3D.WIDTH, IphoneModel3D.HEIGHT, z))
    // Bead-blasted aluminium: lit at the top, falling away towards the foot, on the same single light as the front.
    draw.drawPath(body, Brush.linearGradient(
        listOf(lerp(aluminium, Color.White, 0.20f), aluminium, lerp(aluminium, Color.Black, 0.22f)), top, bottom))
    draw.clipPath(body) {
        // The black plastic foot: the last 36 mm of the back, following the body's own rounding.
        val bandTop = IphoneModel3D.BAND_TOP
        val leftTop = IphoneModel3D.at(inset, bandTop, z)
        val rightTop = IphoneModel3D.at(IphoneModel3D.WIDTH - inset, bandTop, z)
        val foot = listOf(leftTop, rightTop) + outline.filter { it.y > rightTop.y + 1e-3f }
        draw.drawPath(loop(camera, foot), Brush.linearGradient(
            listOf(lerp(plastic, Color.White, 0.14f), plastic, lerp(plastic, Color.Black, 0.40f)), top, bottom))
        // The seam where the plastic meets the metal: a hair of shadow, which is what tells the materials apart.
        draw.drawLine(Color.Black.copy(alpha = 0.42f), camera.project(leftTop), camera.project(rightTop),
            strokeWidth = maxOf(1f, 0.16f * camera.scale))
        // The camera in the corner: a chrome ring, deep glass, and the one catch of light a lens shows.
        val camX = 11.5f
        val camY = 8.6f
        // The bezel round the lens is polished, so it is the light metal of the band, not the shade at its edge.
        draw.drawPath(loop(camera, disc(camX, camY, 3.8f)), Brush.linearGradient(
            listOf(lerp(chrome.first(), Color.White, 0.25f), chrome.getOrElse(1) { chrome.last() }),
            camera.project(IphoneModel3D.atBack(camX - 4f, camY - 4f, z)),
            camera.project(IphoneModel3D.atBack(camX + 4f, camY + 4f, z))))
        draw.drawPath(loop(camera, disc(camX, camY, 3.0f)), Color(0xFF0D1015))
        draw.drawPath(loop(camera, disc(camX, camY, 1.9f)), Brush.radialGradient(
            listOf(Color(0xFF33445F), Color(0xFF06080C)),
            center = camera.project(IphoneModel3D.atBack(camX - 0.7f, camY - 0.8f, z)),
            radius = 1.9f * camera.scale))
        draw.drawPath(loop(camera, disc(camX - 1.15f, camY - 1.35f, 0.62f)), Color.White.copy(alpha = 0.5f))
        // The apple and its leaf, dark against the metal.
        val mark = IphoneModel3D.APPLE_INK.copy(alpha = 0.88f)
        draw.drawPath(loop(camera, IphoneModel3D.appleBack(z)), mark)
        draw.drawPath(loop(camera, IphoneModel3D.leafBack(z)), mark)
        // The wordmark and the two lines of print. At this size they are a smudge of ink, so they are drawn as one
        // rather than turned into letters nobody could read.
        bar(draw, camera, rect(22.75f, 61.3f, 15.5f, 2.6f), 0.26f)
        bar(draw, camera, rect(17.5f, 68.35f, 26.0f, 0.85f), 0.18f)
        bar(draw, camera, rect(19.0f, 71.15f, 23.0f, 0.85f), 0.18f)
        // "8GB" in its thin box, just above the foot.
        draw.drawPath(loop(camera, rect(24.4f, 73.2f, 12.2f, 5.4f)),
            IphoneModel3D.APPLE_INK.copy(alpha = 0.5f), style = Stroke(width = maxOf(1f, 0.28f * camera.scale)))
        bar(draw, camera, rect(27.0f, 75.05f, 7.0f, 1.7f), 0.30f)
    }
    // The band's edge catching the light round the back, so the metal reads as one piece wrapping the whole phone.
    draw.drawPath(body, chrome.first().copy(alpha = 0.32f), style = Stroke(width = maxOf(1f, 0.2f * camera.scale)))
}

/** A bar of print over a rectangle of a face: the ink of a line of text at a size nobody could read. */
private fun bar(draw: DrawScope, camera: IphoneModel3D.Camera, where: List<IphoneModel3D.V3>, alpha: Float) {
    draw.drawPath(loop(camera, where), IphoneModel3D.APPLE_INK.copy(alpha = alpha))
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
