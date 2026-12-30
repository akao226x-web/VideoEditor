package com.example.videoeditor

import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class CgiTool(val label: String, val icon: Int) {
    SELECT("انتخاب", R.drawable.ic_cgi_select),
    MOVE("جابه‌جایی", R.drawable.ic_cgi_move),
    ROTATE("چرخش", R.drawable.ic_rotate),
    SCALE("مقیاس", R.drawable.ic_cgi_scale),
    SCULPT("تراش", R.drawable.ic_cgi_sculpt),
    PAINT("رنگ‌آمیزی", R.drawable.ic_cgi_paint),
    MATERIAL("متریال", R.drawable.ic_cgi_material),
    LIGHT("نور", R.drawable.ic_cgi_light),
    CAMERA("دوربین", R.drawable.ic_camera),
    EFFECTS("افکت", R.drawable.ic_effect),
    ENVIRONMENT("طراحی محیط", R.drawable.ic_globe)
}

internal enum class CgiPanel(val title: String, val icon: Int) {
    TRANSFORM("تبدیل", R.drawable.ic_cgi_select), KEYFRAME("کلیدفریم", R.drawable.ic_key),
    ONION("پوسته پیاز", R.drawable.ic_cgi_onion), MASK("ماسک", R.drawable.ic_mask_rect),
    BLEND("حالت ترکیب", R.drawable.ic_cgi_blend), CAMERA("دوربین", R.drawable.ic_camera),
    EFFECTS("افکت‌ها", R.drawable.ic_effect), ADJUST("تنظیم رنگ", R.drawable.ic_adjust),
    SCULPT("تراش", R.drawable.ic_cgi_sculpt), PAINT("رنگ‌آمیزی", R.drawable.ic_cgi_paint),
    MATERIAL("متریال", R.drawable.ic_cgi_material), LIGHT("نور", R.drawable.ic_cgi_light),
    AUDIO("صدا", R.drawable.ic_music),
    ENVIRONMENT("طراحی محیط", R.drawable.ic_globe)
}

private class CgiMaxScroll(c: Context) : ScrollView(c) {
    var maxHeightPx = 0
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = if (maxHeightPx > 0) MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST) else heightMeasureSpec
        super.onMeasure(widthMeasureSpec, h)
    }
}

/**
 * The CGI workspace, kept apart from the video editor: a software 3D viewport with tools on the left,
 * layers on the right, an animation timeline below and render settings. It adapts to phones and tablets.
 */
class CgiActivity : AppCompatActivity() {

    // ---- state ------------------------------------------------------------------------------------

    internal var scene = CgiScene()
    internal val history = CgiHistory()

    /** A key copied from the keyframe panel, and its ease. */
    internal var keyClip: CgiPose? = null
    internal var keyClipEase: CgiEase = CgiEase.SMOOTH
    internal var projectId: String? = null
    internal var projectTitle = "پروژه سه‌بعدی"
    internal var dirty = false
    private var pendingSnapshot = false

    /** -1 nothing, -2 camera, otherwise the object id. */
    internal var selId = -1
    /** The item the finger touched last, which may be a piece inside the selected folder. */
    private var pieceId = -1
    internal var frameNo = 0
    internal var tool = CgiTool.SELECT
    internal var panel: CgiPanel? = null
    internal var playing = false
    /** A look around that does not move the render camera; null shows the render camera. */
    internal var freeView: CgiPose? = null
    internal var onion = false
    internal var onionStep = 6
    internal var motionPath = false
    internal var showGrid = true
    internal var wire = false
    /** 0 low, 1 medium (light meshes while moving), 2 high. */
    internal var quality = 2
    internal var brushMode = CgiSculpt.PULL
    internal var brushSize = 0.35f
    internal var brushStrength = 0.5f
    // The scatter section of the paint panel
    internal var scatterKind = 0
    internal var scatterSize = 0.4f
    internal var scatterCount = 60
    // The environment brush: 0 fog, 1 light, 2 grass, 3 glued shapes; the shape for glued, and the size
    internal var envMode = 0
    internal var envKind = CgiKind.CUBE
    internal var envSize = 0.4f
    internal var paintColor = 0xFFFF3B5C.toInt()

    internal val thumbs = HashMap<String, Bitmap>()
    internal var peaks: FloatArray? = null
    internal val sound = CgiSound()
    private var export: CgiVideoExport? = null

    private var layersOpen = false
    private var tracksOpen = true

    // ---- views ------------------------------------------------------------------------------------

    internal lateinit var viewport: CgiViewport
    internal lateinit var timeline: CgiTimeline
    private lateinit var layers: CgiLayers
    private lateinit var undoBtn: View
    private lateinit var redoBtn: View
    private lateinit var playBtn: ImageView
    private lateinit var pauseBtn: ImageView
    private lateinit var keyBtn: ImageView
    private lateinit var loopBtn: ImageView
    private lateinit var infoChip: TextView
    private lateinit var timeLabel: TextView
    private lateinit var panelCard: LinearLayout
    private lateinit var panelTitle: TextView
    private lateinit var panelIcon: ImageView
    private lateinit var panelBody: LinearLayout
    private lateinit var panelScroll: CgiMaxScroll
    private lateinit var fpsBox: FrameLayout
    private val railButtons = HashMap<CgiTool, CgiToolButton>()

