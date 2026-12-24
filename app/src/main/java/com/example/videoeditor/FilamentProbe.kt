package com.example.videoeditor

import android.graphics.Color
import android.os.Bundle
import android.os.Debug
import android.view.Choreographer
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Surface
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Viewport
import com.google.android.filament.View as FilamentView
import com.google.android.filament.android.UiHelper
import kotlin.math.sin

/**
 * Minimal Filament check, kept apart from the CGI studio.
 * It starts the engine on a SurfaceView, clears the screen with a slowly changing colour,
 * and shows frame time and native memory. Nothing here is part of the studio yet.
 */
class FilamentProbeActivity : AppCompatActivity() {

    private lateinit var surface: SurfaceView
    private lateinit var stats: TextView
    private lateinit var uiHelper: UiHelper

    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: FilamentView? = null
    private var camera: Camera? = null
    private var swapChain: SwapChain? = null
    private var running = false
    private var stage1: FilamentStage1.Stage1Scene? = null
    private var aspect = 1f
    private var lastFrame = 0L
    private var frameCount = 0
    private var frameTimeSum = 0.0
    private var lastReport = 0L

    private val frameCallback = Choreographer.FrameCallback { time -> onFrame(time) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        surface = SurfaceView(this)
        stats = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setBackgroundColor(0x99140D1F.toInt())
            setPadding(12, 8, 12, 8)
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(
            stats,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )
        setContentView(root)

        val e = Engine.create()
        engine = e
        renderer = e.createRenderer()
        scene = e.createScene()
        view = e.createView()
        camera = e.createCamera(e.entityManager.create())
        view?.scene = scene
        view?.camera = camera
        scene?.let { stage1 = FilamentStage1.build(e, it) }

        uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
            isOpaque = true
            renderCallback = object : UiHelper.RendererCallback {
                override fun onNativeWindowChanged(surface: Surface) {
                    swapChain?.let { engine?.destroySwapChain(it) }
                    swapChain = engine?.createSwapChain(surface)
                }

                override fun onDetachedFromSurface() {
                    swapChain?.let { engine?.destroySwapChain(it) }
                    swapChain = null
                }

                override fun onResized(width: Int, height: Int) {
                    view?.viewport = Viewport(0, 0, width, height)
                    if (height > 0) aspect = width.toFloat() / height.toFloat()
                }
            }
        }
        uiHelper.attachTo(surface)
    }

    override fun onResume() {
        super.onResume()
        if (!running) {
            running = true
            lastFrame = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun onPause() {
        super.onPause()
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onDestroy() {
        super.onDestroy()
        val e = engine ?: return
        swapChain?.let { e.destroySwapChain(it) }
        renderer?.let { e.destroyRenderer(it) }
        view?.let { e.destroyView(it) }
        scene?.let { e.destroyScene(it) }
        e.destroy()
        engine = null
    }

    private fun onFrame(time: Long) {
        if (!running) return
        val e = engine
        val r = renderer
        val sc = swapChain
        if (e != null && r != null && sc != null) {
            val phase = (time / 1_000_000_000.0).toFloat()
            camera?.let { FilamentStage1.orbit(it, time, aspect) }
            r.clearOptions = Renderer.ClearOptions().apply {
                clear = true
                clearColor = floatArrayOf(
                    0.35f + 0.25f * sin(phase),
                    0.10f,
                    0.45f + 0.20f * sin(phase * 0.7f),
                    1f
                )
            }
            if (r.beginFrame(sc, time)) {
                view?.let { r.render(it) }
                r.endFrame()
            }
        }
        if (lastFrame != 0L) {
            frameTimeSum += (time - lastFrame) / 1_000_000.0
            frameCount++
        }
        lastFrame = time
        if (time - lastReport > 1_000_000_000L && frameCount > 0) {
            val avg = frameTimeSum / frameCount
            val native = Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
            stats.text = String.format(
                "آزمایشی · Filament 1.56.0 · مرحله ۱\nABI: %s\n%.1f ms  %.0f fps\nnative %.1f MB",
                android.os.Build.SUPPORTED_ABIS.joinToString(", "), avg, 1000.0 / avg, native
            )
            frameTimeSum = 0.0
            frameCount = 0
            lastReport = time
        }
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }
}
