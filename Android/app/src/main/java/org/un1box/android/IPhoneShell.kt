package org.un1box.android

import android.graphics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import kotlin.math.*

/**
 * Convex sections run from the glass through the rim to the back.
 * The A1203 has an extra vertex on each side for its antenna seam.
 * https://www.ifixit.com/Device/iPhone_1st_Generation
 */
internal class DeviceShell(skin: DeviceSkin, private val hw: DeviceHardware) {
    private val tablet = hw == DeviceHardware.PAD
    private val halfWidth = skin.width / 2
    private val halfHeight = skin.height / 2
    private val radius = skin.corner
    val frontDepth = hw.depth / 2
    private val powerWidth = if (tablet) 13f else 10.5f
    private val keyX = if (tablet) halfWidth else -halfWidth
    private val volumeStep = if (tablet) 12f else 9f
    data class Key(val id: Int, val label: String, val tag: String, val x: Float, val y: Float, val z: Float)
    val keys = buildList {
        add(Key(GuestButton.POWER, "Sleep/Wake", "device_sleep_wake", hw.powerX, -halfHeight - .4f, hw.keyDepth))
        hw.volumeY?.let { y ->
            add(Key(GuestButton.VOLUME_UP, "Volume up", "device_volume_up", keyX, y, hw.keyDepth))
            add(Key(GuestButton.VOLUME_DOWN, "Volume down", "device_volume_down", keyX, y + volumeStep, hw.keyDepth))
        }
    }
    private val aluminium = when {
        skin.case != CaseColour.ORIGINAL -> skin.rim[1].toArgb()
        hw == DeviceHardware.PHONE -> 0xffa7a9a7.toInt()
        else -> 0xffc7cacf.toInt()
    }
    private val chrome = if (skin.case == CaseColour.ORIGINAL) 0xffe6ebf2.toInt() else skin.rim.first().toArgb()
    private val black = 0xff17191d.toInt()
    private val ink = 0xff37393c.toInt()
    private val body = if (skin.case != CaseColour.ORIGINAL) skin.case.face.toArgb() else when {
        hw.plastic -> 0xff16171b.toInt()
        hw == DeviceHardware.PHONE_5 -> 0xff444752.toInt()
        else -> aluminium
    }
    private val keyMetal = when {
        hw == DeviceHardware.PHONE_5 -> body
        hw.flat || hw.plastic || hw == DeviceHardware.TOUCH_4 -> chrome
        else -> black
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val matrix = Matrix()
    private val values = FloatArray(9)
    // Share an analytic normal between adjoining curved faces. Each vertex
    // stores its unrotated position and normal; only the projected attributes
    // change during a drag.
    private class Vertex(
        val x: Float, val y: Float, val z: Float,
        val nx: Float, val ny: Float, val nz: Float,
    ) {
        var point = Offset.Zero
        var light = 0f
        var facing = 0f
    }

    private fun section(inset: Float, depth: Float, radial: Float = 1f, axial: Float = 0f) = buildList {
        val r = radius - inset
        val length = sqrt(radial * radial + axial * axial)
        val side = radial / length
        val normalZ = axial / length
        repeat(4) { corner ->
            val x = (halfWidth - radius) * (if (corner == 0 || corner == 3) 1f else -1f)
            val y = (halfHeight - radius) * (if (corner < 2) 1f else -1f)
            if (hw == DeviceHardware.PHONE && (corner == 0 || corner == 2)) {
                add(Vertex(x + sign(x) * r, antennaY, depth, sign(x) * side, 0f, normalZ))
            }
            for (step in 0..24) {
                val angle = (corner + step / 24f) * PI.toFloat() / 2
                val u = cos(angle)
                val v = sin(angle)
                add(Vertex(x + r * u, y + r * v, depth, u * side, v * side, normalZ))
            }
        }
    }

    private val antennaY = 35.5f
    private val sections = buildList {
        val d = frontDepth
        add(section(hw.lip, d, 0f, 1f))
        if (hw.flat) {
            val bevel = if (hw == DeviceHardware.PHONE_4) 1.15f else .56f
            add(section(hw.lip - .15f, d - .08f, .5f, .86f))
            add(section(.12f, d - bevel + .13f, .83f, .55f))
            add(section(0f, d - bevel))
            add(section(0f, -d + bevel))
            add(section(.12f, -d + bevel - .13f, .83f, -.55f))
            add(section(hw.shoulder, -d, 0f, -1f))
        } else {
            add(section(hw.lip * .79f, d - .03f, .25f, .97f))
            add(section(hw.lip * .32f, d - .21f, .63f, .78f))
            add(section(.09f, d - .49f, .92f, .39f))
            add(section(0f, d - .91f))
            val bend = when {
                tablet -> -1.2f
                hw == DeviceHardware.TOUCH -> -1.45f
                hw.isPod -> 1.25f
                hw.plastic -> 2.45f
                else -> -.9f
            }
            if (hw.plastic) add(section(0f, d - 2.46f))
            add(section(0f, bend))
            // The profile is elliptical. Its normal follows the derivative
            // of the profile and is tangent to the back at the last ring.
            for (i in 1..24) {
                val theta = i * PI.toFloat() / 48
                val u = cos(theta)
                val v = sin(theta)
                add(section(hw.shoulder * (1f - u), bend - (d + bend) * v, (d + bend) * u, -hw.shoulder * v))
            }
        }
    }

    private fun shade(base: Int, factor: Float) = highlight(base, factor, 0f)

    private fun highlight(base: Int, factor: Float, specular: Float): Int {
        fun channel(value: Int) = (value * factor + specular).roundToInt().coerceIn(0, 255)
        return Color.rgb(channel(Color.red(base)), channel(Color.green(base)), channel(Color.blue(base)))
    }

    // Reuse the attribute arrays. A single triangle batch gives continuous
    // colour interpolation across the arcs, without a stroke on each quad.
    private val positions = FloatArray(sections.size * sections.first().size * 12)
    private val colours = IntArray(positions.size / 2)
    private var count = 0
    private val meshPaint = Paint().apply { color = Color.WHITE }

    private fun emit(v: Vertex, colour: Int) {
        positions[count * 2] = v.point.x
        positions[count * 2 + 1] = v.point.y
        colours[count++] = colour
    }

    private fun metal(v: Vertex, antenna: Boolean): Int {
        val light = v.light
        val slope = .038f * v.x / halfWidth - .061f * v.y / halfHeight
        if (antenna) return shade(black, .87f + .18f * v.facing + light * .51f + slope)
        return shade(aluminium, .78f + .18f * v.facing + .23f * light + slope)
    }

    private fun surfaceColour(v: Vertex, strip: Int, antenna: Boolean): Int {
        val light = v.light
        if (strip == 0) return ink
        if (hw == DeviceHardware.PHONE && strip >= 4) return metal(v, antenna)
        if (tablet) return metal(v, false)
        val band = exp(-40f * (light - .16f).pow(2))
        if (hw.flat && strip == 3) return shade(body, .92f + light * .34f + .08f * band)
        if (hw == DeviceHardware.PHONE_4 && (strip == 1 || strip == 5)) return black
        if (hw.plastic && strip >= 5) return highlight(body, .88f + light * .46f, 42f * band)
        val polish = .71f + .31f * light + .26f * band + .09f * sin(13f * light)
        return shade(chrome, polish)
    }

    private fun drawHull(canvas: Canvas, pose: PhonePose) {
        count = 0
        for (ring in sections) for (v in ring) {
            v.point = pose.project(v.x, v.y, v.z)
            val normal = pose.project(v.nx, v.ny, v.nz)
            v.light = -.34f * normal.x - .52f * normal.y
            v.facing = (pose.sp * v.ny + pose.cp * (pose.cy * v.nz - pose.sy * v.nx)).coerceAtLeast(0f)
        }
        for (i in 0 until sections.lastIndex) {
            val ring = sections[i]
            val next = sections[i + 1]
            for (j in ring.indices) {
                val k = (j + 1) % ring.size
                val a = ring[j]
                val b = ring[k]
                val c = next[k]
                val d = next[j]
                val u = b.point - a.point
                val v = d.point - a.point
                if (u.x * v.y - u.y * v.x >= 0f) continue
                val antenna = hw == DeviceHardware.PHONE && (a.y + b.y) / 2 > antennaY
                val ca = surfaceColour(a, i, antenna)
                val cc = surfaceColour(c, i, antenna)
                emit(a, ca)
                emit(b, surfaceColour(b, i, antenna))
                emit(c, cc)
                emit(a, ca)
                emit(c, cc)
                emit(d, surfaceColour(d, i, antenna))
            }
        }
        // Close the back using the exact boundary vertices of the shoulder.
        // On the 2G the fan centre sits on the seam, so no triangle crosses
        // from the aluminium into the black antenna cover.
        if (pose.facing < 0f) {
            val rim = sections.last()
            val hub = rearHub
            hub.point = pose.project(0f, hub.y, hub.z)
            hub.light = .34f * pose.sy - .52f * pose.sp * pose.cy
            hub.facing = -pose.facing
            for (j in rim.indices) {
                val a = rim[j]
                val b = rim[(j + 1) % rim.size]
                val antenna = hw == DeviceHardware.PHONE && (a.y + b.y) / 2 > antennaY
                emit(hub, metal(hub, antenna))
                emit(a, metal(a, antenna))
                emit(b, metal(b, antenna))
            }
        }
        if (count > 0) canvas.drawVertices(Canvas.VertexMode.TRIANGLES, count * 2, positions, 0,
            null, 0, colours, 0, null, 0, 0, meshPaint)
    }

    private val rearHub = Vertex(0f, if (hw == DeviceHardware.PHONE) antennaY else 0f, -frontDepth, 0f, 0f, -1f)

    fun draw(canvas: Canvas, center: Offset, px: Float, pose: PhonePose) {
        canvas.save()
        canvas.translate(center.x, center.y)
        canvas.scale(px, px)
        // Raised switches are silhouetted even when the tangent plane
        // itself is edge-on. The hull occludes their far edges.
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 1.25f
        paint.color = keyMetal
        fun raised(x: Float, y: Float, dx: Float, dy: Float) {
            val a = pose.project(x, y, hw.keyDepth)
            val b = pose.project(x + dx, y + dy, hw.keyDepth)
            canvas.drawLine(a.x, a.y, b.x, b.y, paint)
        }
        raised(hw.powerX - powerWidth / 2 + .5f, -halfHeight - .13f, powerWidth - 1f, 0f)
        hw.volumeY?.let { volume ->
            val edge = keyX + sign(keyX) * .12f
            if (hw.flat || hw == DeviceHardware.TOUCH_4) {
                raised(edge, volume - 2.1f, 0f, 4.2f)
                raised(edge, volume + volumeStep - 2.1f, 0f, 4.2f)
            } else {
                raised(edge, volume - 4.2f, 0f, volumeStep + 8.4f)
            }
            if (!hw.isPod) raised(edge, volume - (if (tablet) 23.6f else 14.4f), 0f, if (tablet) 8f else 4.8f)
        }
        drawHull(canvas, pose)
        paint.style = Paint.Style.FILL
        // Draw fittings in local tangent planes. Each basis includes the
        // same rotation and depth as the vertex positions above.
        fun plane(origin: Offset, u: Offset, v: Offset, draw: Canvas.() -> Unit) {
            values[0] = u.x; values[1] = v.x; values[2] = origin.x
            values[3] = u.y; values[4] = v.y; values[5] = origin.y
            values[8] = 1f
            matrix.setValues(values)
            canvas.save()
            canvas.concat(matrix)
            draw.invoke(canvas)
            canvas.restore()
        }
        val x = pose.project(1f, 0f, 0f)
        val y = pose.project(0f, 1f, 0f)
        val z = pose.project(0f, 0f, 1f)
        if (tablet) {
            if (pose.facing < 0f) plane(z * -frontDepth, -x, y) { tabletRear() }
            if (pose.sy < 0f) plane(x * halfWidth, z, y) {
                pill(.1f, -95f, 4.3f, -85f, black)
                pill(.6f, -94f, 3.8f, -89f, ink)
                pill(.5f, -88f, 3.4f, -86f, 0xffe26b31.toInt())
                pill(-.2f, -76.4f, 4.4f, -52.4f, black)
                pill(.3f, -76f, 3.9f, -64.6f, ink)
                pill(.3f, -64.2f, 3.9f, -52.8f, ink)
            }
            if (pose.sp < 0f) plane(y * -halfHeight, x, z) {
                jack(-72f, 2f)
                dot(-63f, 2f, .65f, black)
                pill(62.65f, 0f, 75.65f, 4.2f, black)
            }
            if (pose.sp > 0f) plane(y * halfHeight, x, z) {
                dock(1.9f)
                for (i in 0..2) {
                    val left = 43f + i * 11f
                    pill(left, .5f, left + 9.8f, 3.6f, ink)
                    for (j in 0..8) for (row in 0..1) dot(left + .9f + j, 1.55f + row, .38f, Color.BLACK)
                }
            }
            canvas.restore()
            return
        }
        if (pose.facing < 0f) plane(z * -frontDepth, -x, y) { rear(pose) }
        if (pose.sy > 0f) plane(x * -halfWidth, z, y) { leftSide() }
        if (pose.sy < 0f && hw.flat) plane(x * halfWidth, z, y) { simSlot() }
        if (pose.sp < 0f) plane(y * -halfHeight, x, z) { topEdge() }
        if (pose.sp > 0f) plane(y * halfHeight, x, z) { bottomEdge() }
        canvas.restore()
    }

    private fun Canvas.leftSide() {
        val volume = hw.volumeY ?: return
        val z = hw.keyDepth
        if (hw.flat) antennaBreaks()
        if (!hw.isPod) {
            pill(z - 1.8f, volume - 15.3f, z + 1.8f, volume - 9f, Color.BLACK)
            pill(z - 1.42f, volume - 15f, z + 1.4f, volume - 9.3f, keyMetal)
            pill(z - 1.1f, volume - 14.5f, z - .65f, volume - 9.8f, 0xffe9692c.toInt())
        }
        if (hw.flat) {
            repeat(2) { index ->
                val y = volume + index * volumeStep
                dot(0f, y, 2.77f, black)
                dot(0f, y, 2.55f, keyMetal)
                dot(0f, y, 2.29f, body)
                val glyph = if (hw == DeviceHardware.PHONE_5) chrome else ink
                pill(-1.3f, y - .12f, 1.3f, y + .12f, glyph)
                if (index == 0) pill(-.12f, y - 1.3f, .12f, y + 1.3f, glyph)
            }
        } else {
            val end = volume + volumeStep
            pill(z - 1.65f, volume - 4.7f, z + 1.65f, end + 4.7f, Color.BLACK)
            if (hw == DeviceHardware.TOUCH_4) {
                for (y in floatArrayOf(volume, end)) pill(z - 1.35f, y - 3.9f, z + 1.35f, y + 3.9f, keyMetal)
            } else {
                pill(z - 1.38f, volume - 4.4f, z + 1.38f, end + 4.4f, keyMetal)
                pill(z - .96f, volume - 3.7f, z - .61f, end + 3.7f, 0xff787b82.toInt())
            }
        }
    }

    private fun Canvas.antennaBreaks() {
        val span = frontDepth - if (hw == DeviceHardware.PHONE_4) 1.1f else .5f
        paint.color = black
        // The upper split belongs above the mute rocker, clear of its well.
        val upper = min(-halfHeight + 10.8f, checkNotNull(hw.volumeY) - 17f)
        val lower = halfHeight - 11.6f
        drawRect(-span, upper - .38f, span, upper + .38f, paint)
        drawRect(-span, lower - .38f, span, lower + .38f, paint)
    }

    private fun Canvas.simSlot() {
        antennaBreaks()
        val h = if (hw == DeviceHardware.PHONE_4) 8.6f else 7.8f
        pill(-1.9f, -h, 1.9f, h, black)
        pill(-1.73f, -h + .16f, 1.73f, h - .16f, body)
        dot(0f, h - 1.8f, .53f, Color.BLACK)
    }

    private fun Canvas.jack(x: Float, y: Float) {
        dot(x, y, 2.6f, ink)
        dot(x, y, 2.28f, chrome)
        dot(x, y, 1.99f, Color.BLACK)
        dot(x + .22f, y + .16f, 1.44f, 0xff161821.toInt())
    }

    private fun Canvas.topEdge() {
        val z = hw.keyDepth
        if (!hw.isPod && hw != DeviceHardware.PHONE_5) jack(-18.5f, z)
        if (!hw.isPod && !hw.flat) {
            pill(-9f, z - 1.8f, 9f, z + 1.8f, ink)
            pill(-8.8f, z - 1.6f, 8.8f, z + 1.6f, if (hw.plastic) body else aluminium)
            dot(-7.3f, z, .55f, Color.BLACK)
        }
        if (hw == DeviceHardware.PHONE_4) dot(-13f, 0f, .56f, Color.BLACK)
        val x = hw.powerX
        val w = powerWidth / 2
        pill(x - w, z - 1.78f, x + w, z + 1.78f, Color.BLACK)
        pill(x - w + .24f, z - 1.54f, x + w - .24f, z + 1.54f, keyMetal)
        pill(x - w + 1f, z - 1.16f, x + w - 1f, z - .93f, 0xff9a9ea5.toInt())
    }

    private fun Canvas.bottomEdge() {
        val z = hw.keyDepth
        if (hw == DeviceHardware.PHONE_5) {
            jack(-21.7f, 0f)
            pill(-4.5f, -1.7f, 4.5f, 1.7f, chrome)
            pill(-4.17f, -1.38f, 4.17f, 1.38f, Color.BLACK)
            for (side in intArrayOf(-1, 1)) {
                dot(side * 6.7f, 0f, .87f, black)
                dot(side * 6.7f, 0f, .48f, body)
                for (col in 0 until (if (side < 0) 5 else 13)) {
                    for (row in 0..1) dot(side * (9f + col * 1.32f), row * 1.38f - .69f, .51f, Color.BLACK)
                }
            }
            return
        }
        dock(z)
        if (hw.isPod) {
            jack(20.3f, z)
            if (hw == DeviceHardware.TOUCH_4) pill(-21f, z - .8f, -14f, z + .8f, Color.BLACK)
            return
        }
        for (side in intArrayOf(-1, 1)) {
            if (hw != DeviceHardware.PHONE) {
                dot(side * 12.35f, z, .82f, black)
                dot(side * 12.35f, z, .5f, aluminium)
                pill(side * 18f - 3.9f, z - 1.65f, side * 18f + 3.9f, z + 1.65f, ink)
            }
            for (col in 0..6) for (row in 0..2) {
                val x = if (hw == DeviceHardware.PHONE) 13f + col * 1.3f else 15f + col
                dot(side * x, z - 1f + row, .38f, Color.BLACK)
            }
        }
    }

    private fun Canvas.dock(z: Float) {
        pill(-11.1f, z - 2.35f, 11.1f, z + 2.35f, aluminium)
        pill(-10.8f, z - 2.09f, 10.8f, z + 2.09f, Color.BLACK)
        pill(-9f, z - 1.18f, 9f, z - .15f, ink)
        paint.color = 0xffab9365.toInt()
        repeat(30) {
            val x = -8.22f + it * .56f
            drawRect(x, z - .97f, x + .21f, z - .37f, paint)
        }
    }

    private fun Canvas.pill(l: Float, t: Float, r: Float, b: Float, color: Int) {
        paint.color = color
        val radius = min(r - l, b - t) * .44f
        drawRoundRect(l, t, r, b, radius, radius, paint)
    }
    private fun Canvas.dot(x: Float, y: Float, r: Float, color: Int) {
        paint.color = color
        drawCircle(x, y, r, paint)
    }

    // Build outlines at a fixed, large em size. Measuring at 1–5 px
    // quantizes glyph advances before the canvas applies its mm scale.
    private fun engraving(text: String, em: Float, baseline: Float, maxWidth: Float): Path {
        val font = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = 128f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            hinting = Paint.HINTING_OFF
        }
        val width = font.measureText(text)
        val factor = min(em / font.textSize, maxWidth / width)
        return Path().apply {
            font.getTextPath(text, 0, text.length, -width / 2f, 0f, this)
            transform(Matrix().apply {
                setScale(factor, factor)
                postTranslate(0f, baseline)
            })
        }
    }

