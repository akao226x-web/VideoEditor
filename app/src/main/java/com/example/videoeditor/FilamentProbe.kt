package com.example.videoeditor

import android.graphics.Color
import android.os.Bundle
import android.os.Debug
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.Filament
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Viewport
import com.google.android.filament.View as FilamentView
import com.google.android.filament.android.UiHelper
import java.io.File
import java.io.IOException
import kotlin.math.sin

private const val PROBE_TAG = "FilamentProbe"

/**
 * Filament compatibility probe, kept apart from the CGI studio.
 *
 * Diagnostics: every native step is written to filesDir/probe_trace.txt before it runs (START) and after it
 * returns (DONE). If the process dies inside a native call, the last START without a DONE names that step.
 * Java exceptions are logged with their stack trace and shown on screen instead of closing the app.
 * When the probe is opened again, the previous run's trace is shown at the bottom of the screen.
 */
class FilamentProbeActivity : AppCompatActivity() {

    private lateinit var surface: SurfaceView
    private lateinit var stats: TextView
    private lateinit var report: TextView
    private lateinit var uiHelper: UiHelper

    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: FilamentView? = null
    private var camera: Camera? = null
    private var cameraEntity = 0
    private var swapChain: SwapChain? = null
    private var stage1: FilamentStage1.Stage1Scene? = null
    private var traceFile: File? = null