    private val pickAudio = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { importAudio(it) } }
    private val pickProject = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { importProject(it) } }
    private val pickTexture = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { applyTexture(it) } }
    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) importModel(uris) }

    // ---- screen size ------------------------------------------------------------------------------

    private val widthDp: Int get() = resources.configuration.screenWidthDp
    private val heightDp: Int get() = resources.configuration.screenHeightDp
    /** Tablets and large windows: layers and render settings stay on screen. */
    internal val wide: Boolean get() = widthDp >= 840 && heightDp >= 520
    /** A phone held upright. */
    internal val narrow: Boolean get() = widthDp < 600
    /** A phone held sideways. */
    private val short: Boolean get() = heightDp < 480

    // ---- life cycle -------------------------------------------------------------------------------

    /** Builds the screen again; setContentView clears the window, so the assistant button is added back each time. */
    private fun showUi() {
        setContentView(buildUi())
        AssistantOverlay.attach(this) { "cgi" }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val problem = loadStart()
        layersOpen = wide
        showUi()
        refresh()
        loadAudio()
        if (problem != null) Notice.show(this, problem, Notice.Kind.ERROR)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    panel != null -> openPanel(null)
                    layersOpen && !wide -> toggleLayers()
                    else -> finish()
                }
            }
        })
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        pause()
        layersOpen = wide
        showUi()
        renderPanel()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        pause()
        if (dirty) save(announce = false)
    }

    override fun onDestroy() {
        export?.cancel()
        export = null
        sound.release()
        super.onDestroy()
    }

    /** Opens the last project, or the sample scene. Returns a message when the last project could not be read. */
    private fun loadStart(): String? {
        val last = getSharedPreferences("cgi", MODE_PRIVATE).getString("last", null)
        var problem: String? = null
        if (last != null) {
            val file = File(projectsDir(), "$last.json")
            if (file.exists()) {
                try {
                    val (s, title) = CgiFormat.parseProject(file.readText())
                    scene = s
                    projectTitle = title
                    projectId = last
                    return null
                } catch (e: Exception) {
                    problem = "آخرین پروژه خوانده نشد؛ فایل آن دست‌نخورده ماند"
                }
            }
        }
        scene = CgiDemo.night()
        projectTitle = "صحنه نمونه"
        projectId = null
        selId = scene.objects.firstOrNull { it.kind == CgiKind.TORII }?.id ?: -1
        return problem
    }

    // ---- editing ----------------------------------------------------------------------------------

    internal fun selected(): CgiObj? = scene.byId(selId)

    /** The piece last touched when it is inside the selected folder; otherwise the selected item. Colour, material and sculpting use it. */
    internal fun edited(): CgiObj? {
        val p = scene.byId(pieceId)
        return if (p != null && p.id != selId && p.parent == selId) p else selected()
    }

    /** Keeps the scene as it is now, for undo. */
    internal fun snapshot() {
        history.snapshot(scene)
        dirty = true
        if (::undoBtn.isInitialized) markHistory()
    }

    internal fun edit(change: () -> Unit) {
        snapshot()
        change()
        refresh()
    }

    /** A drag on a view is one undo step, taken at its first real change. */
    internal fun beginGesture() {
        pendingSnapshot = true
    }

    internal fun gestureChange() {
        if (pendingSnapshot) {
            snapshot()
            pendingSnapshot = false
        }
        dirty = true
    }

    private fun undo() {
        pause()
        history.undo(scene)?.let { restore(it) }
    }

    private fun redo() {
        pause()
        history.redo(scene)?.let { restore(it) }
    }

    private fun restore(s: CgiScene) {
        val audioBefore = scene.audio?.file
        scene = s
        dirty = true
        if (selId >= 0 && scene.byId(selId) == null) selId = -1
        frameNo = frameNo.coerceIn(0, scene.totalFrames)
        if (scene.audio?.file != audioBefore) loadAudio()
        layers.invalidateRows()
        renderPanel()
        refresh()
    }

    /** The name shown for what the environment brush adds now. */
    internal fun envLabel(): String = when (envMode) {
        0 -> "مه"
        1 -> "نور"
        2 -> "علف"
        3 -> "خمیر"
        else -> "آب"
    }

    internal fun select(id: Int) {
        pieceId = id
        // A piece inside a folder is selected with the whole folder: they are edited as one
        val folder = scene.byId(id)?.parent?.takeIf { it != 0 && scene.byId(it)?.kind == CgiKind.GROUP }
        val target = folder ?: id
        if (target == selId) {
            refresh()
            return
        }
        selId = target
        renderPanel()
        refresh()
    }

    internal fun addObject(kind: CgiKind) {
        snapshot()
        val n = scene.objects.count { it.kind == kind } + 1
        val pose = viewport.cameraPose()
        // New objects appear where the camera is looking, a little apart from each other
        val x = pose.rot.x + (scene.objects.size % 3 - 1) * 0.6f
        val o = CgiEdit.add(scene, kind, "${kindName(kind)} $n", x, pose.rot.z)
        select(o.id)
        if (tool == CgiTool.SCULPT || tool == CgiTool.PAINT) renderPanel()
    }

    /** Adds a fire at the place the camera looks at, and selects its folder. */
    internal fun addFire() {
        snapshot()
        val n = scene.objects.count { it.kind == CgiKind.GROUP && it.name.startsWith("آتش") } + 1
        val pose = viewport.cameraPose()
        val folder = CgiEdit.addFire(scene, "آتش $n", pose.rot.x, pose.rot.z)
        select(folder.id)
    }

    internal fun kindName(k: CgiKind): String = when (k) {
        CgiKind.CUBE -> "مکعب"
        CgiKind.SPHERE -> "کره"
        CgiKind.PYRAMID -> "هرم"
        CgiKind.PLANE -> "صفحه"
        CgiKind.CYLINDER -> "استوانه"
        CgiKind.CONE -> "مخروط"
        CgiKind.TORUS -> "حلقه"
        CgiKind.ROCK -> "سنگ"
        CgiKind.MOON -> "ماه"
        CgiKind.WATER -> "آب"
        CgiKind.TREE -> "درخت"
        CgiKind.TORII -> "دروازه"
        CgiKind.LANTERN -> "فانوس"
        CgiKind.SMOKE -> "دود"
        CgiKind.GRASS -> "علف"
        CgiKind.PEBBLE -> "حصا"
        CgiKind.SLAB -> "تخته‌سنگ"
        CgiKind.RUIN_ARCH -> "طاق سنگی"
        CgiKind.RUIN_PILLAR -> "ستون شکسته"
        CgiKind.RUIN_WALL -> "دیوار شکسته"
        CgiKind.RUIN_WELL -> "چاه سنگی"
        CgiKind.RUIN_BLOCK -> "بلوک سنگی"
        CgiKind.RUIN_RUBBLE -> "آوار سنگی"
        CgiKind.RUIN_PAVING -> "سنگفرش شکسته"
        CgiKind.BUSH -> "بوته"
        CgiKind.PINE -> "کاج"
        CgiKind.ROUND_TREE -> "درخت گرد"
        CgiKind.DEAD_TREE -> "درخت خشک"
        CgiKind.STUMP -> "کنده"
        CgiKind.LOG -> "تنه افتاده"
        CgiKind.REEDS -> "نی"
        CgiKind.MUSHROOM -> "قارچ"
        CgiKind.IMPORTED -> "مدل وارد شده"
        CgiKind.GROUP -> "پوشه"
        CgiKind.SUN -> "خورشید"
        CgiKind.LIGHT -> "نور نقطه‌ای"
    }

    internal fun kindIcon(k: CgiKind): Int = when (k) {
        CgiKind.CUBE -> R.drawable.ic_cgi_cube
        CgiKind.SPHERE -> R.drawable.ic_cgi_sphere
        CgiKind.PYRAMID -> R.drawable.ic_cgi_pyramid
        CgiKind.PLANE -> R.drawable.ic_cgi_plane
        CgiKind.CYLINDER -> R.drawable.ic_cgi_cylinder
        CgiKind.CONE -> R.drawable.ic_cgi_cone
        CgiKind.TORUS -> R.drawable.ic_cgi_torus
        CgiKind.ROCK -> R.drawable.ic_cgi_rock
        CgiKind.MOON -> R.drawable.ic_cgi_moon
        CgiKind.WATER -> R.drawable.ic_cgi_water
        CgiKind.TREE -> R.drawable.ic_cgi_tree
        CgiKind.TORII -> R.drawable.ic_cgi_torii
        CgiKind.LANTERN -> R.drawable.ic_cgi_lantern
        CgiKind.SMOKE -> R.drawable.ic_cgi_smoke
        CgiKind.GRASS -> R.drawable.ic_cgi_plane
        CgiKind.PEBBLE, CgiKind.SLAB -> R.drawable.ic_cgi_rock
        CgiKind.RUIN_ARCH, CgiKind.RUIN_PILLAR, CgiKind.RUIN_WALL, CgiKind.RUIN_WELL, CgiKind.RUIN_BLOCK,
        CgiKind.RUIN_RUBBLE, CgiKind.RUIN_PAVING -> R.drawable.ic_cgi_ruin
        CgiKind.BUSH, CgiKind.PINE, CgiKind.ROUND_TREE -> R.drawable.ic_cgi_tree
        CgiKind.DEAD_TREE -> R.drawable.ic_cgi_dead_tree
        CgiKind.STUMP -> R.drawable.ic_cgi_stump
        CgiKind.LOG -> R.drawable.ic_cgi_log
        CgiKind.REEDS -> R.drawable.ic_cgi_reeds
        CgiKind.MUSHROOM -> R.drawable.ic_cgi_mushroom
        CgiKind.IMPORTED -> R.drawable.ic_cgi_import_file
        CgiKind.GROUP -> R.drawable.ic_import
        CgiKind.SUN -> R.drawable.ic_cgi_sun
        CgiKind.LIGHT -> R.drawable.ic_cgi_light
    }

    /** The add picker: categories, a search box and a compact grid. Each item shows its shape and its name. */
    internal fun showAddMenu(anchor: View) {
        val all = CgiKind.values().filter { it != CgiKind.IMPORTED && (it != CgiKind.SUN || scene.sun() == null) }
        val categories = listOf(
            "همه" to all,
            "گیاهی" to listOf(
                CgiKind.GRASS, CgiKind.BUSH, CgiKind.PINE, CgiKind.ROUND_TREE, CgiKind.TREE,
                CgiKind.DEAD_TREE, CgiKind.STUMP, CgiKind.LOG, CgiKind.REEDS, CgiKind.MUSHROOM
            ),
            "اشیاء" to listOf(
                CgiKind.CUBE, CgiKind.SPHERE, CgiKind.PYRAMID, CgiKind.CYLINDER, CgiKind.CONE,
                CgiKind.TORUS, CgiKind.TORII, CgiKind.LANTERN, CgiKind.PLANE, CgiKind.GROUP
            ),
            "سنگ‌ها" to listOf(
                CgiKind.ROCK, CgiKind.PEBBLE, CgiKind.SLAB, CgiKind.RUIN_ARCH, CgiKind.RUIN_PILLAR, CgiKind.RUIN_WALL,
                CgiKind.RUIN_WELL, CgiKind.RUIN_BLOCK, CgiKind.RUIN_RUBBLE, CgiKind.RUIN_PAVING
            ),
            "آب و آسمان" to listOf(CgiKind.WATER, CgiKind.SMOKE, CgiKind.MOON),
            "نور" to listOf(CgiKind.SUN, CgiKind.LIGHT)
        )
        var dialog: AlertDialog? = null
        var category = 0
        var query = ""
        val chipRow = LinearLayout(this)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            grid.removeAllViews()
            val q = query.trim().lowercase()
            // Any model file from the phone, in every category
            if (q.isEmpty()) {
                val line = LinearLayout(this)
                line.addView(
                    kindTile(R.drawable.ic_cgi_import_file, "فایل از گوشی") { dialog?.dismiss(); chooseModel() },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                )
                for (i in 1 until 4) line.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
                grid.addView(line)
            }
            val shown = categories[category].second.filter { it in all && (q.isEmpty() || kindSearchText(it).contains(q)) }
            shown.chunked(4).forEach { row ->
                val line = LinearLayout(this)
                for (k in row) {
                    line.addView(
                        kindTile(kindIcon(k), kindName(k)) { dialog?.dismiss(); addObject(k) },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                    )
                }
                for (i in row.size until 4) line.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
                grid.addView(line)
            }
            // The fire is an item of its own in the objects category
            if (categories[category].first == "اشیاء" && (q.isEmpty() || "آتش".contains(q))) {
                val line = LinearLayout(this)
                line.addView(
                    kindTile(R.drawable.ic_cgi_fire, "آتش") { dialog?.dismiss(); addFire() },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                )
                for (i in 1 until 4) line.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
                grid.addView(line)
            }
        }
        fun chips() {
            chipRow.removeAllViews()
            categories.forEachIndexed { i, (name, _) ->
                chipRow.addView(
                    text(name, 12f).apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(10), dp(7), dp(10), dp(7))
                        background = shape(if (i == category) CgiTheme.VIOLET_DARK else CgiTheme.SURFACE, 8f, CgiTheme.LINE)
                        setOnClickListener { category = i; chips(); fill() }
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) }
                )
            }
        }
        val field = EditText(this).apply {
            setSingleLine()
            setTextColor(CgiTheme.TEXT)
            background = shape(CgiTheme.PANEL, 10f, CgiTheme.LINE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    query = s?.toString() ?: ""
                    fill()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        chips()
        fill()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
            addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(
                HorizontalScrollView(this@CgiActivity).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(chipRow)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            )
            addView(
                ScrollView(this@CgiActivity).apply { addView(grid) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)).apply { topMargin = dp(6) }
            )
        }
        dialog = AlertDialog.Builder(this).setView(box).create().also { style(it) }
        dialog.show()
    }

    /** One item in the add picker: its shape on top, its name under it. */
    private fun kindTile(res: Int, name: String, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = shape(CgiTheme.PANEL, 12f, CgiTheme.LINE)
        setPadding(dp(4), dp(10), dp(4), dp(8))
        // The picture of the item, with its name under it
        addView(icon(res, 56), LinearLayout.LayoutParams(dp(56), dp(56)))
        addView(text(name, 12f, CgiTheme.TEXT).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
        setOnClickListener { onClick() }
    }

    /** Words the search matches for an item: its Persian and English names, and a few alternatives. */
    private fun kindSearchText(k: CgiKind): String =
        (kindName(k) + " " + k.name + " " + kindAliases[k].orEmpty()).lowercase()

    private val kindAliases = mapOf(
        CgiKind.CUBE to "جعبه box block", CgiKind.SPHERE to "توپ ball orb",
        CgiKind.PYRAMID to "هرمی", CgiKind.PLANE to "زمین ground floor زمین",
        CgiKind.CYLINDER to "لوله pipe column ستون", CgiKind.CONE to "مخروطی",
        CgiKind.TORUS to "حلقه ring donut", CgiKind.ROCK to "stone rock کوه",
        CgiKind.MOON to "ماه moon", CgiKind.WATER to "رودخانه دریاچه river lake",
        CgiKind.TREE to "tree درخت", CgiKind.TORII to "gate دروازه",
        CgiKind.LANTERN to "lamp چراغ فانوس", CgiKind.SMOKE to "fog مه ابر",
        CgiKind.GRASS to "fur موی hair blade", CgiKind.PEBBLE to "stone pebble سنگریزه",
        CgiKind.SLAB to "stone slab rock",
        CgiKind.RUIN_ARCH to "arch gate ruin طاق دروازه سنگی", CgiKind.RUIN_PILLAR to "column pillar broken ستون شکسته",
        CgiKind.RUIN_WALL to "wall ruin دیوار شکسته", CgiKind.RUIN_WELL to "well چاه",
        CgiKind.RUIN_BLOCK to "block cube cut بلوک", CgiKind.RUIN_RUBBLE to "rubble debris heap آوار",
        CgiKind.RUIN_PAVING to "paving tiles floor سنگفرش",
        CgiKind.BUSH to "shrub plant گیاه", CgiKind.DEAD_TREE to "dead bare خشک", CgiKind.STUMP to "stump کنده",
        CgiKind.LOG to "log trunk تنه", CgiKind.REEDS to "reed cattail نی", CgiKind.MUSHROOM to "mushroom قارچ", CgiKind.PINE to "fir کاج tree",
        CgiKind.ROUND_TREE to "oak tree درخت", CgiKind.GROUP to "folder پوشه",
        CgiKind.SUN to "light نور", CgiKind.LIGHT to "lamp point نور نقطه‌ای"
    )

    internal fun askName(title: String, current: String, done: (String) -> Unit) {
        val field = EditText(this).apply {
            setText(current)
            setSelection(current.length)
            setSingleLine()
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(18), dp(8), dp(18), 0)
            addView(field)
        }
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("تأیید") { _, _ ->
                val name = field.text.toString().trim()
                if (name.isNotEmpty()) done(name)
            }
            .setNegativeButton("لغو", null)
            .create().also { style(it) }.show()
    }

    internal fun confirm(question: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setMessage(question)
            .setPositiveButton("بله") { _, _ -> yes() }
            .setNegativeButton("خیر", null)
            .create().also { style(it) }.show()
    }

    private fun style(d: AlertDialog) {
        d.window?.setBackgroundDrawable(shape(CgiTheme.SURFACE, 16f, CgiTheme.LINE))
    }

    // ---- playback ---------------------------------------------------------------------------------

    private var clockStart = 0L
    private var clockFrame = 0

    private val ticker = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!playing) return
            var f = clockFrame + (max(0L, now - clockStart) * scene.fps / 1_000_000_000L).toInt()
            val total = scene.totalFrames
            if (f > total) {
                if (!scene.loop) {
                    frameNo = total
                    pause()
                    return
                }
                clockStart = now
                clockFrame = 0
                f = 0
                sound.stop()
                scene.audio?.let { sound.start(0L, it) }
            }
            if (f != frameNo) {
                frameNo = f
                showFrame()
            }
            scene.audio?.let { sound.sync(timeMs(), it) }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    internal fun timeMs(): Long = frameNo * 1000L / scene.fps

    internal fun play() {
        if (playing) return
        if (frameNo >= scene.totalFrames) frameNo = 0
        // Playing shows what will be rendered
        freeView = null
        playing = true
        clockStart = System.nanoTime()
        clockFrame = frameNo
        sound.stop()
        scene.audio?.let { sound.start(timeMs(), it) }
        Choreographer.getInstance().postFrameCallback(ticker)
        refresh()
    }

    internal fun pause() {
        if (!playing) return
        playing = false
        Choreographer.getInstance().removeFrameCallback(ticker)
        sound.stop()
        refresh()
    }

    private fun stop() {
        pause()
        seek(0)
    }

    internal fun seek(f: Int) {
        frameNo = f.coerceIn(0, scene.totalFrames)
        if (playing) {
            clockStart = System.nanoTime()
            clockFrame = frameNo
            sound.stop()
            scene.audio?.let { sound.start(timeMs(), it) }
        }
        showFrame()
    }

    /** The light update for a new frame: no lists are rebuilt. */
    internal fun showFrame() {
        viewport.invalidate()
        timeline.follow()
        timeline.invalidate()
        timeLabel.text = "%.1fs · %d".format(java.util.Locale.US, frameNo / scene.fps.toFloat(), frameNo)
        markKey()
    }

    // ---- refresh ----------------------------------------------------------------------------------

    internal fun refresh() {
        if (!::viewport.isInitialized) return
        showFrame()
        layers.sync()
        markHistory()
        playBtn.setColorFilter(if (playing) CgiTheme.VIOLET else CgiTheme.TEXT)
        pauseBtn.alpha = if (playing) 1f else 0.4f
        loopBtn.setColorFilter(if (scene.loop) CgiTheme.ACCENT else CgiTheme.DIM)
        for ((t, b) in railButtons) b.mark(t == tool)
        updateChips()
    }

    internal fun updateChips() {
        val (w, h) = scene.render.size()
        infoChip.text = "FOV ${scene.fov.roundToInt()}°  |  $w × $h"
    }

    private fun markHistory() {
        undoBtn.alpha = if (history.canUndo) 1f else 0.35f
        redoBtn.alpha = if (history.canRedo) 1f else 0.35f
    }

    private fun markKey() {
        val keys = if (selId == -2) scene.camKeys else selected()?.keys ?: emptyList()
        keyBtn.alpha = if (selId == -1) 0.35f else 1f
        keyBtn.background = if (keys.any { it.frame == frameNo }) shape(CgiTheme.VIOLET_DARK, 8f) else null
    }

    // ---- keyframes --------------------------------------------------------------------------------

    internal fun selectedKeys(): List<CgiKey> = if (selId == -2) scene.camKeys else selected()?.keys ?: emptyList()

    /** Adds a key at the playhead, or removes the one that is there. */
    internal fun toggleKey() {
        val f = frameNo
        if (selId == -2) {
            edit {
                scene.camKeys = if (scene.camKeys.any { it.frame == f }) scene.camKeys.filter { it.frame != f }
                else CgiEdit.addKey(scene.camKeys, scene.camBase, f, freeView ?: scene.camPose(f.toFloat()))
            }
        } else {
            val o = selected() ?: return
            if (scene.lockedDeep(o)) return lockedNotice()
            edit {
                if (o.keys.any { it.frame == f }) {
                    // Removing the last key leaves the object where it is now
                    if (o.keys.size == 1) o.base = o.keys[0].pose
                    o.keys = o.keys.filter { it.frame != f }
                } else o.keys = CgiEdit.addKey(o.keys, o.base, f, o.pose(f))
            }
        }
        if (panel == CgiPanel.KEYFRAME) renderPanel()
    }

    internal fun jumpKey(step: Int) {
        val keys = selectedKeys()
        val k = if (step > 0) keys.firstOrNull { it.frame > frameNo } else keys.lastOrNull { it.frame < frameNo }
        k?.let {
            seek(it.frame)
            if (panel != null) renderPanel()
        }
    }

    internal fun lockedNotice() = Notice.show(this, "این لایه قفل است", Notice.Kind.WARNING)

    // ---- tools and panels ---------------------------------------------------------------------------

    internal fun pickTool(t: CgiTool) {
        tool = t
        val p = when (t) {
            CgiTool.SCULPT -> CgiPanel.SCULPT
            CgiTool.PAINT -> CgiPanel.PAINT
            CgiTool.MATERIAL -> CgiPanel.MATERIAL
            CgiTool.LIGHT -> CgiPanel.LIGHT
            CgiTool.CAMERA -> CgiPanel.CAMERA
            CgiTool.EFFECTS -> CgiPanel.EFFECTS
            CgiTool.ENVIRONMENT -> CgiPanel.ENVIRONMENT
            else -> null
        }
        openPanel(p)
    }

    internal fun openPanel(p: CgiPanel?) {
        panel = p
        renderPanel()
        refresh()
    }

    internal fun togglePanel(p: CgiPanel) = openPanel(if (panel == p) null else p)

    internal fun isPanel(p: CgiPanel): Boolean = panel == p

    internal fun toggleOnion() {
        onion = !onion
        openPanel(if (onion) CgiPanel.ONION else null)
    }

    /** Builds the open panel again, after the selection or the scene changed. */
    internal fun renderPanel() {
        if (!::panelCard.isInitialized) return
        val p = panel
        if (p == null) {
            panelCard.visibility = View.GONE
            return
        }
        panelCard.visibility = View.VISIBLE
        panelTitle.text = p.title
        panelIcon.setImageResource(p.icon)
        panelIcon.contentDescription = p.title
        val at = panelScroll.scrollY
        panelBody.removeAllViews()
        panelContent(p, panelBody)
        panelScroll.post { panelScroll.scrollY = at }
    }

    // ---- layout ------------------------------------------------------------------------------------

    private fun buildUi(): View {
        railButtons.clear()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CgiTheme.BG)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            // A small frame around the studio, as in the reference screen
            v.setPadding(b.left + dp(5), b.top + dp(3), b.right + dp(5), b.bottom + dp(3))
            insets
        }
        root.addView(buildTopBar())

        val body = LinearLayout(this)
        body.addView(buildRail(), LinearLayout.LayoutParams(dp(railWidth()), ViewGroup.LayoutParams.MATCH_PARENT))

        val dock = if (widthDp >= 1100) 270 else 232
        val stageRow = LinearLayout(this)
        stageRow.addView(buildStage(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        if (wide) {
            stageRow.addView(layers, LinearLayout.LayoutParams(dp(dock), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = dp(6) })
            val render = ScrollView(this).apply {
                background = shape(CgiTheme.PANEL, 12f, CgiTheme.LINE)
                addView(renderSettings(docked = true))
            }
            stageRow.addView(render, LinearLayout.LayoutParams(dp(dock), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = dp(6) })
        }
        body.addView(stageRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) })
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(4) })

        // The bottom bar (tools, keys, time, zoom). The timeline opens under it, across the whole width
        val bottomHeight = if (short) 150 else if (wide) 262 else 228
        root.addView(
            buildTimeline(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (tracksOpen) dp(bottomHeight) else ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return root
    }

    private fun railWidth(): Int = if (short) 46 else if (narrow) 54 else 72

    private fun buildTopBar(): View {
        val small = if (narrow) 36 else 38
        fun row() = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(6), dp(2))
        }
        fun gap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginStart = dp(2) }

        val back = iconButton(R.drawable.ic_chevron, "برگشت", small) { finish() }
        val brand = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@CgiActivity).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(text("Creative", if (narrow) 16f else 18f, Color.WHITE).apply {
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(6), 0, dp(6), 0)
            })
            addView(text("CGI", 11f, Color.WHITE).apply {
                background = shape(CgiTheme.VIOLET_DARK, 6f)
                setPadding(dp(6), dp(3), dp(6), dp(3))
            })
        }
        val project = iconButton(R.drawable.ic_import, "پروژه‌ها", small) { showProjectMenu(it) }
        undoBtn = iconButton(R.drawable.ic_undo, "برگشت تغییر", small) { undo() }
        redoBtn = iconButton(R.drawable.ic_redo, "انجام دوباره", small) { redo() }
        playBtn = iconButton(R.drawable.ic_play, "پخش", small) { play() }
        pauseBtn = iconButton(R.drawable.ic_pause, "مکث", small) { pause() }
        pauseBtn.setColorFilter(CgiTheme.TEXT)
        val stopBtn = iconButton(R.drawable.ic_cgi_stop, "توقف", small) { stop() }
        stopBtn.setColorFilter(CgiTheme.TEXT)
        val add = iconButton(R.drawable.ic_add, "افزودن جسم", small) { showAddMenu(it) }
        val save = pillButton(R.drawable.ic_save, null, "ذخیره پروژه", false) { save(announce = true) }
        val settings = iconButton(R.drawable.ic_settings, "تنظیمات", small) { showSettings() }
        val exportBtn = pillButton(R.drawable.ic_export, null, "خروجی", true) { showExport() }

        layers = CgiLayers(this, closable = !wide)
        val layersBtn = iconButton(R.drawable.ic_layers, "لایه‌ها", small) { toggleLayers() }

        val one = row()
        one.addView(brand)
        one.addView(barDivider(), LinearLayout.LayoutParams(dp(1), dp(22)).apply { marginStart = dp(4) })
        one.addView(undoBtn, gap())
        one.addView(pauseBtn, gap())
        one.addView(playBtn, gap())
        one.addView(stopBtn, gap())
        one.addView(redoBtn, gap())
        one.addView(barDivider(), LinearLayout.LayoutParams(dp(1), dp(22)).apply { marginStart = dp(4) })
        one.addView(add, gap())
        one.addView(layersBtn, gap())
        one.addView(settings, gap())
        one.addView(barDivider(), LinearLayout.LayoutParams(dp(1), dp(22)).apply { marginStart = dp(4) })
        one.addView(project, gap())
        one.addView(save, gap())
        one.addView(exportBtn, gap())
        one.addView(back, gap())
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CgiTheme.PANEL)
        }
        if (narrow) {
            bar.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(one)
            })
        } else {
            bar.addView(one)
        }
        return bar
    }

    /** The tools sit in two separate panels on the left, each with its own category. */
    private fun buildRail(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(3), dp(4), dp(3), dp(4))
        }
        val tools = listOf(
            CgiTool.SELECT, CgiTool.MOVE, CgiTool.ROTATE, CgiTool.SCALE, CgiTool.CAMERA, CgiTool.PAINT,
            CgiTool.SCULPT, CgiTool.MATERIAL, CgiTool.LIGHT, CgiTool.EFFECTS, CgiTool.ENVIRONMENT
        )
        for (t in tools) {
            val b = CgiToolButton(this, t.icon, t.label, false, railWidth() - 14, if (short) 40 else 50) { pickTool(t) }
            railButtons[t] = b
            val box = FrameLayout(this).apply { background = shape(CgiTheme.SURFACE, 12f, CgiTheme.LINE) }
            box.addView(b)
            col.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(CgiTheme.PANEL)
            addView(col)
        }
    }

    private fun buildStage(): View {
        val stage = FrameLayout(this).apply { background = shape(CgiTheme.BG, 12f, CgiTheme.LINE) }
        stage.clipToOutline = true
        viewport = CgiViewport(this)
        stage.addView(viewport, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Top left: preview quality. The object tools are in the items panel; the camera is in the camera panel
        val chips = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val qualities = listOf("پایین", "متوسط", "بالا")
        chips.addView(dropdown(qualities, quality, if (narrow) "" else "کیفیت: ") {
            quality = it
            viewport.invalidate()
        }.apply { contentDescription = "کیفیت پیش‌نمایش" })
        stage.addView(chips, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(8), dp(8), 0, 0) })

        val barHeight = if (short) 42 else 54
        viewport.bottomInset = dp(12).toFloat()
        infoChip = text("", 10.5f, CgiTheme.TEXT).apply {
            background = shape(CgiTheme.OVERLAY, 7f)
            setPadding(dp(7), dp(4), dp(7), dp(4))
        }
        stage.addView(infoChip, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(8), 0, 0, dp(12)) })
        // Bottom right: the ready-made textures, wrapped round the selected item
        thread { loadReadyTextures() }
        val textures = iconButton(R.drawable.ic_cgi_textures, "تکسچر های آماده", 40) { showReadyTextures() }
        textures.background = shape(CgiTheme.PANEL, 10f, CgiTheme.LINE)
        stage.addView(textures, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(8), dp(12)) })

        // The panel of the current tool
        panelCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(CgiTheme.OVERLAY, 14f, CgiTheme.LINE)
            setPadding(dp(10), dp(4), dp(10), dp(8))
            visibility = View.GONE
            isClickable = true
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        panelIcon = icon(R.drawable.ic_cgi_select, 22)
        head.addView(panelIcon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
        panelTitle = text("", 13.5f, CgiTheme.ACCENT)
        head.addView(panelTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(iconButton(R.drawable.ic_close, "بستن", 32) { openPanel(null) })
        panelCard.addView(head)
        panelBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panelScroll = CgiMaxScroll(this)
        panelScroll.addView(panelBody)
        panelCard.addView(panelScroll)
        val panelPlace = if (narrow) {
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
                .apply { setMargins(dp(6), 0, dp(6), dp(barHeight + 12)) }
        } else {
            FrameLayout.LayoutParams(dp(250), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                .apply { setMargins(dp(8), dp(if (short) 8 else 48), 0, 0) }
        }
        stage.addView(panelCard, panelPlace)

        if (!wide) {
            layers.visibility = if (layersOpen) View.VISIBLE else View.GONE
            stage.addView(layers, FrameLayout.LayoutParams(dp(if (narrow) 214 else 236), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END).apply { setMargins(0, dp(4), dp(4), dp(barHeight + 12)) })
        }
        stage.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = bottom - top
            val allowed = if (narrow) min(dp(236), (h * 0.55f).toInt()) else h - dp(if (short) 56 else barHeight + 96)
            val limit = max(dp(90), allowed)
            if (panelScroll.maxHeightPx != limit) {
                panelScroll.maxHeightPx = limit
                panelScroll.post { panelScroll.requestLayout() }
            }
        }
        return stage
    }

    /** A thin line between the groups of a bar. */
    private fun barDivider(): View = View(this).apply { setBackgroundColor(CgiTheme.LINE) }

    private fun buildTimeline(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(CgiTheme.PANEL, 12f, CgiTheme.LINE)
        }
        timeline = CgiTimeline(this)
        fun gap(v: View) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(5) }
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        // Frame rate and length, keys, then time, zoom, loop, sound and the height. All kept together
        fpsBox = FrameLayout(this)
        head.addView(fpsBox, gap(head))
        fillTimeChoices()
        head.addView(barDivider(), LinearLayout.LayoutParams(dp(1), dp(22)).apply { marginStart = dp(8) })
        keyBtn = iconButton(R.drawable.ic_key, "افزودن یا حذف کلید", 36) { toggleKey() }
        head.addView(keyBtn, gap(keyBtn))
        head.addView(iconButton(R.drawable.ic_key_prev, "کلید قبلی", 36) { jumpKey(-1) }, gap(keyBtn))
        head.addView(iconButton(R.drawable.ic_key_next, "کلید بعدی", 36) { jumpKey(1) }, gap(keyBtn))
        timeLabel = text("", 11.5f, Color.WHITE).apply { setPadding(dp(8), 0, dp(8), 0) }
        head.addView(timeLabel, gap(keyBtn))
        head.addView(iconButton(R.drawable.ic_zoom_out, "کوچک‌نمایی", 36) { timeline.zoomTo(timeline.zoom - 1f) }, gap(keyBtn))
        head.addView(iconButton(R.drawable.ic_zoom_in, "بزرگ‌نمایی", 36) { timeline.zoomTo(timeline.zoom + 1f) }, gap(keyBtn))
        loopBtn = iconButton(R.drawable.ic_cgi_loop, "تکرار", 36) {
            scene.loop = !scene.loop
            dirty = true
            refresh()
        }
        head.addView(loopBtn, gap(keyBtn))
        head.addView(iconButton(R.drawable.ic_music, "صدا", 36) { if (scene.audio == null) chooseAudio() else togglePanel(CgiPanel.AUDIO) }, gap(keyBtn))
        head.addView(iconButton(R.drawable.ic_up, "باز و بسته کردن تایم‌لاین", 36) {
            tracksOpen = !tracksOpen
            showUi()
            renderPanel()
            refresh()
        }.apply { rotation = if (tracksOpen) 180f else 0f }, gap(keyBtn))
        val headScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(head)
        }
        box.addView(headScroll)
        timeline.visibility = if (tracksOpen) View.VISIBLE else View.GONE
        box.addView(timeline, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return box
    }

    private fun fillTimeChoices() {
        val rates = listOf(24, 30, 60)
        val lengths = listOf(2, 3, 5, 8, 10, 15, 20, 30, 60)
        val row = LinearLayout(this)
        row.addView(dropdown(rates.map { it.toString() }, rates.indexOf(scene.fps).coerceAtLeast(0), "FPS: ") { i ->
            if (rates[i] == scene.fps) return@dropdown
            pause()
            val seconds = frameNo / scene.fps.toFloat()
            edit { CgiEdit.setFps(scene, rates[i]) }
            seek((seconds * scene.fps).roundToInt())
        })
        val names = lengths.map { "${it}s" }
        val at = lengths.indexOf(scene.durSec)
        row.addView(
            dropdown(if (at < 0) names + "${scene.durSec}s" else names, if (at < 0) names.size else at, "مدت: ") { i ->
                if (i >= lengths.size || lengths[i] == scene.durSec) return@dropdown
                pause()
                edit { scene.durSec = lengths[i] }
                seek(frameNo)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6); marginEnd = dp(4) }
        )
        fpsBox.removeAllViews()
        fpsBox.addView(row)
    }

    private fun toggleLayers() {
        if (wide) return
        layersOpen = !layersOpen
        layers.visibility = if (layersOpen) View.VISIBLE else View.GONE
        if (layersOpen) layers.sync()
    }

    internal fun closeLayers() {
        if (layersOpen) toggleLayers()
    }

    // ---- settings and render settings ---------------------------------------------------------------

    private fun dialogBody(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(12))
    }

    private fun showSettings() {
        val col = dialogBody()
        col.addView(text("نام پروژه", 11.5f, CgiTheme.DIM))
        val name = EditText(this).apply {
            setText(projectTitle)
            setSingleLine()
            setTextColor(Color.WHITE)
        }
        col.addView(name)
        col.addView(text("کیفیت پیش‌نمایش", 11.5f, CgiTheme.DIM))
        col.addView(segmented(listOf("پایین", "متوسط", "بالا"), quality) { quality = it })
        col.addView(text("شبکه زمین", 11.5f, CgiTheme.DIM).apply { setPadding(0, dp(10), 0, dp(4)) })
        col.addView(segmented(listOf("روشن", "خاموش"), if (showGrid) 0 else 1) { showGrid = it == 0 })
        col.addView(text("نمایش", 11.5f, CgiTheme.DIM).apply { setPadding(0, dp(10), 0, dp(4)) })
        col.addView(segmented(listOf("پُر", "سیمی"), if (wire) 1 else 0) { wire = it == 1 })
        val dlg = AlertDialog.Builder(this).setTitle("تنظیمات").setView(ScrollView(this).apply { addView(col) })
            .setPositiveButton("بستن", null).create()
        dlg.setOnDismissListener {
            val t = name.text.toString().trim()
            if (t.isNotEmpty() && t != projectTitle) {
                projectTitle = t
                dirty = true
            }
            refresh()
        }
        style(dlg)
        dlg.show()
    }

    /** The render choices, shown in the dock on tablets and in the export window on phones. */
    private fun renderSettings(docked: Boolean): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        if (docked) col.addView(text("تنظیمات رندر", 13.5f, Color.WHITE).apply { setPadding(0, 0, 0, dp(4)) })
        fun choice(label: String, options: List<String>, selected: Int, apply: (CgiRenderSettings, Int) -> CgiRenderSettings) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(text(label, 12f, CgiTheme.DIM), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(dropdown(options, selected) { i ->
                edit { scene.render = apply(scene.render, i) }
            }, LinearLayout.LayoutParams(dp(112), ViewGroup.LayoutParams.WRAP_CONTENT))
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        }
        val r = scene.render
        val sizes = listOf(480, 720, 1080)
        val rates = listOf(24, 30, 60)
        choice("کیفیت رندر", listOf("پیش‌نویس", "نهایی"), if (r.fine) 1 else 0) { s, i -> s.copy(fine = i == 1) }
        choice("وضوح", sizes.map { "${it}p" }, sizes.indexOf(r.shortSide).coerceAtLeast(0)) { s, i -> s.copy(shortSide = sizes[i]) }
        choice("نسبت تصویر", listOf("16:9", "9:16", "1:1"), r.aspect) { s, i -> s.copy(aspect = i) }
        choice("فریم بر ثانیه", rates.map { it.toString() }, rates.indexOf(r.fps).coerceAtLeast(0)) { s, i -> s.copy(fps = rates[i]) }
        choice("قالب", listOf("MP4", "PNG"), r.format.ordinal) { s, i -> s.copy(format = CgiFormatType.values()[i]) }
        if (docked) {
            col.addView(wideButton(R.drawable.ic_play, "رندر", filled = true) { render() })
            col.addView(wideButton(R.drawable.ic_download, "خروجی پروژه") { exportProject() })
        }
        return col
    }

    private fun showExport() {
        pause()
        val col = dialogBody()
        col.addView(renderSettings(docked = false))
        val dlg = AlertDialog.Builder(this).setTitle("خروجی").setView(ScrollView(this).apply { addView(col) }).create()
        col.addView(wideButton(R.drawable.ic_play, "رندر ویدیو (MP4)", filled = true) { dlg.dismiss(); renderVideo() })
        col.addView(wideButton(R.drawable.ic_photo, "ذخیره همین فریم (PNG)") { dlg.dismiss(); renderImage() })
        col.addView(wideButton(R.drawable.ic_download, "خروجی پروژه (ZIP)") { dlg.dismiss(); exportProject() })
        style(dlg)
        dlg.show()
    }

    private fun render() {
        if (scene.render.format == CgiFormatType.PNG) renderImage() else renderVideo()
    }

    // ---- export ------------------------------------------------------------------------------------

    private fun renderImage() {
        pause()
        val (w, h) = scene.render.size()
        val copy = scene.copy()
        val at = frameNo.toFloat()
        val density = resources.displayMetrics.density
        thread {
            val result = runCatching {
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                CgiShot(density).render(copy, at, bitmap, low = false)
                try {
                    CgiFiles.savePicture(applicationContext, bitmap)
                } finally {
                    bitmap.recycle()
                }
            }
            runOnUiThread {
                if (result.isSuccess) Notice.show(this, "تصویر در Pictures/Creative ذخیره شد", Notice.Kind.SUCCESS)
                else Notice.show(this, "تصویر ذخیره نشد: ${result.exceptionOrNull()?.message ?: "خطای نامشخص"}", Notice.Kind.ERROR)
            }
        }
    }

    private fun renderVideo() {
        if (export != null) return
        pause()
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(CgiTheme.VIOLET)
        }
        val percent = text("0%", 13f, Color.WHITE)
        val col = dialogBody()
        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(percent)
        val dlg = AlertDialog.Builder(this).setTitle("در حال رندر").setView(col).setCancelable(false)
            .setNegativeButton("لغو") { _, _ -> export?.cancel() }
            .create()
        style(dlg)
        dlg.show()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val audio = scene.audio?.takeIf { !it.muted }?.let { File(audioDir(), it.file) }?.takeIf { it.exists() }
        export = CgiVideoExport(
            this, scene.copy(), audio,
            onProgress = {
                bar.progress = it
                percent.text = "$it%"
            },
            onDone = { error ->
                export = null
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (!isDestroyed) dlg.dismiss()
                if (error == null) Notice.show(this, "ویدیو در Movies/Creative ذخیره شد", Notice.Kind.SUCCESS)
                else Notice.show(this, "رندر ناموفق: $error", Notice.Kind.ERROR)
            }
        ).also { it.start() }
    }

    private fun exportProject() {
        val json = CgiFormat.sceneJson(scene, projectTitle).toString()
        val audio = scene.audio?.let { File(audioDir(), it.file) }?.takeIf { it.exists() }
        thread {
            val result = runCatching { CgiFiles.saveProjectZip(applicationContext, json, audio) }
            runOnUiThread {
                if (result.isSuccess) Notice.show(this, "پروژه در Download/Creative ذخیره شد", Notice.Kind.SUCCESS)
                else Notice.show(this, "خروجی پروژه ساخته نشد: ${result.exceptionOrNull()?.message ?: "خطای نامشخص"}", Notice.Kind.ERROR)
            }
        }
    }

    // ---- audio -------------------------------------------------------------------------------------

    internal fun audioDir(): File = File(projectsDir(), "audio").apply { mkdirs() }

    internal fun chooseAudio() = pickAudio.launch("audio/*")

    internal fun chooseTexture() = pickTexture.launch("image/*")

    /**
     * Wraps the picture from the gallery round the selected item. It is read at up to 1024 pixels on its longest side
     * and kept as a texture of its own, so its colours are not turned into one colour per point.
     */
    private fun applyTexture(uri: Uri) {
        val o = selected() ?: return
        if (!o.kind.hasMesh) return
        thread {
            val base = runCatching { Media.picture(this, uri, 1024) }.getOrNull()?.let { bmp ->
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                CgiSurface.baseOf(bmp.width, bmp.height, pixels)
            }
            val key = "u" + java.util.UUID.randomUUID().toString().replace("-", "").take(16)
            val placed = base != null && CgiSurface.putTexture(key, base)
            runOnUiThread {
                if (!placed) Notice.show(this, "تصویر خوانده نشد یا جای تکسچر تمام شده", Notice.Kind.ERROR)
                else edit {
                    o.texture = key
                    o.edits = CgiEdits(o.edits?.offsets, null)
                    o.material = o.material.copy(color = 0xFFFFFFFF.toInt())
                }
            }
        }
    }

    /** The ready textures the user supplied, in the order of the menu. */
    private val readyTextures = intArrayOf(
        R.raw.texture_stone_grey, R.raw.texture_floor_pixel, R.raw.texture_paving,
        R.raw.texture_green_fabric, R.raw.texture_grass, R.raw.texture_carpet,
        R.raw.texture_gravel, R.raw.texture_water, R.raw.texture_slate
    )

    private val readyNames = listOf(
        "سنگ خاکستری", "کف سنگی پیکسلی", "سنگفرش رنگی", "پارچه سبز", "چمن", "قالی سبز", "شن و خاک", "آب", "سنگ تیره"
    )

    /** Small copies of the ready textures for the menu, made the first time the menu opens. */
    private val readyThumbs: List<Bitmap?> by lazy {
        readyTextures.map { res ->
            BitmapFactory.decodeResource(resources, res, BitmapFactory.Options().apply { inSampleSize = 3 })
        }
    }

    /** Decodes the ready textures into the picture store, on a thread of their own, so the screen does not wait. */
    private fun loadReadyTextures() {
        for ((i, res) in readyTextures.withIndex()) {
            val bmp = BitmapFactory.decodeResource(resources, res) ?: continue
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            CgiSurface.setReady(i, bmp.width, bmp.height, pixels)
            bmp.recycle()
        }
        runOnUiThread { if (::viewport.isInitialized) viewport.invalidate() }
    }

    /** The ready textures as a grid of pictures. A tap asks whether the selected item gets it. */
    private fun showReadyTextures() {
        val grid = GridLayout(this).apply {
            columnCount = 3
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val dialog = AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(grid) }).create()
        for (i in readyTextures.indices) {
            val picture = ImageView(this).apply {
                setImageBitmap(readyThumbs[i])
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = readyNames[i]
                setOnClickListener {
                    dialog.dismiss()
                    pickReady(i)
                }
            }
            grid.addView(picture, GridLayout.LayoutParams().apply {
                width = dp(96)
                height = dp(96)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        dialog.also { style(it) }.show()
    }

    /** Asks whether the selected item gets ready texture [index]. Nothing changes unless the answer is yes. */
    private fun pickReady(index: Int) {
        val o = selected()
        if (o == null || !o.kind.hasMesh) {
            AlertDialog.Builder(this).setMessage("اول یک جسم را انتخاب کن").setPositiveButton("باشه", null)
                .create().also { style(it) }.show()
            return
        }
        confirm("تکسچر «${readyNames[index]}» روی «${o.name}» عوض شود؟") {
            edit {
                o.texture = "r$index"
                o.edits = CgiEdits(o.edits?.offsets, null)
                o.material = o.material.copy(color = 0xFFFFFFFF.toInt())
            }
        }
    }

    /** Any file from the phone: the model file (OBJ, glTF/GLB, STL, PLY) and, when it needs them, its MTL and pictures. */
    internal fun chooseModel() = pickModel.launch(arrayOf("*/*"))

    /** Reads the picked files, decodes the picture and puts the model in front of the camera. Nothing is shown when a file cannot be read. */
    private fun importModel(uris: List<Uri>) {
        thread {
            val files = HashMap<String, ByteArray>()
            for (uri in uris) {
                val name = runCatching {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull() ?: continue
                val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: continue
                files[name.lowercase()] = bytes
            }
            val model = CgiImport.load(files)
            val title = files.keys.firstOrNull { it.substringAfterLast('.', "") in setOf("obj", "glb", "gltf", "stl", "ply") }
                ?.substringBeforeLast('.') ?: "مدل"
            val picture = model?.image?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
            }
            val pixels = picture?.let { bmp -> IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) } }
            val paint = model?.let { CgiImport.colours(it, pixels, picture?.width ?: 0, picture?.height ?: 0) }
            runOnUiThread {
                if (model != null) {
                    snapshot()
                    val pose = viewport.cameraPose()
                    val n = scene.objects.count { it.kind == CgiKind.IMPORTED } + 1
                    val o = CgiEdit.addImported(scene, "$title $n", model.mesh, pose.rot.x, pose.rot.z)
                    // The picture, or the file's own paint, goes on every point; otherwise the material colour of the file is used
                    if (paint != null) o.edits = CgiEdits(null, paint)
                    else model.colour?.let { o.material = o.material.copy(color = it) }
                    select(o.id)
                }
            }
        }
    }

    private fun importAudio(uri: Uri) {
        val title = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: "صدا"
        thread {
            val name = "a${System.currentTimeMillis()}"
            val target = File(audioDir(), name)
            val result = runCatching {
                contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
            }
            runOnUiThread {
                if (result.isFailure) {
                    target.delete()
                    Notice.show(this, "صدا خوانده نشد", Notice.Kind.ERROR)
                } else {
                    edit { scene.audio = CgiAudio(name, title) }
                    loadAudio()
                    openPanel(CgiPanel.AUDIO)
                }
            }
        }
    }

    internal fun loadAudio() {
        peaks = null
        val audio = scene.audio
        val file = audio?.let { File(audioDir(), it.file) }
        sound.load(file)
        if (audio != null && sound.durationMs <= 0) Notice.show(this, "فایل صدای پروژه پخش نمی‌شود", Notice.Kind.WARNING)
        if (file == null || !file.exists()) {
            if (::timeline.isInitialized) timeline.invalidate()
            return
        }
        thread {
            val read = runCatching { Media.envelope(applicationContext, Uri.fromFile(file), Media.BUCKET_MS) }.getOrNull()
            runOnUiThread {
                if (scene.audio?.file == file.name) {
                    peaks = read
                    timeline.invalidate()
                }
            }
        }
    }

    // ---- projects ----------------------------------------------------------------------------------

    private fun projectsDir(): File = File(filesDir, "cgi").apply { mkdirs() }

    /** Writes a temporary file first and then renames it, so a failed save never leaves a half-written project. */
    internal fun save(announce: Boolean): Boolean {
        val id = projectId ?: ("p" + System.currentTimeMillis()).also { projectId = it }
        val target = File(projectsDir(), "$id.json")
        val temp = File(projectsDir(), "$id.json.tmp")
        return try {
            temp.writeText(CgiFormat.sceneJson(scene, projectTitle).toString())
            if (!temp.renameTo(target)) {
                target.delete()
                check(temp.renameTo(target)) { "rename failed" }
            }
            getSharedPreferences("cgi", MODE_PRIVATE).edit().putString("last", id).apply()
            dirty = false
            if (announce) Notice.show(this, "پروژه ذخیره شد", Notice.Kind.SUCCESS)
            true
        } catch (e: Exception) {
            temp.delete()
            Notice.show(this, "پروژه ذخیره نشد: ${e.message ?: "خطای نامشخص"}", Notice.Kind.ERROR)
            false
        }
    }

    private fun showProjectMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        listOf(
            "پروژه جدید", "صحنه نمونه", "دنیای کامل",
            "بازکردن پروژه", "ذخیره به‌عنوان نسخه تازه", "وارد کردن فایل پروژه", "حذف این پروژه"
        ).forEachIndexed { i, s -> menu.menu.add(0, i, i, s) }
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> start(CgiDemo.blank("${kindName(CgiKind.CUBE)} 1"), "پروژه سه‌بعدی", null)
                1 -> start(CgiDemo.night(), "صحنه نمونه", null)
                2 -> start(CgiDemo.full(), "دنیای کامل", null)
                3 -> showOpenProjects()
                4 -> {
                    projectId = null
                    projectTitle = "$projectTitle (نسخه)"
                    save(announce = true)
                }
                5 -> pickProject.launch(arrayOf("application/zip", "application/json", "application/octet-stream"))
                6 -> confirm("پروژه «$projectTitle» برای همیشه حذف شود؟") {
                    projectId?.let { id -> File(projectsDir(), "$id.json").delete() }
                    getSharedPreferences("cgi", MODE_PRIVATE).edit().remove("last").apply()
                    projectId = null
                    dirty = false
                    start(CgiDemo.blank("${kindName(CgiKind.CUBE)} 1"), "پروژه سه‌بعدی", null)
                }
            }
            true
        }
        menu.show()
    }

    /** Switches to another scene; unsaved work is saved first. */
    private fun start(next: CgiScene, title: String, id: String?) {
        pause()
        if (dirty && !save(announce = false)) return
        scene = next
        projectTitle = title
        projectId = id
        dirty = false
        history.clear()
        thumbs.clear()
        frameNo = 0
        selId = -1
        freeView = null
        panel = null
        if (id != null) getSharedPreferences("cgi", MODE_PRIVATE).edit().putString("last", id).apply()
        showUi()
        loadAudio()
        refresh()
    }

    private fun showOpenProjects() {
        if (dirty) save(announce = false)
        val files = projectsDir().listFiles { f -> f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            Notice.show(this, "هنوز پروژه‌ای ذخیره نشده است", Notice.Kind.WARNING)
            return
        }
        val names = files.map { f ->
            runCatching { JSONObject(f.readText()).optString("title", f.nameWithoutExtension) }
                .getOrDefault(f.nameWithoutExtension)
        }.toTypedArray()
        val dlg = AlertDialog.Builder(this).setTitle("بازکردن پروژه").setItems(names) { _, i ->
            try {
                val (s, title) = CgiFormat.parseProject(files[i].readText())
                start(s, title, files[i].nameWithoutExtension)
            } catch (e: Exception) {
                // The file is left as it is, so a damaged project can be recovered by hand
                Notice.show(this, "این پروژه خوانده نشد؛ فایل دست‌نخورده ماند", Notice.Kind.ERROR)
            }
        }.create()
        style(dlg)
        dlg.show()
    }

    private fun importProject(uri: Uri) {
        thread {
            val result = runCatching { CgiFiles.readProject(applicationContext, uri, audioDir()) }
            runOnUiThread {
                val loaded = result.getOrNull()
                if (loaded == null) Notice.show(this, "این فایل، پروژه سه‌بعدی Creative نیست", Notice.Kind.ERROR)
                else {
                    start(loaded.first, loaded.second, null)
                    dirty = true
                    save(announce = true)
                }
            }
        }
    }
}
