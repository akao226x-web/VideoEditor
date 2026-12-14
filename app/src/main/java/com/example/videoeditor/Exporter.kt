package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.DefaultGainProvider
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.BitmapOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects

fun Clip.toMediaItem(): MediaItem = MediaItem.Builder()
    .setUri(uri)
    .setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(startMs)
            .setEndPositionMs(endMs)
            .build()
    )
    .build()

@OptIn(UnstableApi::class)
object Exporter {

    fun composition(context: Context, project: Project): Composition {
        val (width, height) = project.canvasSize()
        val texts = project.texts.map { it to TextRender.bitmap(context, it, width) }
        val items = project.clips.map { clip(it, texts, width, height) }
        // Declaring both track types makes Media3 fill clips without sound with silence
        val video = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO))
            .addItems(items)
            .build()
        val sequences = mutableListOf(video)

        project.music?.let { uri ->
            val music = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                .setRemoveVideo(true)
                .setEffects(Effects(gain(project.musicVolume), emptyList()))
                .build()
            sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                .addItem(music)
                .setIsLooping(true)
                .build()
        }
        return Composition.Builder(sequences).build()
    }

    private fun gain(volume: Float): List<AudioProcessor> =
        listOf(GainProcessor(DefaultGainProvider.Builder(volume).build()))

    private fun clip(clip: Clip, texts: List<Pair<TextLayer, Bitmap>>, width: Int, height: Int): EditedMediaItem {
        val effects = mutableListOf<Effect>()
        if (clip.rotation != 0) {
            // Media3 rotates counter-clockwise
            effects += ScaleAndRotateTransformation.Builder()
                .setRotationDegrees((360 - clip.rotation).toFloat())
                .build()
        }
        effects += Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)
        if (clip.gray) effects += RgbFilter.createGrayscaleFilter()
        if (clip.isTransformed) effects += keyframes(clip, width.toFloat() / height)
        // One overlay effect can hold only a limited number of pictures
        for (group in texts.chunked(8)) {
            effects += OverlayEffect(group.map { (layer, bitmap) ->
                val settings = StaticOverlaySettings.Builder()
                    .setBackgroundFrameAnchor(layer.x * 2 - 1, 1 - layer.y * 2)
                    .build()
                BitmapOverlay.createStaticBitmapOverlay(bitmap, settings)
            })
        }

        val builder = EditedMediaItem.Builder(clip.toMediaItem())
            .setEffects(Effects(gain(clip.volume), effects))
        if (clip.speed != 1f) {
            builder.setSpeed(object : SpeedProvider {
                override fun getSpeed(timeUs: Long) = clip.speed
                override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
            })
        }
        return builder.build()
    }

    private fun keyframes(clip: Clip, aspect: Float): MatrixTransformation {
        // Timestamps arrive already speed-adjusted; measure from this clip's first frame
        var firstUs = C.TIME_UNSET
        return MatrixTransformation { timeUs ->
            if (firstUs == C.TIME_UNSET) firstUs = timeUs
            val sourceMs = clip.startMs + ((timeUs - firstUs) / 1000 * clip.speed).toLong()
            val key = clip.transformAt(sourceMs)
            Matrix().apply {
                postScale(key.zoom * aspect, key.zoom)
                postRotate(-key.angle)
                postScale(1f / aspect, 1f)
                postTranslate(key.x * 2, -key.y * 2)
            }
        }
    }
}
