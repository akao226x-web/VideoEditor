package com.example.videoeditor

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import kotlin.math.PI

/** Fills the card of the open tool with its controls. Every change is one undo step. */
internal fun CgiActivity.panelContent(p: CgiPanel, body: LinearLayout) {
    val s = scene
    // Transform and keys act on the whole item or folder; the other panels act on the piece that was touched
    val o = if (p == CgiPanel.TRANSFORM || p == CgiPanel.KEYFRAME) selected() else edited()
    fun add(v: View) = body.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    fun gap(v: View) = body.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

    /** A slider that edits the scene: the first move of a drag is one undo step. */
    fun live(label: String, min: Float, max: Float, value: Float, onChange: (Float) -> Unit) {
        add(slider(label, min, max, value, onStart = { beginGesture() }) { v ->
            gestureChange()
            onChange(v)
            refresh()
        })
    }

    /** A slider that edits the scene, as a view to place in a row. */
    fun liveView(label: String, min: Float, max: Float, value: Float, onChange: (Float) -> Unit): View =
        slider(label, min, max, value, onStart = { beginGesture() }) { v ->
            gestureChange()
            onChange(v)
            refresh()
        }

    /** Two controls side by side. */
    fun pair(a: View, b: View) = add(LinearLayout(this@panelContent).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
    })

    /** A change made at once: one undo step, then the panel is built again. */
    fun once(change: () -> Unit) = edit {
        change()
        renderPanel()
    }

    // Object-edit panels can add a new object too, without going back to the add menu
    if (p == CgiPanel.TRANSFORM || p == CgiPanel.SCULPT || p == CgiPanel.PAINT || p == CgiPanel.MATERIAL) {
        val anchor = arrayOfNulls<View>(1)
        val add = iconButton(R.drawable.ic_add, "افزودن جسم", 36) { anchor[0]?.let { showAddMenu(it) } }
        anchor[0] = add
        gap(add)
    }

    when (p) {
        CgiPanel.ENVIRONMENT -> {
            // A brush: touch the scene to add what is chosen here; each stroke is one folder, and clay is one mass
            gap(sectionHead(R.drawable.ic_globe, "نوع"))
            val modes = listOf(
                kindIcon(CgiKind.SMOKE) to "مه",
                kindIcon(CgiKind.LIGHT) to "نور",
                kindIcon(CgiKind.GRASS) to "علف",
                R.drawable.ic_cgi_cube to "خمیر",
                R.drawable.ic_cgi_water to "آب"
            )
            add(actionRow(*modes.mapIndexed { i, (res, name) ->
                iconButton(res, name, 44) { envMode = i; renderPanel() }.apply {
                    background = shape(if (i == envMode) CgiTheme.VIOLET_DARK else CgiTheme.SURFACE, 10f, CgiTheme.LINE)
                }
            }.toTypedArray()))
            gap(sectionHead(R.drawable.ic_speed, "اندازه"))
            live("اندازه", 0.05f, 1.5f, envSize) { v -> envSize = v }
        }
        CgiPanel.TRANSFORM -> {
            if (o == null) return
            if (scene.lockedDeep(o)) {
                add(icon(R.drawable.ic_lock, 28))
                return
            }
            val f = frameNo
            val cur = o.pose(f)
            val names = listOf("X", "Y", "Z")
            val kinds = listOf(
                Triple(R.drawable.ic_cgi_move, "جابه‌جایی", -6f to 6f),
                Triple(R.drawable.ic_rotate, "چرخش", -180f to 180f),
                Triple(R.drawable.ic_cgi_scale, "مقیاس", 0.05f to 5f)
            )
            for ((kind, group) in kinds.withIndex()) {
                val (res, groupName, range) = group
                gap(sectionHead(res, groupName))
                for (axis in 0..2) {
                    val value = when (kind) {
                        0 -> cur.pos.at(axis)
                        1 -> cur.rot.at(axis)
                        else -> cur.scl.at(axis)
                    }
                    live(names[axis], range.first, range.second, value) { v ->
                        val now = o.pose(f)
                        val next = when (kind) {
                            0 -> now.copy(pos = now.pos.setAt(axis, v))
                            1 -> now.copy(rot = now.rot.setAt(axis, v))
                            else -> now.copy(scl = now.scl.setAt(axis, v))
                        }
                        CgiEdit.setPose(o, f, next)
                    }
                }
            }
            gap(sectionHead(R.drawable.ic_eye, "شفافیت"))
            live("میزان", 0f, 1f, o.opacity) { v -> o.opacity = v }
        }

        CgiPanel.KEYFRAME -> {
            val keys = selectedKeys()
            if (o == null && selId != -2) return
            add(sectionHead(R.drawable.ic_key, "کلیدهای این شیء"))
            val row = LinearLayout(this@panelContent)
            row.orientation = LinearLayout.HORIZONTAL
            for (k in keys) {
                row.addView(
                    text("${k.frame}", 12f, if (k.frame == frameNo) CgiTheme.TEXT else CgiTheme.ACCENT).apply {
                        gravity = Gravity.CENTER
                        background = shape(if (k.frame == frameNo) CgiTheme.VIOLET_DARK else CgiTheme.SURFACE, 8f)
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                        setOnClickListener { seek(k.frame); renderPanel() }
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) }
                )
            }
            val scroll = android.widget.HorizontalScrollView(this@panelContent).apply { addView(row) }
            gap(scroll)
            if (keys.isEmpty()) {
                add(text("هنوز کلیدی نیست", 11.5f, CgiTheme.DIM))
            }
            val here = keys.firstOrNull { it.frame == frameNo }
            // Always shown: the ease of the key here, or of the last key before this frame
            val easeKey = here ?: keys.lastOrNull { it.frame < frameNo }
            run {
                val eases = listOf(CgiEase.SMOOTH, CgiEase.LINEAR, CgiEase.HOLD, CgiEase.IN, CgiEase.OUT)
                gap(sectionHead(R.drawable.ic_cgi_path, "نوع حرکت"))
                gap(segmented(listOf("نرم", "خطی", "ثابت", "ورودی", "خروجی"), eases.indexOf(easeKey?.ease ?: CgiEase.SMOOTH)) { i ->
                    val at = easeKey?.frame ?: return@segmented
                    once {
                        if (selId == -2) scene.camKeys = CgiEdit.setEase(scene.camKeys, at, eases[i])
                        else selected()?.let { it.keys = CgiEdit.setEase(it.keys, at, eases[i]) }
                    }
                })
            }
            gap(actionRow(
                iconButton(R.drawable.ic_key, "کلید این فریم", 44) { toggleKey() },
                iconButton(R.drawable.ic_copy, "کپی کلید", 44) {
                    // Copies the pose at this frame, and the ease of its key if it has one
                    keyClip = if (selId == -2) (freeView ?: scene.camPose(frameNo.toFloat())) else selected()?.pose(frameNo)
                    keyClipEase = here?.ease ?: keyClipEase
                },
                iconButton(R.drawable.ic_key_add, "چسباندن کلید", 44) {
                    val clip = keyClip ?: return@iconButton
                    once {
                        if (selId == -2) {
                            scene.camKeys = CgiEdit.setEase(CgiEdit.addKey(scene.camKeys, scene.camBase, frameNo, clip), frameNo, keyClipEase)
                        } else selected()?.let { o ->
                            if (!scene.lockedDeep(o)) o.keys = CgiEdit.setEase(CgiEdit.addKey(o.keys, o.base, frameNo, clip), frameNo, keyClipEase)
                        }
                    }
                }
            ))
        }

        CgiPanel.ONION -> {
            live("فاصله فریم", 1f, 20f, onionStep.toFloat()) { v ->
                onionStep = v.toInt().coerceIn(1, 20)
                viewport.invalidate()
            }
            gap(segmented(listOf("روشن", "خاموش"), if (onion) 0 else 1) { i ->
                onion = i == 0
                refresh()
                renderPanel()
            })
        }

        CgiPanel.MASK -> {
            val shapes = CgiMaskShape.values().toList()
            gap(segmented(listOf("بدون", "بیضی", "مستطیل", "سینما"), shapes.indexOf(scene.mask.shape)) { i ->
                once { scene.mask = scene.mask.copy(shape = shapes[i]) }
            })
            live("اندازه", 0.3f, 1f, scene.mask.size) { v -> scene.mask = scene.mask.copy(size = v) }
            live("نرمی لبه", 0f, 1f, scene.mask.feather) { v -> scene.mask = scene.mask.copy(feather = v) }
        }

        CgiPanel.BLEND -> {
            if (o == null) return
            val modes = CgiBlend.values().toList()
            gap(segmented(listOf("عادی", "افزودنی", "صفحه", "ضرب", "هم‌پوشانی"), modes.indexOf(o.blend)) { i ->
                once { o.blend = modes[i] }
            })
        }

        CgiPanel.CAMERA -> {
            gap(sectionHead(R.drawable.ic_camera, "حالت"))
            gap(segmented(listOf("دوربین", "نمای آزاد"), if (freeView == null) 0 else 1) { i ->
                freeView = if (i == 0) null else scene.camPose(frameNo.toFloat())
                refresh()
            })
            gap(sectionHead(R.drawable.ic_cgi_view_persp, "عدسی"))
            live("زاویه دید", 15f, 110f, scene.fov) { v -> scene.fov = v }
            gap(sectionHead(R.drawable.ic_cgi_view_top, "نماها"))
            val presets = listOf(
                Triple(R.drawable.ic_cgi_view_persp, "پرسپکتیو", 0.6f to 0.45f),
                Triple(R.drawable.ic_cgi_view_top, "نمای بالا", 0f to 1.45f),
                Triple(R.drawable.ic_cgi_view_front, "نمای جلو", 0f to 0f),
                Triple(R.drawable.ic_cgi_view_side, "نمای کنار", 1.5708f to 0f)
            )
            val row = LinearLayout(this@panelContent)
            for ((res, name, angle) in presets) {
                row.addView(
                    iconButton(res, name, 40) {
                        once {
                            freeView = null
                            val base = scene.camPose(frameNo.toFloat())
                            CgiEdit.setCamPose(scene, frameNo, base.copy(pos = CgiVec(angle.first, angle.second, base.pos.z)))
                        }
                    },
                    LinearLayout.LayoutParams(dp(44), dp(44))
                )
            }
            gap(row)
        }

        CgiPanel.EFFECTS -> {
            val w = scene.world
            // The sky and weather for the whole picture come first
            gap(sectionHead(R.drawable.ic_globe, "آسمان و هوا"))
            add(dropdown(listOf("شب", "غروب", "روز", "ابری"), 2, "آسمان: ") { i ->
                once {
                    val p = skyMoods[i]
                    scene.world = scene.world.copy(skyTop = p.skyTop, skyBottom = p.skyBottom, fogColor = p.fogColor, stars = p.stars)
                }
            })
            // One choice sets the sky, fog, rain and snow together; the sliders below still fine-tune them
            add(dropdown(listOf("آفتابی", "ابری", "بارانی", "برفی", "مه‌آلود"), 0, "هوا: ") { i ->
                once {
                    val p = weathers[i]
                    scene.world = scene.world.copy(
                        skyTop = p.skyTop, skyBottom = p.skyBottom, fogColor = p.fogColor, stars = p.stars,
                        fog = p.fog, rain = p.rain, snow = p.snow
                    )
                }
            })
            // Effects of the touched item only: gravity, and how much the wind moves it
            if (o != null && o.kind.hasMesh && o.kind != CgiKind.PLANE && o.kind != CgiKind.WATER) {
                gap(sectionHead(R.drawable.ic_cgi_gravity, "این جسم"))
                add(actionRow(iconButton(R.drawable.ic_cgi_gravity, "جاذبه", 44) {
                    once {
                        o.gravity = !o.gravity
                        if (o.gravity) o.dropFrame = frameNo
                    }
                }.apply {
                    background = shape(if (o.gravity) CgiTheme.VIOLET_DARK else CgiTheme.SURFACE, 10f, CgiTheme.LINE)
                }))
                live("باد روی این جسم", 0f, 1f, o.windAmount) { v -> o.windAmount = v }
            }
            // Fog, wind and particles are shown two to a row, to keep the panel short
            gap(sectionHead(R.drawable.ic_cgi_smoke, "مه و درخشش"))
            add(colorBlock(w.fogColor) { c -> once { scene.world = scene.world.copy(fogColor = c) } })
            pair(
                liveView("مه", 0f, 1f, w.fog) { v -> scene.world = scene.world.copy(fog = v) },
                liveView("درخشش", 0f, 1f, w.glow) { v -> scene.world = scene.world.copy(glow = v) }
            )
            gap(sectionHead(R.drawable.ic_speed, "باد"))
            pair(
                liveView("باد", 0f, 1f, w.wind) { v -> scene.world = scene.world.copy(wind = v) },
                liveView("جهت باد", 0f, 6.2832f, w.windAngle) { v -> scene.world = scene.world.copy(windAngle = v) }
            )
            gap(sectionHead(R.drawable.ic_sticker, "ذرات"))
            pair(
                liveView("گلبرگ", 0f, 1f, w.petals) { v -> scene.world = scene.world.copy(petals = v) },
                liveView("برف", 0f, 1f, w.snow) { v -> scene.world = scene.world.copy(snow = v) }
            )
            pair(
                liveView("باران", 0f, 1f, w.rain) { v -> scene.world = scene.world.copy(rain = v) },
                liveView("برگ", 0f, 1f, w.leaves) { v -> scene.world = scene.world.copy(leaves = v) }
            )
            pair(
                liveView("ستاره", 0f, 1f, w.stars) { v -> scene.world = scene.world.copy(stars = v) },
                liveView("گوشه‌تاری", 0f, 1f, w.vignette) { v -> scene.world = scene.world.copy(vignette = v) }
            )
            gap(segmented(listOf("سایه روشن", "سایه خاموش"), if (scene.shadows) 0 else 1) { i ->
                once { scene.shadows = i == 0 }
            })
        }

        CgiPanel.ADJUST -> {
            val a = scene.adjust
            add(sectionHead(R.drawable.ic_palette, "رنگ"))
            live("روشنایی", -1f, 1f, a.brightness) { v -> scene.adjust = scene.adjust.copy(brightness = v) }
            live("کنتراست", -1f, 1f, a.contrast) { v -> scene.adjust = scene.adjust.copy(contrast = v) }
            live("اشباع", -1f, 1f, a.saturation) { v -> scene.adjust = scene.adjust.copy(saturation = v) }
            live("گرمی", -1f, 1f, a.warmth) { v -> scene.adjust = scene.adjust.copy(warmth = v) }
            gap(iconButton(R.drawable.ic_reset, "بازنشانی رنگ", 36) { once { scene.adjust = CgiAdjust() } })
        }

        CgiPanel.SCULPT -> {
            val modes = CgiSculpt.values().toList()
            // Icons only, as every tool: the words are the long-press name
            val names = listOf("کشیدن", "فشردن", "صاف", "جابه‌جا", "نقطه‌زن فشردن", "نقطه‌زن کشیدن")
            val icons = listOf(
                R.drawable.ic_cgi_pull, R.drawable.ic_cgi_push, R.drawable.ic_cgi_smooth,
                R.drawable.ic_cgi_move, R.drawable.ic_cgi_poke_in, R.drawable.ic_cgi_poke_out
            )
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun markMode(index: Int) {
                for (k in 0 until row.childCount) (row.getChildAt(k) as CgiToolButton).mark(k == index)
            }
            modes.forEachIndexed { i, mode ->
                row.addView(
                    CgiToolButton(this, icons[i], names[i], false, 40, 40) {
                        brushMode = mode
                        markMode(i)
                    },
                    LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(4) }
                )
            }
            markMode(modes.indexOf(brushMode))
            add(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
            live("اندازه قلم", 0.1f, 1f, brushSize) { v -> brushSize = v }
            live("قدرت", 0.05f, 1f, brushStrength) { v -> brushStrength = v }
            if (o != null && o.kind.editable) {
                gap(iconButton(R.drawable.ic_reset, "بازنشانی شکل", 36) {
                    once {
                        val n = CgiGeom.editMesh(o).vertexCount
                        o.edits = CgiEdits(FloatArray(n * 3), o.edits?.paint)
                    }
                })
            }
        }

        CgiPanel.PAINT -> {
            add(sectionHead(R.drawable.ic_palette, "رنگ"))
            add(colorBlock(paintColor) { c -> paintColor = c })
            live("اندازه قلم", 0.1f, 1f, brushSize) { v -> brushSize = v }
            live("قدرت", 0.05f, 1f, brushStrength) { v -> brushStrength = v }
            // Cuts the painted part out as its own object, so it can be moved and kept apart
            if (o != null && o.custom == null && o.kind.editable) {
                gap(iconButton(R.drawable.ic_cut, "جدا کردن نقاشی به جسم جدا", 44) {
                    if (scene.lockedDeep(o)) {
                        lockedNotice()
                        return@iconButton
                    }
                    var made: CgiObj? = null
                    edit { made = CgiEdit.paintedPiece(scene, o, frameNo)?.also { scene.objects.add(it) } }
                    made?.let { select(it.id) }
                })
            }
            if (o != null && o.kind.editable) {
                gap(iconButton(R.drawable.ic_reset, "پاک کردن رنگ", 36) {
                    once { o.edits = CgiEdits(o.edits?.offsets, null) }
                })
            }
            // Copies scattered over the selected object's surface: grass or fur, bushes, trees or rocks
            if (o != null && o.kind.hasMesh && !scene.lockedDeep(o)) {
                gap(sectionHead(R.drawable.ic_multi, "پراکندن"))
                gap(segmented(scatterKinds.map { it.second }, scatterKind) { i -> scatterKind = i; renderPanel() })
                live("تعداد", 10f, CgiScatter.MAX_COUNT.toFloat(), scatterCount.toFloat()) { v -> scatterCount = v.toInt() }
                live("اندازه", 0.05f, 1.5f, scatterSize) { v -> scatterSize = v }
                gap(actionRow(iconButton(R.drawable.ic_add, "پراکندن روی سطح", 44) { scatterOn(o) }))
            }
        }

        CgiPanel.MATERIAL -> {
            if (o == null || !(o.kind.hasMesh || o.kind == CgiKind.LIGHT)) return
            add(sectionHead(R.drawable.ic_palette, "رنگ"))
            // Paint with the brush, starting from this colour
            add(actionRow(iconButton(R.drawable.ic_cgi_paint, "رنگ با قلم", 40) {
                paintColor = o.material.color
                pickTool(CgiTool.PAINT)
            }))
            add(colorBlock(o.material.color) { c ->
                once {
                    o.material = o.material.copy(color = c)
                    // The whole item takes the colour, so painted and multi-coloured parts change too
                    if (o.kind.hasMesh) {
                        val n = CgiGeom.editMesh(o).vertexCount
                        o.edits = CgiEdits(o.edits?.offsets, IntArray(n) { c })
                    }
                }
            })
            val m = o.material
            if (o.kind == CgiKind.LIGHT) {
                live("شدت", 0f, 4f, m.emit) { v -> o.material = o.material.copy(emit = v) }
                return
            }
            add(sectionHead(R.drawable.ic_cgi_material, "سطح"))
            val row = LinearLayout(this@panelContent)
            row.addView(iconButton(R.drawable.ic_import, "تکسچر از گالری", 36) { chooseTexture() })
            row.addView(iconButton(R.drawable.ic_reset, "پاک کردن رنگ و تکسچر", 36) {
                once {
                    o.edits = CgiEdits(o.edits?.offsets, null)
                    o.texture = null
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            gap(row)
            live("فلزی", 0f, 1f, m.metallic) { v -> o.material = o.material.copy(metallic = v) }
            live("براقی", 0f, 1f, m.gloss) { v -> o.material = o.material.copy(gloss = v) }
            live("تابش", 0f, 1f, m.glow) { v -> o.material = o.material.copy(glow = v) }
            live("نور از خودش", 0f, 3f, m.emit) { v -> o.material = o.material.copy(emit = v) }
        }

        CgiPanel.LIGHT -> {
            add(sectionHead(R.drawable.ic_cgi_sun, "خورشید"))
            add(colorBlock(s.sunColor, listOf(0xFFFFFFFF.toInt(), 0xFFE7DAFF.toInt(), 0xFFFFD6A0.toInt(), 0xFFFF9BC2.toInt(), 0xFFA9C4FF.toInt())) { c ->
                once { scene.sunColor = c }
            })
            live("قدرت", 0f, 2f, s.sunPower) { v -> scene.sunPower = v }
            add(sectionHead(R.drawable.ic_globe, "محیط"))
            live("نور محیط", 0f, 1f, s.ambient) { v -> scene.ambient = v }
            gap(segmented(listOf("سایه روشن", "سایه خاموش"), if (scene.shadows) 0 else 1) { i ->
                once { scene.shadows = i == 0 }
            })
            if (s.sun() == null) gap(iconButton(R.drawable.ic_add, "افزودن خورشید", 36) { addObject(CgiKind.SUN) })
        }

        CgiPanel.AUDIO -> {
            val a = s.audio
            if (a == null) {
                gap(iconButton(R.drawable.ic_import, "انتخاب صدا", 44) { chooseAudio() })
                return
            }
            add(text(a.title, 12.5f, CgiTheme.TEXT))
            live("بلندی", 0f, 1.5f, a.volume) { v -> scene.audio = scene.audio?.copy(volume = v) }
            live("شروع (ms)", 0f, 10000f, a.offsetMs.toFloat()) { v ->
                scene.audio = scene.audio?.copy(offsetMs = v.toLong())
            }
            val row = LinearLayout(this@panelContent)
            row.addView(iconButton(if (a.muted) R.drawable.ic_eye_off else R.drawable.ic_volume, "بی‌صدا", 36) {
                once { scene.audio = scene.audio?.copy(muted = !a.muted) }
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
            row.addView(iconButton(R.drawable.ic_import, "صدای دیگر", 36) { chooseAudio() }, LinearLayout.LayoutParams(dp(42), dp(42)))
            row.addView(iconButton(R.drawable.ic_delete, "حذف صدا", 36) {
                once { scene.audio = null }
                loadAudio()
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
            gap(row)
        }
    }
}

/**
 * A colour row: a "+" that opens the picker for any colour, a swatch of the current colour, then the
 * palette with the colours the user made before. Each pick re-renders the panel so the choice shows.
 */
internal fun CgiActivity.colorBlock(current: Int, palette: List<Int> = CgiTheme.SWATCHES, onPick: (Int) -> Unit): View {
    val applyPick: (Int) -> Unit = { c -> onPick(c); renderPanel() }
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    head.addView(iconButton(R.drawable.ic_add, "رنگ دلخواه", 30) { pickColor(current) { c -> applyPick(c) } })
    head.addView(
        View(this).apply { background = shape(current, 8f, CgiTheme.LINE) },
        LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(8) }
    )
    col.addView(head)
    val all = (CgiRecent.list(this) + palette).distinct()
    col.addView(
        swatches(all, current, applyPick),
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
    )
    return col
}

/** Sky moods: the colours of the sky and the fog, and how many stars show. */
private val skyMoods = listOf(
    CgiWorld(skyTop = 0xFF07050F.toInt(), skyBottom = 0xFF1C1440.toInt(), fogColor = 0xFF2A2250.toInt(), stars = 0.8f),
    CgiWorld(skyTop = 0xFF2B1B4A.toInt(), skyBottom = 0xFFFF9A6B.toInt(), fogColor = 0xFFB5708A.toInt(), stars = 0f),
    CgiWorld(skyTop = 0xFF5AA8FF.toInt(), skyBottom = 0xFFD8F0FF.toInt(), fogColor = 0xFFBFDFF5.toInt(), stars = 0f),
    CgiWorld(skyTop = 0xFF8A8F9C.toInt(), skyBottom = 0xFFC9CDD6.toInt(), fogColor = 0xFFA9AEB8.toInt(), stars = 0f)
)

/** Weather presets: the sky and how much fog, rain or snow falls. Wind is kept as it is. */
private val weathers = listOf(
    CgiWorld(skyTop = 0xFF5AA8FF.toInt(), skyBottom = 0xFFD8F0FF.toInt(), fogColor = 0xFFBFDFF5.toInt(), fog = 0f, rain = 0f, snow = 0f),
    CgiWorld(skyTop = 0xFF8A8F9C.toInt(), skyBottom = 0xFFC9CDD6.toInt(), fogColor = 0xFFA9AEB8.toInt(), fog = 0.15f, rain = 0f, snow = 0f),
    CgiWorld(skyTop = 0xFF4A4F5C.toInt(), skyBottom = 0xFF7D838F.toInt(), fogColor = 0xFF6A707C.toInt(), fog = 0.3f, rain = 0.8f, snow = 0f),
    CgiWorld(skyTop = 0xFFB8C4D4.toInt(), skyBottom = 0xFFEEF3F8.toInt(), fogColor = 0xFFDDE4EE.toInt(), fog = 0.25f, rain = 0f, snow = 0.8f),
    CgiWorld(skyTop = 0xFFA9AEB8.toInt(), skyBottom = 0xFFC9CDD6.toInt(), fogColor = 0xFFBDC2CC.toInt(), fog = 0.9f, rain = 0f, snow = 0f)
)

/** Surface presets: a colour, how metallic and how glossy it looks. Glass stays solid; it is shiny, not see-through. */

/** A heading inside a panel: the group's own icon and name. */
internal fun CgiActivity.sectionHead(res: Int, name: String): View = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    addView(icon(res, 16, CgiTheme.DIM), LinearLayout.LayoutParams(dp(16), dp(16)))
    addView(text(name, 11.5f, CgiTheme.DIM).apply { setPadding(dp(6), 0, 0, 0) })
}

/** Icon-only buttons in one row. Each button's name shows as its long-press label. */
internal fun CgiActivity.actionRow(vararg buttons: View): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    buttons.forEachIndexed { i, b ->
        addView(b, LinearLayout.LayoutParams(dp(44), dp(44)).apply { if (i > 0) marginStart = dp(8) })
    }
}

/** The kinds the scatter section offers, with their names as shown on the chips. */
internal val scatterKinds = listOf(
    CgiKind.GRASS to "علف",
    CgiKind.BUSH to "بوته",
    CgiKind.PINE to "درخت",
    CgiKind.PEBBLE to "سنگ"
)

/** Makes the scatter copies on the selected object's surface, as new objects, and keeps the source selected. */
internal fun CgiActivity.scatterOn(src: CgiObj) {
    if (scene.lockedDeep(src)) {
        lockedNotice()
        return
    }
    val (kind, name) = scatterKinds[scatterKind]
    snapshot()
    val made = CgiScatter.scatter(
        scene, src, kind, CgiEdit.defaultMaterial(kind), name,
        scatterSize, scatterCount, frameNo.toFloat(), kotlin.random.Random(System.nanoTime())
    )
    if (made.isNotEmpty()) {
        dirty = true
        refresh()
    }
    renderPanel()
}
