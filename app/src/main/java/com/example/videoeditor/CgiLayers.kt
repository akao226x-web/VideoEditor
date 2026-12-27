package com.example.videoeditor

import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.ScrollView

/**
 * The layers list: the camera and every object, with groups that open and close.
 * Eye and lock are on every row; the selected row also has move, group, copy and delete.
 * Rows are rebuilt only when the scene or the selection changes.
 */
internal class CgiLayers(private val host: CgiActivity, closable: Boolean) : LinearLayout(host) {
    private val list = LinearLayout(host).apply { orientation = VERTICAL }
    private val shot = CgiShot(resources.displayMetrics.density)
    private var signature = ""

    private fun px(v: Int) = host.dp(v)

    init {
        orientation = VERTICAL
        background = host.shape(CgiTheme.PANEL, 12f, CgiTheme.LINE)
        setPadding(px(6), px(6), px(6), px(6))
        val head = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(host.icon(R.drawable.ic_layers, 18), LayoutParams(px(18), px(18)))
        head.addView(
            host.text("لایه‌ها", 13f, CgiTheme.ACCENT),
            LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(6) }
        )
        head.addView(host.iconButton(R.drawable.ic_add, "افزودن شیء", 32) { host.showAddMenu(it) })
        if (closable) head.addView(host.iconButton(R.drawable.ic_close, "بستن لایه‌ها", 32) { host.closeLayers() })
        addView(head, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val scroll = ScrollView(host).apply { isVerticalScrollBarEnabled = false }
        scroll.addView(list)
        addView(scroll, LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = px(4) })
    }

    fun invalidateRows() {
        signature = ""
    }

    /** Called after any change; rebuilds only when something shown here changed. */
    fun sync() {
        val s = host.scene
        val sb = StringBuilder().append(host.selId).append('|').append(s.objects.size).append('|')
        for (o in s.objects) {
            sb.append(o.id).append(':').append(o.name).append(':').append(o.visible).append(o.locked)
                .append(':').append(o.parent).append(':').append(o.open).append(':').append(o.kind.ordinal)
                .append(':').append(o.material.hashCode()).append(':').append(System.identityHashCode(o.edits)).append(';')
        }
        val now = sb.toString()
        if (now != signature) {
            signature = now
            rebuild()
        }
    }

    private fun rebuild() {
        list.removeAllViews()
        list.addView(row(-2, null))
        for (o in host.scene.ordered(false)) list.addView(row(o.id, o))
    }

    private fun thumb(o: CgiObj): Bitmap? {
        val key = "${o.id}:${o.kind.ordinal}:${o.material.hashCode()}:${System.identityHashCode(o.edits)}"
        host.thumbs[key]?.let { return it }
        val made = shot.thumbnail(o, 96) ?: return null
        if (host.thumbs.size > 80) host.thumbs.clear()
        host.thumbs[key] = made
        return made
    }

    private fun row(id: Int, o: CgiObj?): View {
        val selected = host.selId == id
        val child = o != null && o.parent != 0
        val col = LinearLayout(host).apply {
            orientation = VERTICAL
            background = host.shape(if (selected) CgiTheme.VIOLET_DARK else 0x00000000, 10f)
            setPadding(px(if (child) 14 else 2), px(3), px(2), px(3))
            setOnClickListener { host.select(id) }
        }
        val top = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        if (o?.kind == CgiKind.GROUP) {
            top.addView(
                host.icon(R.drawable.ic_chevron, 14, CgiTheme.TEXT).apply {
                    rotation = if (o.open) 270f else 0f
                    setOnClickListener {
                        host.edit { o.open = !o.open }
                        sync()
                    }
                },
                LayoutParams(px(16), px(16))
            )
        }
        val picture = if (o == null) null else thumb(o)
        val preview = ImageView(host).apply {
            if (picture != null) setImageBitmap(picture)
            else setImageResource(if (o == null) R.drawable.ic_camera else host.kindIcon(o.kind))
            if (picture == null) setColorFilter(CgiTheme.ACCENT) else clearColorFilter()
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = host.shape(0xFF0B0714.toInt(), 6f)
            clipToOutline = true
        }
        top.addView(preview, LayoutParams(px(28), px(28)).apply { marginStart = px(2) })
        val name = host.text(o?.name ?: "دوربین", 12.5f, CgiTheme.TEXT).apply {
            setPadding(px(6), 0, 0, 0)
            if (o != null) setOnLongClickListener {
                host.askName("نام لایه", o.name) { n -> host.edit { o.name = n }; sync() }
                true
            }
        }
        top.addView(name, LayoutParams(0, WRAP_CONTENT, 1f))
        if (o != null) {
            top.addView(host.iconButton(if (o.visible) R.drawable.ic_eye else R.drawable.ic_eye_off, "نمایش", 26) {
                host.edit { o.visible = !o.visible }
                sync()
            }.apply { setPadding(px(4), px(4), px(4), px(4)) }, LayoutParams(px(26), px(26)))
            top.addView(host.iconButton(if (o.locked) R.drawable.ic_lock else R.drawable.ic_unlock, "قفل", 26) {
                host.edit { o.locked = !o.locked }
                sync()
            }.apply { setPadding(px(4), px(4), px(4), px(4)) }, LayoutParams(px(26), px(26)))
        }
        col.addView(top, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        if (selected && o != null) {
            val actions = LinearLayout(host).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            fun action(res: Int, name: String, flip: Boolean = false, run: (View) -> Unit) {
                actions.addView(host.iconButton(res, name, 28) { run(it) }.apply {
                    setPadding(px(5), px(5), px(5), px(5))
                    if (flip) rotation = 180f
                }, LayoutParams(px(28), px(28)))
            }
            action(R.drawable.ic_up, "بالا بردن لایه") {
                host.edit { CgiEdit.reorder(host.scene, o.id, -1) }
                sync()
            }
            action(R.drawable.ic_up, "پایین بردن لایه", flip = true) {
                host.edit { CgiEdit.reorder(host.scene, o.id, 1) }
                sync()
            }
            action(R.drawable.ic_group, "گروه") { groupMenu(it, o) }
            action(R.drawable.ic_copy, "کپی") {
                host.edit {
                    val copy = CgiEdit.duplicate(host.scene, o.id, "کپی")
                    if (copy != null) host.selId = copy.id
                }
                sync()
            }
            action(R.drawable.ic_delete, "حذف") {
                host.edit {
                    CgiEdit.delete(host.scene, o.id)
                    host.selId = -1
                }
                sync()
            }
            col.addView(actions, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            col.addView(toolRow(), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        return LinearLayout(host).apply {
            orientation = VERTICAL
            addView(col, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(3) })
        }
    }

    /** The object tools, under the selected row: they change the selected object or the scene's look. */
    private fun toolRow(): View {
        val row = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        fun tool(res: Int, name: String, on: Boolean, run: () -> Unit) {
            row.addView(
                host.iconButton(res, name, 28) {
                    run()
                    invalidateRows()
                    host.refresh()
                }.apply {
                    setPadding(px(5), px(5), px(5), px(5))
                    setColorFilter(if (on) CgiTheme.ACCENT else CgiTheme.DIM)
                },
                LayoutParams(px(28), px(28))
            )
        }
        val scene = host.scene
        tool(R.drawable.ic_cgi_move, "جابه‌جایی", host.isPanel(CgiPanel.TRANSFORM)) { host.togglePanel(CgiPanel.TRANSFORM) }
        tool(R.drawable.ic_key, "کلیدفریم", host.isPanel(CgiPanel.KEYFRAME)) { host.togglePanel(CgiPanel.KEYFRAME) }
        tool(R.drawable.ic_cgi_onion, "پوسته پیاز", host.onion) { host.toggleOnion() }
        tool(R.drawable.ic_mask_oval, "ماسک", host.isPanel(CgiPanel.MASK) || scene.mask.shape != CgiMaskShape.NONE) { host.togglePanel(CgiPanel.MASK) }
        tool(R.drawable.ic_cgi_blend, "حالت ترکیب", host.isPanel(CgiPanel.BLEND)) { host.togglePanel(CgiPanel.BLEND) }
        tool(R.drawable.ic_cgi_path, "مسیر حرکت", host.motionPath) { host.motionPath = !host.motionPath }
        tool(R.drawable.ic_adjust, "تنظیم رنگ", host.isPanel(CgiPanel.ADJUST) || !scene.adjust.isNeutral) { host.togglePanel(CgiPanel.ADJUST) }
        return HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun groupMenu(anchor: View, o: CgiObj) {
        val s = host.scene
        val menu = PopupMenu(host, anchor)
        val items = ArrayList<() -> Unit>()
        fun add(label: String, run: () -> Unit) {
            menu.menu.add(0, items.size, items.size, label)
            items.add(run)
        }
        val frame = host.frameNo
        add("گروه تازه با این شیء") {
            host.edit { CgiEdit.group(s, o.id, "پوشه ${s.objects.count { it.kind == CgiKind.GROUP } + 1}", frame) }
        }
        if (o.parent != 0) add("جدا کردن از گروه") { host.edit { CgiEdit.ungroup(s, o.id, frame) } }
        for (g in s.objects) {
            if (g.kind != CgiKind.GROUP || g.id == o.id || g.id == o.parent) continue
            add("افزودن به ${g.name}") { host.edit { CgiEdit.putInGroup(s, o.id, g.id, frame) } }
        }
        if (o.kind == CgiKind.GROUP) add("پراکندن گروه") { host.edit { CgiEdit.dissolve(s, o.id, frame) } }
        menu.setOnMenuItemClickListener {
            items[it.itemId]()
            sync()
            true
        }
        menu.show()
    }
}
