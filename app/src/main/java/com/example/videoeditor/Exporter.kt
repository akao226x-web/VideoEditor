package com.example.videoeditor

import android.graphics.Color
import android.graphics.Matrix
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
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
import androidx.media3.effect.TextOverlay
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

    fun composition(project: Project): Composition {
        val (width, height) = project.canvasSize()
        val items = project.clips.map { clip(it, project.text, width, height) }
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

    private fun clip(clip: Clip, text: String, width: Int, height: Int): EditedMediaItem {
        val effects = mutableListOf<Effect>()
        if (clip.rotation != 0) {
            // Media3 rotates counter-clockwise
            effects += ScaleAndRotateTransformation.Builder()
                .setRotationDegrees((360 - clip.rotation).toFloat())
                .build()
        }
        effects += Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)
        if (clip.gray) effects += RgbFilter.createGrayscaleFilter()
        if (clip.keyframes.isNotEmpty()) effects += keyframes(clip, width.toFloat() / height)
        if (text.isNotEmpty()) effects += OverlayEffect(listOf(textOverlay(text)))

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

    private fun textOverlay(text: String): TextOverlay {
        val span = SpannableString(text)
        val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        span.setSpan(AbsoluteSizeSpan(48), 0, text.length, flags)
        span.setSpan(ForegroundColorSpan(Color.WHITE), 0, text.length, flags)
        span.setSpan(BackgroundColorSpan(0x99000000.toInt()), 0, text.length, flags)
        val settings = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, -0.75f)
            .build()
        return TextOverlay.createStaticTextOverlay(span, settings)
    }
}