    private fun Canvas.appleMark(color: Int = black) {
        paint.color = color
        path.rewind()
        path.moveTo(0f, -28f)
        path.cubicTo(-8f, -32f, -9f, -22f, -4f, -17f)
        path.cubicTo(-2.6f, -15.5f, -1f, -18.3f, 1.5f, -17f)
        path.cubicTo(4f, -15.8f, 5f, -17.7f, 6.5f, -21f)
        path.cubicTo(3f, -22.4f, 3.6f, -26f, 6f, -27f)
        path.cubicTo(4f, -30f, 2f, -29f, 0f, -28f)
        path.moveTo(0f, -29f)
        path.cubicTo(-.2f, -31f, 1.6f, -33f, 3.4f, -33f)
        path.cubicTo(3.4f, -31f, 2f, -29f, 0f, -29f)
        drawPath(path, paint)
    }

    private val tabletName by lazy { engraving("iPad", 9.2f, 82f, 26f) }
    private val tabletCapacity by lazy { engraving("16GB", 3.7f, 89f, 11f) }
    private val tabletOrigin by lazy { engraving("Designed by Apple in California   Assembled in China", 2f, 96f, 65f) }
    private val tabletModel by lazy { engraving("Model A1219   FCC ID: BCG-E2381A   IC: 579C-E2381A", 2f, 99f, 65f) }

