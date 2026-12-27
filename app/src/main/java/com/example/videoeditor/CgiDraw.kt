package com.example.videoeditor

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.asin
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Puts a [CgiFrame] on an Android canvas: sky, triangles, glows and particles, then the lens effects. */
internal class CgiDrawer(private val density: Float) {
    private val verts = FloatArray(BATCH * 6)
    private val colors = IntArray(BATCH * 6)
    private var batched = 0
    private val triPaint = Paint().apply { color = Color.WHITE }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val layerPaint = Paint()
    private val gradients = HashMap<Long, RadialGradient>()
    private val matrix = Matrix()
    private val path = Path()
    private var sky: LinearGradient? = null
    private var skyKey = ""

    private val raster = CgiRaster()
    private val composePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var target: Bitmap? = null

    /**
     * [view] is the whole drawing area and [shot] the part that will be exported.
     * [scaleX], [scaleY] are the pixels per view unit of the picture drawn (0.5 draws at half size).
     * [afterFloor] draws editor helpers (the grid) above the ground and below the objects.
     */
    fun draw(
        cv: Canvas, scene: CgiScene, frame: CgiFrame, view: RectF, shot: RectF, yaw: Float,
        wire: Boolean = false, scaleX: Float = 1f, scaleY: Float = scaleX, afterFloor: ((Canvas) -> Unit)? = null
    ) {
        val adjusted = !scene.adjust.isNeutral
        if (adjusted) {
            layerPaint.reset()
            layerPaint.colorFilter = ColorMatrixColorFilter(adjustMatrix(scene.adjust))
            cv.saveLayer(view, layerPaint)
        }
        drawSky(cv, scene.world, view, yaw)
        if (wire) geometry(cv, frame, view, true, afterFloor) else solid(cv, scene, frame, view, scaleX, scaleY, afterFloor)
        if (adjusted) cv.restore()
        lens(cv, scene, shot)
    }

    private fun index(f: CgiFrame, i: Int): Int = (f.order[i] and CgiFrame.INDEX_MASK).toInt()

    /**
     * Solid triangles with a depth buffer: the nearest surface shows, whatever order the items were built in.
     * Ground and shadows are drawn first, then the grid, then the objects, then the glows and particles,
     * and last the blend layers (add, screen, ...).
     */
    private fun solid(
        cv: Canvas, s: CgiScene, f: CgiFrame, view: RectF, scaleX: Float, scaleY: Float, afterFloor: ((Canvas) -> Unit)?
    ) {
        val w = max(1, (view.width() * scaleX).roundToInt())
        val h = max(1, (view.height() * scaleY).roundToInt())
        raster.reset(w, h, view.left, view.top, scaleX, scaleY)
        var i = 0
        while (i < f.count && f.layer[index(f, i)].toInt() <= CgiFrame.SHADOW) {
            val t = index(f, i)
            if (f.layer[t].toInt() == CgiFrame.FLOOR) raster.triangle(f, t, CgiRaster.MODE_OPAQUE, 1f)
            else raster.triangle(f, t, CgiRaster.MODE_SHADOW, SHADOW_ALPHA)
            i++
        }
        present(cv, view, null)
        afterFloor?.invoke(cv)
        raster.clearColor()
        while (i < f.count && f.layer[index(f, i)].toInt() == CgiFrame.MAIN) {
            raster.triangle(f, index(f, i), CgiRaster.MODE_OPAQUE, 1f)
            i++
        }
        present(cv, view, null)
        var sprite = 0
        while (sprite < f.sprites.size) {
            val sp = f.sprites[sprite++]
            if (spriteVisible(sp, view, scaleX, scaleY)) drawSprite(cv, sp)
        }
        while (i < f.count) {
            val layer = f.layer[index(f, i)].toInt()
            raster.clearColor()
            raster.clearLayerDepth()
            while (i < f.count && f.layer[index(f, i)].toInt() == layer) {
                raster.triangle(f, index(f, i), CgiRaster.MODE_LAYER, 1f)
                i++
            }
            present(cv, view, blendMode(f.blends[layer - CgiFrame.BLEND_BASE]))
        }
    }

