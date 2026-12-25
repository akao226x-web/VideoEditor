package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Color
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import kotlin.concurrent.thread
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.OverlaySettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.DefaultGainProvider
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import java.io.File

fun Clip.toMediaItem(): MediaItem =
    if (photo) photoItem(uri, endMs - startMs) else clipped(uri, startMs, endMs)

fun photoItem(uri: Uri, length: Long): MediaItem = MediaItem.Builder().setUri(uri).setImageDurationMs(length).build()

fun clipped(uri: Uri, from: Long, to: Long) = MediaItem.Builder()
    .setUri(uri)
    .setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(from).setEndPositionMs(to).build()
    )
    .build()

/** One export. Call release() when it is over. */
@OptIn(UnstableApi::class)
/** frameRate 0 keeps the rate of the videos; a lower one drops frames (a video cannot get more than it has). */
class Exporter(private val context: Context, private val project: Project, shortSide: Int = 720, private val frameRate: Int = 0) {

    private val size = project.canvasSize(shortSide)
    private val width = size.first
    private val height = size.second

    // One black and one white sheet per export, shared by every transition. Creating them per clip used
    // about 7 MB per transition at 720p and was never freed until the export ended.
    private val blackSheet: Bitmap by lazy { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.eraseColor(android.graphics.Color.BLACK) } }
    private val whiteSheet: Bitmap by lazy { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.eraseColor(android.graphics.Color.WHITE) } }
    val frameSize: Pair<Int, Int> get() = size
    private val retrievers = HashMap<Long, MediaMetadataRetriever>()
    private val textPictures = BoundedCache<Pair<Long, String>, Bitmap>(96)
    private val livePictures = HashMap<Long, Pair<Long, Bitmap>>()
    private val stillPictures = HashMap<Long, Bitmap>()
    private val empty = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

    // Media3 reads overlays on its own thread while the activity may be closing. The retrievers are only
    // touched under this lock, and release() runs on a worker thread so the UI thread never waits for it.
    private val lock = Any()
    private var closed = false
    private val brokenOverlays = HashSet<Long>()
    // Files this export wrote to the cache; they are removed when the export is released
    private val tempFiles = ArrayList<File>()

    fun release() {
        thread(isDaemon = true, name = "export-release") {
            synchronized(lock) {
                closed = true
                retrievers.values.forEach { runCatching { it.release() } }
                retrievers.clear()
                tempFiles.forEach { it.delete() }
                tempFiles.clear()
            }
        }
    }

    fun composition(): Composition {
        val items = project.clips.mapIndexed { i, clip -> clipItem(clip, project.startOf(i), project.clips.getOrNull(i - 1)) }.toMutableList()
        // A black picture fills the time where songs or layers outlast the video
        val tail = project.lengthMs - project.videoMs
        if (tail > 50) items += blackItem(project.videoMs, tail)

        // Declaring both track types makes Media3 fill clips without sound with silence
        val video = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO))
            .addItems(items)
            .build()
        val sequences = mutableListOf(video)
        project.sounds.forEach { sound ->
            sequences += audio(sound.uri, sound) { sound.gainAt(it) }
        }
        project.overlays.filter { it.isVideo && it.hasSound }
            .forEach { overlay -> sequences += audio(overlay.uri, overlay) { overlay.volumeAt(it) } }
        val builder = Composition.Builder(sequences)
        if (project.camera.isNotEmpty()) builder.setEffects(Effects(emptyList(), listOf(cameraEffect())))
        return builder.build()
    }

    /** The virtual camera: it moves over everything that is in the picture, texts and layers too. */
    private fun cameraEffect(): MatrixTransformation {
        val aspect = width.toFloat() / height
        return MatrixTransformation { timeUs ->
            val k = between(project.camera, timeUs / 1000) ?: Keyframe(0)
            Matrix().apply {
                postScale(k.zoom * aspect, k.zoom)
                postRotate(k.angle)
                postScale(1f / aspect, 1f)
                postTranslate(-k.x * k.zoom * 2, k.y * k.zoom * 2)
            }
        }
    }

    private fun audio(uri: Uri, item: Timed, volume: (Long) -> Float): EditedMediaItemSequence {
        val rate = item.rate
        val edited = EditedMediaItem.Builder(clipped(uri, item.fromMs, item.fromMs + ((item.endMs - item.atMs) * rate).toLong()))
            .setRemoveVideo(true)
            .setEffects(Effects(listOf(GainProcessor(changingGain(item, volume))), emptyList()))
            .apply {
                if (rate != 1f) setSpeed(object : SpeedProvider {
                    override fun getSpeed(timeUs: Long) = rate
                    override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
                })
            }
            .build()
        val builder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        if (item.atMs > 0) builder.addGap(item.atMs * 1000)
        return builder.addItem(edited).build()
    }

    /** Volume that follows the keyframes; the time starts where this piece starts. */
    private fun changingGain(item: Timed, volume: (Long) -> Float) = gainFollowing { volume(item.atMs + it) }

    /** The volume of a piece of the main video; with keyframes it follows them. */
    private fun clipGain(clip: Clip): List<AudioProcessor> {
        if (clip.volumeKeys.isEmpty()) return gain(clip.volume)
        // Time here counts from the start of the piece, after any speed change
        return listOf(GainProcessor(gainFollowing { clip.volumeAt(clip.startMs + clip.srcFromLocal(it)) }))
    }

    /** volume gets the milliseconds since the start of the audio. */
    private fun gainFollowing(volume: (Long) -> Float) = object : GainProcessor.GainProvider {
        // Read once per 10 ms: the processor asks for every sample, and building a keyframe each time was costly
        private val curve = StepCurve(10) { volume(it).coerceIn(0f, 1f) }

        override fun getGainFactorAtSamplePosition(samplePosition: Long, sampleRate: Int): Float =
            curve.at(samplePosition * 1000 / sampleRate)

        override fun isUnityUntil(samplePosition: Long, sampleRate: Int): Long =
            if (getGainFactorAtSamplePosition(samplePosition, sampleRate) == 1f) samplePosition + 1
            else C.TIME_UNSET
    }

    private fun gain(volume: Float): List<AudioProcessor> =
        listOf(GainProcessor(DefaultGainProvider.Builder(volume).build()))

    private fun blackItem(at: Long, length: Long): EditedMediaItem {
        val file = File(context.cacheDir, "black_${System.nanoTime()}.png")
        synchronized(lock) { tempFiles += file }
        val black = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        file.outputStream().use { black.compress(Bitmap.CompressFormat.PNG, 100, it) }
        black.recycle()
        val item = MediaItem.Builder().setUri(Uri.fromFile(file)).setImageDurationMs(length).build()
        val effects = mutableListOf<Effect>(
            Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)
        )
        addLayers(effects, at, at + length, null)
        return EditedMediaItem.Builder(item)
            .setFrameRate(30)
            .setEffects(Effects(emptyList(), effects))
            .build()
    }

    private fun clipItem(clip: Clip, at: Long, previous: Clip?): EditedMediaItem {
        val effects = mutableListOf<Effect>()
        if (!clip.photo) {
            val id = clip.uri.toString()
            project.masks.filter { !it.hidden && it.uri == id }.forEach { effects += MaskEffect(it, clip) }
        }
        if (clip.rotation != 0) {
            // Media3 rotates counter-clockwise
            effects += ScaleAndRotateTransformation.Builder()
                .setRotationDegrees((360 - clip.rotation).toFloat())
                .build()
        }
        effects += Presentation.createForWidthAndHeight(
            width, height, if (project.fill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
        )
        clip.adjust?.let { effects += AdjustEffect(it) }
        clip.chroma?.let { effects += ChromaEffect(it, ChromaKey.load(context, it.background, maxOf(width, height))) }
        if (clip.isTransformed) effects += keyframes(clip, width.toFloat() / height)
        if (clip.keyframes.any { it.alpha != 1f } || clip.base.alpha != 1f) effects += FadeEffect(clip)
        val swipe: BitmapOverlay? = null
        if (previous != null && clip.transition != 0) {
            effects += lookIn(clip)
            val old = Transitions.lastFrame(context, previous, width, height, project.fxAt(at - 1).gray, project.fill)
            effects += OverlayEffect(listOf(lookOut(clip, old), lookCover(clip)))
            if (Transitions.spec(clip.transition)?.shader == true) effects += CutEffect(clip)
        }
        if (project.effects.any { it.atMs < at + clip.lengthMs && it.endMs > at }) {
            effects += FxEffect(project, at)
        }
        if (clip.cutout != null) effects += OverlayEffect(listOf(maskOverlay(clip)))
        addLayers(effects, at, at + clip.lengthMs, swipe)
        if (frameRate > 0) effects += FrameDropEffect.createDefaultFrameDropEffect(frameRate.toFloat())

        val builder = EditedMediaItem.Builder(clip.toMediaItem())
            .setEffects(Effects(if (clip.photo) emptyList() else clipGain(clip), effects))
        if (clip.photo) builder.setFrameRate(30)
        else if (clip.speed != 1f || clip.velocity != 0) builder.setSpeed(speedProvider(clip))
        return builder.build()
    }

    private fun speedProvider(clip: Clip): SpeedProvider {
        if (clip.velocity == 0) return object : SpeedProvider {
            override fun getSpeed(timeUs: Long) = clip.speed
            override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
        }
        val profile = Velocity.profile(clip.velocity)
        val span = (clip.endMs - clip.startMs) * 1000L
        // Source time (in microseconds from the start of the piece) at which each of the 16 steps begins
        val edges = LongArray(17) { j -> ((0 until j).sumOf { profile[it].toDouble() } / 16 * span).toLong() }
        fun step(timeUs: Long) = edges.indexOfLast { it <= timeUs }.coerceIn(0, 15)
        return object : SpeedProvider {
            override fun getSpeed(timeUs: Long) = profile[step(timeUs)] * clip.speed
            override fun getNextSpeedChangeTimeUs(timeUs: Long): Long {
                val j = step(timeUs)
                return if (j < 15) edges[j + 1] else C.TIME_UNSET
            }
        }
    }

    private fun keyframes(clip: Clip, aspect: Float): MatrixTransformation {
        // Timestamps arrive already speed-adjusted; measure from this clip's first frame
        var firstUs = C.TIME_UNSET
        return MatrixTransformation { timeUs ->
            if (firstUs == C.TIME_UNSET) firstUs = timeUs
            val sourceMs = clip.startMs + clip.srcFromLocal((timeUs - firstUs) / 1000)
            val key = clip.transformAt(sourceMs)
            Matrix().apply {
                postScale(key.zoom * aspect, key.zoom)
                postRotate(-key.angle)
                postScale(1f / aspect, 1f)
                postTranslate(key.x * 2, -key.y * 2)
            }
        }
    }

    /** The new picture of the newer cuts: it grows, turns or moves while the old one leaves. */
    private fun lookIn(clip: Clip): MatrixTransformation {
        val aspect = width.toFloat() / height
        var firstUs = C.TIME_UNSET
        return MatrixTransformation { timeUs ->
            if (firstUs == C.TIME_UNSET) firstUs = timeUs
            val p = Transitions.progress(clip, (timeUs - firstUs) / 1000)
            Matrix().apply {
                if (p != null) {
                    val look = Transitions.look(clip, p)
                    postScale(look.newScaleX * aspect, look.newScaleY)
                    postRotate(-look.newRotation)
                    postScale(1f / aspect, 1f)
                    postTranslate(look.newDx * 2, -look.newDy * 2)
                }
            }
        }
    }

    /** The old picture of the newer cuts, laid over the new one. */
    private fun lookOut(clip: Clip, picture: Bitmap): BitmapOverlay {
        val hidden = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
        return object : BitmapOverlay() {
            private var firstUs = C.TIME_UNSET

            override fun getBitmap(presentationTimeUs: Long): Bitmap = picture

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                if (firstUs == C.TIME_UNSET) firstUs = presentationTimeUs
                val p = Transitions.progress(clip, (presentationTimeUs - firstUs) / 1000) ?: return hidden
                val look = Transitions.look(clip, p)
                if (look.oldAlpha <= 0.003f) return hidden
                return StaticOverlaySettings.Builder()
                    .setAlphaScale(look.oldAlpha)
                    .setScale(look.oldScaleX.coerceAtLeast(0.001f), look.oldScaleY.coerceAtLeast(0.001f))
                    .setRotationDegrees(-look.oldRotation)
                    .setBackgroundFrameAnchor(look.oldDx * 2, -look.oldDy * 2)
                    .build()
            }
        }
    }

    /** The black or white sheet of the cuts that dip to a colour. */
    private fun lookCover(clip: Clip): BitmapOverlay {
        val hidden = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
        return object : BitmapOverlay() {
            private var firstUs = C.TIME_UNSET

            private fun look(timeUs: Long): Transitions.Look? {
                if (firstUs == C.TIME_UNSET) firstUs = timeUs
                val p = Transitions.progress(clip, (timeUs - firstUs) / 1000) ?: return null
                return Transitions.look(clip, p)
            }

            override fun getBitmap(presentationTimeUs: Long): Bitmap =
                if (look(presentationTimeUs)?.coverWhite == true) whiteSheet else blackSheet

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                val look = look(presentationTimeUs) ?: return hidden
                if (look.cover <= 0.003f) return hidden
                return StaticOverlaySettings.Builder().setAlphaScale(look.cover).build()
            }
        }
    }

    /** The new picture slides in behind the old one. */
    private fun swipeIn(clip: Clip): MatrixTransformation {
        val (dx, dy) = Transitions.direction(clip.transition)
        var firstUs = C.TIME_UNSET
        return MatrixTransformation { timeUs ->
            if (firstUs == C.TIME_UNSET) firstUs = timeUs
            val p = Transitions.progress(clip, (timeUs - firstUs) / 1000) ?: 1f
            Matrix().apply { postTranslate(dx * (p - 1) * 2, -dy * (p - 1) * 2) }
        }
    }

    /** The last picture of the previous clip slides out. */
    private fun swipeOut(clip: Clip, picture: Bitmap): BitmapOverlay {
        val (dx, dy) = Transitions.direction(clip.transition)
        val hidden = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
        return object : BitmapOverlay() {
            private var firstUs = C.TIME_UNSET

            override fun getBitmap(presentationTimeUs: Long): Bitmap = picture

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                if (firstUs == C.TIME_UNSET) firstUs = presentationTimeUs
                val p = Transitions.progress(clip, (presentationTimeUs - firstUs) / 1000) ?: return hidden
                if (clip.transition >= 6) {
                    return if (p < 0.5f) StaticOverlaySettings.Builder().build() else hidden
                }
                return StaticOverlaySettings.Builder()
                    .setBackgroundFrameAnchor(dx * p, -dy * p)
                    .setOverlayFrameAnchor(-dx * p, dy * p)
                    .build()
            }
        }
    }

    /** Pictures, videos and texts that are visible somewhere between from and to on the timeline. */
    private fun addLayers(effects: MutableList<Effect>, from: Long, to: Long, below: BitmapOverlay?) {
        fun inRange(item: Timed) = item.atMs < to && item.endMs > from
        val layers = mutableListOf<BitmapOverlay>()
        if (below != null) layers += below
        project.overlays.filter { inRange(it) }.forEach { overlay ->
            val w = maxOf(2, (overlay.scale * width).toInt())
            val h = maxOf(2, w * overlay.height / overlay.width)
            layers += layer(overlay, from) { time -> overlayPicture(overlay, time, w, h) }
        }
        project.texts.filter { inRange(it) }.forEach { text ->
            layers += layer(text, from) { time ->
                val shown = TextMotion.shown(text, time)
                if (TextStyles.isLive(text)) {
                    val step = time / 80
                    val last = livePictures[text.id]
                    if (last != null && last.first == step) last.second else {
                        val grow = width.toFloat() / project.canvasSize().first
                        val made = TextRender.bitmap(context, text.copy(content = shown, size = text.size * grow), width, time)
                        livePictures[text.id] = step to made
                        made
                    }
                } else textPictures.getOrPut(text.id to shown) {
                    val grow = width.toFloat() / project.canvasSize().first
                    TextRender.bitmap(context, text.copy(content = shown, size = text.size * grow), width)
                }
            }
        }
        project.effects.filter { isParticle(it.kind) && !it.meta.hidden && inRange(it) }.forEach { layers += particleLayer(it, from) }
        // One overlay effect can hold only a limited number of pictures
        for (group in layers.chunked(8)) effects += OverlayEffect(group)
    }

    /**
     * Paints everything outside the shape. The picture is three times the frame in each direction
     * (at half the resolution), so it can slide along with the subject without showing its edge.
     */
    private fun maskOverlay(clip: Clip): BitmapOverlay {
        val cutout = clip.cutout!!
        if (cutout.maskId != null) return personOverlay(clip)
        val bw = maxOf(2, width * 3 / 2)
        val bh = maxOf(2, height * 3 / 2)
        val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(cutout.color)
        val path = Path()
        cutout.points.chunked(2).forEachIndexed { i, p ->
            val x = bw / 2f + (p[0] - 0.5f) * width / 2f
            val y = bh / 2f + (p[1] - 0.5f) * height / 2f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        return object : BitmapOverlay() {
            private var firstUs = C.TIME_UNSET

            override fun getBitmap(presentationTimeUs: Long): Bitmap = bitmap

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                if (firstUs == C.TIME_UNSET) firstUs = presentationTimeUs
                val local = (presentationTimeUs - firstUs) / 1000
                val (dx, dy) = cutout.offsetAt(clip.startMs + clip.srcFromLocal(local))
                return StaticOverlaySettings.Builder()
                    .setScale(2f, 2f)
                    .setBackgroundFrameAnchor((dx * 2).coerceIn(-1f, 1f), (-dy * 2).coerceIn(-1f, 1f))
                    .build()
            }
        }
    }

    /** The background colour with the person cut out, a new picture for every step of the cut-out. */
    private fun personOverlay(clip: Clip): BitmapOverlay = object : BitmapOverlay() {
        private var firstUs = C.TIME_UNSET
        private var lastKey = ""
        private var last: Bitmap = empty

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            if (firstUs == C.TIME_UNSET) firstUs = presentationTimeUs
            val source = clip.startMs + clip.srcFromLocal((presentationTimeUs - firstUs) / 1000)
            val key = clip.transformAt(source)
            val id = "${source / Segmenter.STEP}|${key.zoom}|${key.x}|${key.y}|${key.angle}"
            if (id != lastKey) {
                lastKey = id
                last = MaskRender.inverse(context, clip, key, source, width, height) ?: empty
            }
            return last
        }
    }

    /** Particles are drawn at half the size into a clear picture that is laid over the frame. */
    private fun particleLayer(fx: Fx, clipStart: Long): BitmapOverlay {
        val hidden = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
        val shown = StaticOverlaySettings.Builder().setScale(2f, 2f).build()
        val w = maxOf(2, width / 2)
        val h = maxOf(2, height / 2)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        return object : BitmapOverlay() {
            private var firstUs = C.TIME_UNSET

            private fun timeline(timeUs: Long): Long {
                if (firstUs == C.TIME_UNSET) firstUs = timeUs
                return clipStart + (timeUs - firstUs) / 1000
            }

            override fun getBitmap(presentationTimeUs: Long): Bitmap {
                val time = timeline(presentationTimeUs)
                if (!fx.visibleAt(time)) return empty
                bitmap.eraseColor(0)
                Particles.draw(canvas, w.toFloat(), h.toFloat(), fx, (time - fx.atMs) / 1000f)
                return bitmap
            }

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
                if (fx.visibleAt(timeline(presentationTimeUs))) shown else hidden
        }
    }

    private fun layer(item: Timed, clipStart: Long, picture: (Long) -> Bitmap): BitmapOverlay {
        val hidden = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
        return object : BitmapOverlay() {
            private var firstUs = C.TIME_UNSET

            private fun timeline(timeUs: Long): Long {
                if (firstUs == C.TIME_UNSET) firstUs = timeUs
                return clipStart + (timeUs - firstUs) / 1000
            }

            override fun getBitmap(presentationTimeUs: Long): Bitmap {
                val time = timeline(presentationTimeUs)
                return if (item.visibleAt(time)) picture(time) else empty
            }

            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                val time = timeline(presentationTimeUs)
                if (!item.visibleAt(time)) return hidden
                val pose = Animations.pose(item, time)
                return StaticOverlaySettings.Builder()
                    .setBackgroundFrameAnchor(
                        (pose.x * 2 - 1).coerceIn(-1f, 1f), (1 - pose.y * 2).coerceIn(-1f, 1f)
                    )
                    .setScale(pose.zoom * pose.stretch, pose.zoom)
                    .setRotationDegrees(-pose.rotation)
                    .setAlphaScale(pose.alpha)
                    .build()
            }
        }
    }

    private val videoFrames = HashMap<Long, Pair<Long, Bitmap>>()

    private val chromaBacks = HashMap<Long, Bitmap>()

    private fun overlayPicture(overlay: Overlay, time: Long, w: Int, h: Int): Bitmap {
        if (!overlay.isVideo) {
            return stillPictures.getOrPut(overlay.id) {
                val still = Bitmap.createScaledBitmap(Media.picture(context, overlay.uri, maxOf(w, h)), w, h, true)
                val keyed = overlay.chroma?.let { ChromaKey.apply(still, it, ChromaKey.load(context, it.background, maxOf(w, h))) } ?: still
                overlay.adjust?.apply(keyed) ?: keyed
            }
        }
        // Reading single frames is slow, so the small video runs at 15 pictures a second
        val step = overlay.localTime(time) / 66
        videoFrames[overlay.id]?.let { if (it.first == step) return it.second }
        val decoded = synchronized(lock) {
            if (closed || overlay.id in brokenOverlays) return@synchronized null
            val retriever = retrievers[overlay.id] ?: run {
                // An unreadable or deleted overlay keeps its last picture instead of failing the whole export
                val opened = MediaMetadataRetriever()
                try {
                    opened.setDataSource(context, overlay.uri)
                    retrievers[overlay.id] = opened
                    opened
                } catch (e: Exception) {
                    runCatching { opened.release() }
                    brokenOverlays += overlay.id
                    null
                }
            } ?: return@synchronized null
            Media.frame(retriever, step * 66, w, h)
        }
        val frame = decoded ?: videoFrames[overlay.id]?.second ?: empty
        val keyed = overlay.chroma?.takeIf { frame !== empty }?.let {
            val back = chromaBacks.getOrPut(overlay.id) { ChromaKey.load(context, it.background, maxOf(w, h)) ?: empty }
            ChromaKey.apply(frame, it, back.takeIf { b -> b !== empty })
        } ?: frame
        val finished = overlay.adjust?.apply(keyed) ?: keyed
        videoFrames[overlay.id] = step to finished
        return finished
    }
}