    private fun Canvas.tabletRear() {
        save()
        scale(2.35f, 2.35f)
        translate(0f, 24.7f)
        appleMark()
        restore()
        drawPath(tabletName, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .32f
        drawRoundRect(-6.5f, 84.6f, 6.5f, 90.7f, 1.1f, 1.1f, paint)
        paint.style = Paint.Style.FILL
        drawPath(tabletCapacity, paint)
        paint.color = ink
        drawPath(tabletOrigin, paint)
        drawPath(tabletModel, paint)
        save()
        translate(0f, 97f)
        scale(2f, 2f)
        drawPath(compliance, paint)
        restore()
    }

    private val labelY = when {
        hw.isPod -> 6f
        hw.flat -> halfHeight - 22f
        else -> 21.3f
    }
    private val wordmark = engraving(if (hw.isPod) "iPod" else "iPhone",
        if (hw.isPod) 6.6f else 4.65f, labelY, 18f)
    private val capacity = hw.capacity?.let { engraving(it, 2.08f, .76f, 5.85f) }
    private val originLine = engraving("Designed by Apple in California   Assembled in China", 1.18f, 0f, 37f)
    private val modelLine = engraving("Model No. ${hw.model}", 1.21f, 1.67f, 35f)
    private val compliance = engraving("FCC   CE   0682", 2.18f, 5.1f, 24f)
    private val rearOutline = Path()

    private fun Canvas.capacityBadge(y: Float) {
        val label = capacity ?: return
        save()
        translate(0f, y)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .16f
        drawRoundRect(-3.55f, -1.51f, 3.55f, 1.51f, .67f, .67f, paint)
        paint.style = Paint.Style.FILL
        drawPath(label, paint)
        restore()
    }

    private fun Canvas.lens(x: Float, y: Float, radius: Float, flash: Boolean = false) {
        dot(x, y, radius, 0xff242529.toInt())
        dot(x, y, radius * .95f, 0xffadb2b8.toInt())
        dot(x, y, radius * .86f, Color.BLACK)
        dot(x, y, radius * .65f, 0xff202535.toInt())
        dot(x, y, radius * .46f, 0xff080c13.toInt())
        dot(x - radius * .22f, y - radius * .25f, radius * .13f, 0xff7796c1.toInt())
        dot(x + radius * .24f, y + radius * .26f, radius * .08f, 0xff54529a.toInt())
        if (flash) {
            val fx = x + if (hw == DeviceHardware.PHONE_5) 8.7f else 6.1f
            if (hw == DeviceHardware.PHONE_5) dot(x + 4.68f, y, .49f, 0xff565963.toInt())
            dot(fx, y, 1.93f, ink)
            dot(fx, y, 1.66f, 0xffedeae1.toInt())
            dot(fx, y, 1.04f, 0xffd5c898.toInt())
            dot(fx - .35f, y - .4f, .4f, Color.WHITE)
        }
    }

    /** Long reflected light panels travel across the polished back as it turns. */
    private fun Canvas.finish(pose: PhonePose, w: Float, h: Float, base: Int, polished: Boolean) {
        val offset = w * pose.sy * .83f
        val shift = h * pose.sp * .32f
        paint.shader = if (polished) LinearGradient(-w + offset, -h * .33f + shift, w + offset, h * .33f + shift,
            intArrayOf(shade(base, .65f), highlight(base, .87f, 18f), highlight(base, .97f, 56f),
                highlight(base, .88f, 18f), shade(base, .78f), highlight(base, .93f, 24f), shade(base, .62f)),
            floatArrayOf(0f, .13f, .36f, .375f, .62f, .91f, 1f), Shader.TileMode.CLAMP)
        else LinearGradient(-w, -h, w, h, shade(base, 1.08f + pose.sy * .08f),
            shade(base, .79f + pose.sy * .08f), Shader.TileMode.CLAMP)
        drawRect(-w, -h, w, h, paint)
        paint.shader = null
    }

    private fun Canvas.rear(pose: PhonePose) {
        val w = halfWidth - hw.shoulder + .09f
        val h = halfHeight - hw.shoulder + .09f
        val r = radius - hw.shoulder
        rearOutline.rewind()
        rearOutline.addRoundRect(-w, -h, w, h, r, r, Path.Direction.CW)
        save()
        clipPath(rearOutline)
        val mark = when {
            hw.isPod -> 0xff878c94.toInt()
            hw.plastic || hw == DeviceHardware.PHONE_4 -> 0xffd1d2d6.toInt()
            else -> black
        }
        when (hw) {
            DeviceHardware.PHONE -> {
                // Coordinates are already in the rear basis. Negative X
                // is the viewer's left when looking at the back.
                lens(-20.45f, -47.45f, 2.55f)
            }
            DeviceHardware.PHONE_3G, DeviceHardware.PHONE_3GS -> {
                finish(pose, w, h, body, true)
                lens(-20.15f, -46.75f, 2.85f)
            }
            DeviceHardware.PHONE_4 -> {
                finish(pose, w, h, 0xff090a0d.toInt(), true)
                lens(-22.2f, -50.2f, 3.08f, flash = true)
            }
            DeviceHardware.PHONE_5 -> {
                finish(pose, w, h, body, false)
                val band = h - 10.1f
                for (side in intArrayOf(-1, 1)) {
                    save()
                    if (side < 0) scale(1f, -1f)
                    clipRect(-w, band, w, h)
                    finish(pose, w, h, 0xff090a0d.toInt(), true)
                    restore()
                }
                lens(-21.95f, -55.55f, 3.16f, flash = true)
            }
            DeviceHardware.TOUCH, DeviceHardware.TOUCH_2, DeviceHardware.TOUCH_3, DeviceHardware.TOUCH_4 -> {
                finish(pose, w, h, chrome, true)
                when (hw) {
                    DeviceHardware.TOUCH -> {
                        paint.color = black
                        drawRoundRect(-w - 2f, -h - 2f, -9f, -h + 8.6f, .75f, .75f, paint)
                    }
                    DeviceHardware.TOUCH_4 -> {
                        lens(-20.9f, -47.25f, 2.35f)
                        dot(-15.75f, -47.25f, .61f, ink)
                    }
                    else -> pill(-w, -h, -w + 21.6f, -h + 7.3f, black)
                }
            }
            DeviceHardware.PAD -> error("iPad has its own rear panel")
        }

        save()
        if (hw.isPod) {
            translate(0f, 9.7f)
            scale(.84f, .84f)
        } else if (hw.flat) translate(0f, -2f)
        appleMark(mark)
        restore()
        paint.color = if (hw == DeviceHardware.PHONE_3G) 0xff7c7e82.toInt() else mark
        drawPath(wordmark, paint)
        val printY = when {
            hw.isPod -> 35.5f
            hw.flat -> labelY + 4f
            else -> 25f
        }
        capacityBadge(if (hw.isPod) 31.7f else 30.2f)
        translate(0f, printY)
        if (hw == DeviceHardware.PHONE || hw == DeviceHardware.PHONE_5) paint.color = 0xff222328.toInt()
        drawPath(originLine, paint)
        drawPath(modelLine, paint)
        if (hw.flat || hw.isPod) drawPath(compliance, paint)
        restore()
    }
}