    /** Copies the picture so far onto the canvas. */
    private fun present(cv: Canvas, view: RectF, mode: BlendMode?) {
        val w = raster.w
        val h = raster.h
        val current = target
        val bmp = if (current != null && current.width == w && current.height == h) current else {
            current?.recycle()
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { target = it }
        }
        bmp.setPixels(raster.pix, 0, w, 0, 0, w, h)
        composePaint.blendMode = mode
        cv.drawBitmap(bmp, null, view, composePaint)
    }

    /** A glow or particle is hidden when the surface in front of it is nearer than it, by more than a quarter of its distance. */
    private fun spriteVisible(s: CgiSprite, view: RectF, scaleX: Float, scaleY: Float): Boolean {
        val x = ((s.x - view.left) * scaleX).toInt()
        val y = ((s.y - view.top) * scaleY).toInt()
        if (x < 0 || y < 0 || x >= raster.w || y >= raster.h) return true
        val surface = raster.zb[y * raster.w + x]
        if (surface <= 0f) return true
        return s.depth <= (1f / surface) * 1.25f
    }

    private fun drawSky(cv: Canvas, w: CgiWorld, view: RectF, yaw: Float) {
        val key = "${w.skyTop}:${w.skyBottom}:${view.top}:${view.bottom}"
        if (key != skyKey) {
            skyKey = key
            sky = LinearGradient(0f, view.top, 0f, view.bottom, w.skyTop, w.skyBottom, Shader.TileMode.CLAMP)
        }
        fill.reset()
        fill.shader = sky
        cv.drawRect(view, fill)
        fill.shader = null
        if (w.stars <= 0f) return
        fill.isAntiAlias = true
        val n = (w.stars.coerceAtMost(1f) * 160f).toInt()
        for (i in 0 until n) {
            var x = unit(i, 1) + yaw * 0.16f
            x -= floor(x)
            val y = unit(i, 2) * 0.62f
            fill.color = Color.argb((70 + unit(i, 3) * 150).toInt(), 255, 255, 255)
            cv.drawCircle(view.left + x * view.width(), view.top + y * view.height(), (0.4f + unit(i, 4) * 0.8f) * density, fill)
        }
    }

    private fun unit(i: Int, k: Int): Float {
        var x = i * 374761393 + k * 668265263 + 1013
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        return (x and 0xFFFF) / 65535f
    }

    private fun geometry(cv: Canvas, f: CgiFrame, view: RectF, wire: Boolean, afterFloor: ((Canvas) -> Unit)?) {
        var i = 0
        var sprite = 0
        var floorDone = false
        fun floorIsDone() {
            if (floorDone) return
            flush(cv)
            afterFloor?.invoke(cv)
            floorDone = true
        }
        while (i < f.count) {
            val index = (f.order[i] and CgiFrame.INDEX_MASK).toInt()
            val layer = f.layer[index].toInt()
            when {
                layer == CgiFrame.FLOOR -> {
                    if (wire) lines(cv, f, index) else push(cv, f, index)
                    i++
                }
                layer == CgiFrame.SHADOW -> {
                    floorIsDone()
                    cv.saveLayerAlpha(view, 72)
                    while (i < f.count) {
                        val at = (f.order[i] and CgiFrame.INDEX_MASK).toInt()
                        if (f.layer[at].toInt() != CgiFrame.SHADOW) break
                        if (!wire) push(cv, f, at)
                        i++
                    }
                    flush(cv)
                    cv.restore()
                }
                layer == CgiFrame.MAIN -> {
                    floorIsDone()
                    while (sprite < f.sprites.size && f.sprites[sprite].depth > f.depth[index]) {
                        flush(cv)
                        drawSprite(cv, f.sprites[sprite++])
                    }
                    if (wire) lines(cv, f, index) else push(cv, f, index)
                    i++
                }
                else -> {
                    floorIsDone()
                    flush(cv)
                    while (sprite < f.sprites.size) drawSprite(cv, f.sprites[sprite++])
                    layerPaint.reset()
                    layerPaint.blendMode = blendMode(f.blends[layer - CgiFrame.BLEND_BASE])
                    cv.saveLayer(view, layerPaint)
                    while (i < f.count) {
                        val at = (f.order[i] and CgiFrame.INDEX_MASK).toInt()
                        if (f.layer[at].toInt() != layer) break
                        if (wire) lines(cv, f, at) else push(cv, f, at)
                        i++
                    }
                    flush(cv)
                    cv.restore()
                }
            }
        }
        floorIsDone()
        flush(cv)
        while (sprite < f.sprites.size) drawSprite(cv, f.sprites[sprite++])
    }