    private var ready = false       // Filament is initialised and the surface callbacks are attached
    private var failed = false      // an error was shown; the probe no longer renders
    private var running = false
    private var firstFrameMarked = false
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
        report = TextView(this).apply {
            setTextColor(0xFFC9B2FF.toInt())
            textSize = 10f
            setBackgroundColor(0xCC140D1F.toInt())
            setPadding(12, 8, 12, 8)
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(
            stats,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )
        root.addView(
            report,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )
        setContentView(root)

        traceFile = File(filesDir, "probe_trace.txt")
        showPreviousRun()

        try {
            initFilament()
        } catch (t: Throwable) {
            showError("initialisation", t)
            teardown()
            return
        }

        uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
            isOpaque = true
            renderCallback = object : UiHelper.RendererCallback {
                override fun onNativeWindowChanged(surface: Surface) {
                    guarded("swapchain") {
                        swapChain?.let { engine?.destroySwapChain(it) }
                        swapChain = engine?.let { e -> step("Engine.createSwapChain") { e.createSwapChain(surface) } }
                    }
                }

                override fun onDetachedFromSurface() {
                    guarded("detach") {
                        swapChain?.let { engine?.destroySwapChain(it) }
                        swapChain = null
                    }
                }

                override fun onResized(width: Int, height: Int) {
                    guarded("resize") {
                        view?.viewport = Viewport(0, 0, width, height)
                        if (height > 0) aspect = width.toFloat() / height.toFloat()
                    }
                }
            }
        }
        uiHelper.attachTo(surface)
        ready = true
    }

    override fun onResume() {
        super.onResume()
        if (ready && !failed && !running) {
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
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        if (::uiHelper.isInitialized) uiHelper.detach()
        mark("CLOSE onDestroy thread=${Thread.currentThread().name}")
        teardown()
    }

    /** Creates the engine and the Stage 1 scene. Each native call is a traced step; a failure is rethrown. */
    private fun initFilament() {
        // Filament.init() loads libfilament-jni. Engine does not do this itself, so without it
        // Engine.create() fails with UnsatisfiedLinkError (nCreateBuilder not found).
        step("Filament.init") { Filament.init() }
        val e = step("Engine.create") { Engine.create() }
        engine = e
        val r = step("Engine.createRenderer") { e.createRenderer() }
        renderer = r
        val sc = step("Engine.createScene") { e.createScene() }
        scene = sc
        val v = step("Engine.createView") { e.createView() }
        view = v
        cameraEntity = e.entityManager.create()
        val cam = step("Engine.createCamera") { e.createCamera(cameraEntity) }
        camera = cam
        v.scene = sc
        v.camera = cam
        stage1 = step("FilamentStage1.build") { FilamentStage1.build(e, sc, ::mark) }
    }

    /**
     * Releases everything in reverse order of creation. The UI thread only detaches the handles; the
     * native calls, including Engine.destroy() which waits for the GPU, run on a worker thread so the
     * screen cannot freeze. Each step is traced with its thread name.
     */
    private fun teardown() {
        val e = engine ?: return
        val sc = swapChain
        val r = renderer
        val v = view
        val sn = scene
        val st = stage1
        val ce = cameraEntity
        engine = null; swapChain = null; renderer = null; view = null; scene = null
        stage1 = null; camera = null; cameraEntity = 0
        Thread({
            fun done(name: String, block: () -> Unit) {
                mark("TEARDOWN START $name thread=${Thread.currentThread().name}")
                try { block(); mark("TEARDOWN DONE $name") }
                catch (t: Throwable) { mark("TEARDOWN FAIL $name: ${t.javaClass.name}: ${t.message}") }
            }
            sc?.let { done("swapchain") { e.destroySwapChain(it) } }
            st?.let { done("stage1") { FilamentStage1.destroy(e, it) } }
            r?.let { done("renderer") { e.destroyRenderer(it) } }
            v?.let { done("view") { e.destroyView(it) } }
            sn?.let { done("scene") { e.destroyScene(it) } }
            if (ce != 0) done("camera entity") { e.destroyEntity(ce) }
            done("engine") { e.destroy() }
        }, "filament-release").apply { isDaemon = true }.start()
    }

    private fun onFrame(time: Long) {
        if (!running) return
        guarded("frame") { drawFrame(time) }
        if (running) Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun drawFrame(time: Long) {
        val r = renderer
        val sc = swapChain
        if (engine != null && r != null && sc != null) {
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
                if (!firstFrameMarked) {
                    firstFrameMarked = true
                    mark("DONE first frame rendered")
                }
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
    }

    /** Writes START before a native call and DONE after it. A failure is written as FAIL and rethrown. */
    private inline fun <T> step(name: String, block: () -> T): T {
        mark("START $name")
        try {
            val result = block()
            mark("DONE $name")
            return result
        } catch (t: Throwable) {
            mark("FAIL $name: ${t.javaClass.name}: ${t.message}")
            throw t
        }
    }

    /** Runs [block]; on failure the error is logged, shown on screen and rendering stops. */
    private inline fun guarded(where: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            showError(where, t)
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
    }

    private fun showError(where: String, t: Throwable) {
        failed = true
        running = false
        Log.e(PROBE_TAG, "FAIL in $where", t)
        mark("FAIL in $where: ${t.javaClass.name}: ${t.message}")
        val frames = t.stackTrace.take(4).joinToString("\n") { "  at $it" }
        val native = if (where == "initialisation") "\nnative log:\n" + recentLog() else ""
        report.text = "FAIL in $where\n${t.javaClass.name}: ${t.message}\n$frames$native\n\n${report.text}"
    }

    /** Last log lines of this process (native filamat/Filament messages are printed here). */
    private fun recentLog(): String = runCatching {
        // Only the native "Filament" tag (filamat/Filament compiler messages), not this app's own stack traces.
        val p = ProcessBuilder("logcat", "-d", "-t", "500", "--pid=${android.os.Process.myPid()}", "-s", "Filament:V")
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        val lines = out.lines().filter { it.isNotBlank() && !it.startsWith("---------") }
        if (lines.isEmpty()) "no Filament-tag lines in logcat" else lines.takeLast(40).joinToString("\n")
    }.getOrElse { "logcat unavailable: ${it.message}" }

    private fun mark(line: String) {
        Log.i(PROBE_TAG, line)
        val f = traceFile ?: return
        try {
            f.appendText(line + "\n")
        } catch (e: IOException) {
            Log.w(PROBE_TAG, "could not write probe trace", e)
        }
    }

    /** Moves the trace of the previous run aside and shows its last lines, so a crash can be read on screen. */
    private fun showPreviousRun() {
        val current = traceFile ?: return
        val previous = File(filesDir, "probe_trace_prev.txt")
        if (current.exists()) current.renameTo(previous)
        val text = if (previous.exists()) {
            runCatching { previous.readLines().takeLast(12).joinToString("\n") }
                .getOrElse { "cannot read previous trace: ${it.message}" }
        } else {
            "no previous run recorded"
        }
        report.text = "Previous run (last 12 lines):\n$text"
    }
}