    private fun blendMode(b: CgiBlend): BlendMode = when (b) {
        CgiBlend.NORMAL -> BlendMode.SRC_OVER
        CgiBlend.ADD -> BlendMode.PLUS
        CgiBlend.SCREEN -> BlendMode.SCREEN
        CgiBlend.MULTIPLY -> BlendMode.MULTIPLY
        CgiBlend.OVERLAY -> BlendMode.OVERLAY
    }

    private fun push(cv: Canvas, f: CgiFrame, index: Int) {
        System.arraycopy(f.xy, index * 6, verts, batched * 6, 6)
        System.arraycopy(f.color, index * 3, colors, batched * 3, 3)
        batched++
        if (batched == BATCH) flush(cv)
    }

    private fun flush(cv: Canvas) {
        if (batched == 0) return
        cv.drawVertices(Canvas.VertexMode.TRIANGLES, batched * 6, verts, 0, null, 0, colors, 0, null, 0, 0, triPaint)
        batched = 0
    }

    private fun lines(cv: Canvas, f: CgiFrame, index: Int) {
        val i = index * 6
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = density * 0.8f
        linePaint.color = f.color[index * 3]
        path.rewind()
        path.moveTo(f.xy[i], f.xy[i + 1])
        path.lineTo(f.xy[i + 2], f.xy[i + 3])
        path.lineTo(f.xy[i + 4], f.xy[i + 5])
        path.close()
        cv.drawPath(path, linePaint)
    }

    private fun gradient(color: Int, type: CgiSpriteType): RadialGradient {
        val key = (color.toLong() shl 4) or type.ordinal.toLong()
        gradients[key]?.let { return it }
        if (gradients.size > 64) gradients.clear()
        val solid = color or (0xFF shl 24)
        val clear = color and 0xFFFFFF
        val middle = clear or ((if (type == CgiSpriteType.HALO) 0x50 else 0x90) shl 24)
        return RadialGradient(
            0f, 0f, 1f, intArrayOf(solid, middle, clear), floatArrayOf(0f, if (type == CgiSpriteType.HALO) 0.45f else 0.55f, 1f),
            Shader.TileMode.CLAMP
        ).also { gradients[key] = it }
    }

    private fun drawSprite(cv: Canvas, s: CgiSprite) {
        if (s.radius <= 0.3f) return
        fill.reset()
        fill.isAntiAlias = true
        val alpha = (s.alpha.coerceIn(0f, 1f) * 255f).toInt()
        when (s.type) {
            CgiSpriteType.HALO, CgiSpriteType.SMOKE -> {
                fill.shader = gradient(s.color, s.type)
                fill.alpha = if (s.type == CgiSpriteType.HALO) (alpha * 0.6f).toInt() else alpha
                if (s.type == CgiSpriteType.HALO) fill.blendMode = BlendMode.PLUS
                cv.save()
                cv.translate(s.x, s.y)
                cv.scale(s.radius, s.radius)
                cv.drawCircle(0f, 0f, 1f, fill)
                cv.restore()
            }
            CgiSpriteType.PETAL -> {
                fill.color = s.color
                fill.alpha = alpha
                cv.save()
                cv.translate(s.x, s.y)
                cv.rotate(s.angle)
                cv.drawOval(-s.radius, -s.radius * 0.55f, s.radius, s.radius * 0.55f, fill)
                cv.restore()
            }
            CgiSpriteType.SNOW -> {
                fill.color = s.color
                fill.alpha = alpha
                cv.drawCircle(s.x, s.y, s.radius, fill)
            }
            CgiSpriteType.RAIN -> {
                // A falling drop is a short streak, longer for drops that are nearer
                fill.style = android.graphics.Paint.Style.STROKE
                fill.strokeWidth = max(1f, s.radius * 0.25f)
                fill.color = s.color
                fill.alpha = alpha
                cv.drawLine(s.x, s.y, s.x - s.radius * 0.2f, s.y - s.radius * 1.8f, fill)
            }
        }
    }

    private fun adjustMatrix(a: CgiAdjust): ColorMatrix {
        val m = ColorMatrix()
        m.setSaturation(max(0f, 1f + a.saturation))
        val c = 1f + a.contrast * 0.8f
        val shift = 128f * (1f - c) + a.brightness * 90f
        m.postConcat(
            ColorMatrix(
                floatArrayOf(
                    c * (1f + 0.18f * a.warmth), 0f, 0f, 0f, shift,
                    0f, c, 0f, 0f, shift,
                    0f, 0f, c * (1f - 0.18f * a.warmth), 0f, shift,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        return m
    }

    /** Vignette and mask, on the exported part only. */
    private fun lens(cv: Canvas, scene: CgiScene, shot: RectF) {
        val vignette = scene.world.vignette
        if (vignette > 0f) {
            fill.reset()
            val radius = hypot(shot.width(), shot.height()) / 2f
            val edge = Color.argb((vignette.coerceAtMost(1f) * 235f).toInt(), 0, 0, 0)
            fill.shader = RadialGradient(
                shot.centerX(), shot.centerY(), max(1f, radius), intArrayOf(0, 0, edge), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
            cv.drawRect(shot, fill)
            fill.shader = null
        }
        drawMask(cv, scene.mask, shot)
    }

    private fun drawMask(cv: Canvas, mask: CgiMask, shot: RectF) {
        if (mask.shape == CgiMaskShape.NONE) return
        val size = mask.size.coerceIn(0.1f, 1f)
        val feather = mask.feather.coerceIn(0f, 1f)
        fill.reset()
        fill.isAntiAlias = true
        fill.color = Color.BLACK
        cv.save()
        cv.clipRect(shot)
        when (mask.shape) {
            CgiMaskShape.OVAL -> {
                val inner = (1f - feather).coerceIn(0f, 0.99f)
                val g = RadialGradient(
                    0f, 0f, 1f, intArrayOf(0, 0, Color.BLACK), floatArrayOf(0f, inner, 1f), Shader.TileMode.CLAMP
                )
                // A little wider than the frame at full size, so only the corners are covered then
                matrix.reset()
                matrix.postScale(shot.width() / 2f * size * sqrt(2f), shot.height() / 2f * size * sqrt(2f))
                matrix.postTranslate(shot.centerX(), shot.centerY())
                g.setLocalMatrix(matrix)
                fill.shader = g
                cv.drawRect(shot, fill)
            }
            CgiMaskShape.RECT -> {
                val dx = shot.width() * (1f - size) / 2f
                val dy = shot.height() * (1f - size) / 2f
                soft(cv, shot, RectF(shot.left + dx, shot.top + dy, shot.right - dx, shot.bottom - dy), feather * shot.height() * 0.2f)
            }
            CgiMaskShape.CINEMA -> {
                val dy = shot.height() * (1f - size) / 2f + shot.height() * 0.05f
                soft(cv, shot, RectF(shot.left - shot.width(), shot.top + dy, shot.right + shot.width(), shot.bottom - dy), feather * shot.height() * 0.12f)
            }
            CgiMaskShape.NONE -> {}
        }
        cv.restore()
    }

    /** Black outside [inner], fading in over [width] pixels. */
    private fun soft(cv: Canvas, shot: RectF, inner: RectF, width: Float) {
        val steps = if (width < 1f) 1 else 12
        fill.shader = null
        for (k in 0 until steps) {
            val grow = width * k / steps
            path.rewind()
            path.fillType = Path.FillType.EVEN_ODD
            path.addRect(shot, Path.Direction.CW)
            path.addRect(inner.left - grow, inner.top - grow, inner.right + grow, inner.bottom + grow, Path.Direction.CW)
            fill.color = Color.argb(if (steps == 1) 255 else 62, 0, 0, 0)
            cv.drawPath(path, fill)
        }
        if (steps > 1) {
            path.rewind()
            path.fillType = Path.FillType.EVEN_ODD
            path.addRect(shot, Path.Direction.CW)
            path.addRect(inner.left - width, inner.top - width, inner.right + width, inner.bottom + width, Path.Direction.CW)
            fill.color = Color.BLACK
            cv.drawPath(path, fill)
        }
        path.fillType = Path.FillType.WINDING
    }

    private companion object {
        /** Shadows are faint: the colour's alpha is scaled by this. */
        const val SHADOW_ALPHA = 72f / 255f

        const val BATCH = 1500
    }
}

/** Renders whole pictures of a scene, for export and for the small layer pictures. */
internal class CgiShot(density: Float) {
    private val pipeline = CgiPipeline()
    private val frame = CgiFrame()
    private val drawer = CgiDrawer(density)

    /** Draws the scene at [at] through its own camera over the whole bitmap. */
    fun render(scene: CgiScene, at: Float, into: Bitmap, low: Boolean) {
        val canvas = Canvas(into)
        val rect = RectF(0f, 0f, into.width.toFloat(), into.height.toFloat())
        val pose = scene.camPose(at)
        val camera = CgiCamera(pose, scene.fov, rect.centerX(), rect.centerY(), rect.width(), rect.height())
        pipeline.build(scene, at, camera, low, frame)
        into.eraseColor(Color.BLACK)
        drawer.draw(canvas, scene, frame, rect, rect, pose.pos.x)
    }

    /** A small picture of one object on a clear background. */
    fun thumbnail(o: CgiObj, size: Int): Bitmap? {
        if (!o.kind.hasMesh) return null
        val scene = CgiScene()
        val copy = o.copy()
        copy.parent = 0
        copy.visible = true
        copy.opacity = 1f
        copy.blend = CgiBlend.NORMAL
        copy.keys = emptyList()
        copy.base = CgiPose(CgiVec.ZERO, CgiVec.ZERO, o.base.scl.floorAt(0.05f))
        scene.objects.add(copy)
        scene.world = CgiWorld(glow = 0f)
        scene.lightYaw = 0.9f
        val mesh = CgiGeom.meshOf(copy, false)
        val s = copy.base.scl
        val lo = CgiVec(mesh.min.x * s.x, mesh.min.y * s.y, mesh.min.z * s.z)
        val hi = CgiVec(mesh.max.x * s.x, mesh.max.y * s.y, mesh.max.z * s.z)
        val center = (lo + hi) * 0.5f
        val radius = max(0.1f, (hi - lo).length() / 2f)
        val flat = o.kind == CgiKind.PLANE || o.kind == CgiKind.WATER
        val fov = 30f
        val distance = radius / asin(0.2588f) * 0.92f
        val pose = CgiPose(CgiVec(0.5f, if (flat) 0.8f else 0.25f, distance), center, CgiVec.ONE)
        val half = size / 2f
        val camera = CgiCamera(pose, fov, half, half, size.toFloat(), size.toFloat())
        pipeline.build(scene, 0f, camera, true, frame)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { color = Color.WHITE }
        val xy = FloatArray(6)
        val col = IntArray(6)
        for (i in 0 until frame.count) {
            val index = (frame.order[i] and CgiFrame.INDEX_MASK).toInt()
            if (frame.layer[index].toInt() == CgiFrame.SHADOW) continue
            System.arraycopy(frame.xy, index * 6, xy, 0, 6)
            System.arraycopy(frame.color, index * 3, col, 0, 3)
            canvas.drawVertices(Canvas.VertexMode.TRIANGLES, 6, xy, 0, null, 0, col, 0, null, 0, 0, paint)
        }
        return bitmap
    }
}
