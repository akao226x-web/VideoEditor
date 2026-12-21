package com.example.videoeditor

import com.example.videoeditor.TextStyles.Style

/** Sixty more text looks, built from a few families in many colours. */
object MoreStyles {
    private fun c(v: Long) = v.toInt()

    private fun neon(name: String, tube: Long, core: Long) = Style(name, 14, 0.8f, 0.8f) {
        val halo = c(tube) and 0x00FFFFFF
        stroke(s * 0.4f, halo or c(0x55000000), blur = s * 0.55f)
        stroke(s * 0.2f, halo or c(0x99000000), blur = s * 0.25f)
        fill(halo or c(0x22000000))
        stroke(s * 0.08f, c(tube))
        stroke(s * 0.03f, c(core))
    }

    private fun gradient(name: String, top: Long, bottom: Long, edge: Long, font: Int = 6) = Style(name, font, 0.6f, 0.7f) {
        stroke(s * 0.22f, c(0x66000000), dy = s * 0.07f, blur = s * 0.07f)
        stroke(s * 0.18f, c(edge))
        stroke(s * 0.1f, c(0xFFFFFFFF))
        fillWith(linear(90f, 0f to c(top), 1f to c(bottom)))
        clipped { stroke(s * 0.04f, c(0x77FFFFFF), dy = -s * 0.025f) }
    }

    private fun extrude(name: String, front: Long, side: Long, font: Int = 6) = Style(name, font, 0.6f, 0.7f) {
        val depth = 12
        fill(c(0x55000000), dx = s * 0.17f + s * 0.03f, dy = s * 0.2f + s * 0.03f, blur = s * 0.06f)
        for (i in depth downTo 1) {
            val t = i / depth.toFloat()
            val shade = c(side)
            stroke(s * 0.07f, shade, dx = s * 0.014f * i, dy = s * 0.016f * i)
            fill(shade, dx = s * 0.014f * i, dy = s * 0.016f * i)
            if (t < 0.01f) break
        }
        stroke(s * 0.1f, c(0xFFFFFFFF))
        fill(c(front))
        clipped { stroke(s * 0.04f, c(0x66FFFFFF), dx = -s * 0.01f, dy = -s * 0.02f) }
    }

    private fun sticker(name: String, fillC: Long, textC: Long, edge: Long, font: Int = 6) = Style(name, font, 1.0f, 0.8f) {
        val r = around(s * 0.45f, s * 0.2f)
        box(r, s * 0.32f, c(0x66000000), dx = s * 0.06f, dy = s * 0.08f, blur = s * 0.05f)
        box(r, s * 0.3f, c(fillC))
        boxStroke(r, s * 0.3f, s * 0.06f, c(edge))
        fill(c(textC))
    }

    private fun hollow(name: String, line: Long, glow: Long, font: Int = 6) = Style(name, font, 0.7f, 0.8f) {
        stroke(s * 0.2f, (c(glow) and 0x00FFFFFF) or c(0x77000000), blur = s * 0.3f)
        stroke(s * 0.065f, c(line))
    }

    private fun glitch(name: String, ca: Long, cb: Long, cm: Long, font: Int = 11) = Style(name, font, 0.7f, 0.7f) {
        fill(c(ca), dx = -s * 0.06f)
        fill(c(cb), dx = s * 0.06f)
        fill(c(cm))
        for (i in 0 until 4) {
            val y = b.top + rnd.nextFloat() * h
            line(b.left, y, b.right, y, s * 0.03f, c(0x88FFFFFF))
        }
    }

    private fun long(name: String, mainC: Long, shade: Long, font: Int = 6) = Style(name, font, 0.8f, 0.8f) {
        for (i in 28 downTo 1) {
            stroke(s * 0.06f, c(shade), dx = i * s * 0.011f, dy = i * s * 0.011f)
            fill(c(shade), dx = i * s * 0.011f, dy = i * s * 0.011f)
        }
        stroke(s * 0.1f, c(0xFF000000))
        fill(c(mainC))
    }

    private fun soft(name: String, mainC: Long, halo: Long, font: Int = 1) = Style(name, font, 0.8f, 0.8f) {
        stroke(s * 0.38f, (c(halo) and 0x00FFFFFF) or c(0x66000000), blur = s * 0.5f)
        fill(c(mainC))
    }

    val all: List<Style> = listOf(
        // neon, 10 colours
        neon("نئون صورتی تند", 0xFFFF2D95, 0xFFFFE0F0), neon("نئون یاقوتی", 0xFFFF3D71, 0xFFFFE3EA),
        neon("نئون آسمانی", 0xFF4FC3F7, 0xFFE1F5FE), neon("نئون لیمویی", 0xFFC6FF00, 0xFFF9FFE0),
        neon("نئون نعنایی", 0xFF64FFDA, 0xFFE0FFF6), neon("نئون ارغوانی", 0xFFD500F9, 0xFFF8E0FF),
        neon("نئون طلایی", 0xFFFFD740, 0xFFFFF8E1), neon("نئون سفید", 0xFFE0E0E0, 0xFFFFFFFF),
        neon("نئون هلویی", 0xFFFF8A65, 0xFFFFF0EA), neon("نئون نیلی", 0xFF536DFE, 0xFFE8EAFF),
        // gradient, 10
        gradient("غروب گرم", 0xFFFFE066, 0xFFFF5F6D, 0xFF4A1020), gradient("اقیانوس", 0xFF7DF9FF, 0xFF1565C0, 0xFF08224A),
        gradient("جنگل", 0xFFC6FF8F, 0xFF1B8E3E, 0xFF0A3318), gradient("کاندی", 0xFFFF9EE5, 0xFF8E5CFF, 0xFF2D1560),
        gradient("آتشین", 0xFFFFF176, 0xFFE53935, 0xFF3E0A0A), gradient("یخی", 0xFFFFFFFF, 0xFF4FC3F7, 0xFF0B3C5D),
        gradient("بنفش شب", 0xFFE1BEE7, 0xFF4A148C, 0xFF14052B), gradient("نقره‌ای", 0xFFFFFFFF, 0xFF90A4AE, 0xFF263238),
        gradient("مسی", 0xFFFFCC80, 0xFFBF5B17, 0xFF3A1A05), gradient("رز گلد", 0xFFFFE0E6, 0xFFE57393, 0xFF4A1426),
        // 3D, 10
        extrude("سه‌بعدی آبی", 0xFF4FC3F7, 0xFF0D47A1), extrude("سه‌بعدی صورتی", 0xFFFF80AB, 0xFFAD1457),
        extrude("سه‌بعدی سبز", 0xFFB9F6CA, 0xFF1B5E20), extrude("سه‌بعدی زرد", 0xFFFFF176, 0xFFF57F17),
        extrude("سه‌بعدی سفید", 0xFFFFFFFF, 0xFF455A64), extrude("سه‌بعدی بنفش", 0xFFD1B3FF, 0xFF4527A0),
        extrude("سه‌بعدی نارنجی", 0xFFFFCC80, 0xFFE65100), extrude("سه‌بعدی سیاه", 0xFF37474F, 0xFF000000),
        extrude("سه‌بعدی قرمز", 0xFFFF8A80, 0xFFB71C1C), extrude("سه‌بعدی فیروزه‌ای", 0xFF84FFFF, 0xFF006064),
        // stickers, 8
        sticker("برچسب زرد", 0xFFFFD600, 0xFF111111, 0xFFFFFFFF), sticker("برچسب صورتی", 0xFFFF4081, 0xFFFFFFFF, 0xFFFFFFFF),
        sticker("برچسب آبی", 0xFF2979FF, 0xFFFFFFFF, 0xFFFFFFFF), sticker("برچسب مشکی", 0xFF111111, 0xFFFFEB3B, 0xFFFFFFFF),
        sticker("برچسب سبز", 0xFF00C853, 0xFFFFFFFF, 0xFF004D1F), sticker("برچسب سفید", 0xFFFFFFFF, 0xFF111111, 0xFF111111),
        sticker("برچسب بنفش", 0xFF7C4DFF, 0xFFFFFFFF, 0xFFFFFFFF), sticker("برچسب قرمز", 0xFFE53935, 0xFFFFFFFF, 0xFFFFFFFF),
        // hollow, 6
        hollow("خطی سفید", 0xFFFFFFFF, 0xFFFFFFFF), hollow("خطی صورتی", 0xFFFF6EC7, 0xFFFF2D95),
        hollow("خطی آبی", 0xFF40C4FF, 0xFF0091EA), hollow("خطی طلایی", 0xFFFFD740, 0xFFFFA000),
        hollow("خطی سبز", 0xFF69F0AE, 0xFF00C853), hollow("خطی بنفش", 0xFFB388FF, 0xFF651FFF),
        // glitch, 6
        glitch("گلیچ آبی و قرمز", 0xFFFF1744, 0xFF00E5FF, 0xFFFFFFFF), glitch("گلیچ سبز و بنفش", 0xFF00E676, 0xFFD500F9, 0xFFFFFFFF),
        glitch("گلیچ زرد و آبی", 0xFFFFEA00, 0xFF2979FF, 0xFFFFFFFF), glitch("گلیچ صورتی و فیروزه‌ای", 0xFFFF4081, 0xFF1DE9B6, 0xFFFFFFFF),
        glitch("گلیچ نارنجی و نیلی", 0xFFFF9100, 0xFF3D5AFE, 0xFFFFFFFF), glitch("گلیچ ساده", 0xFFFF1744, 0xFF2979FF, 0xFFEEEEEE),
        // long shadow, 6
        long("سایه بلند قرمز", 0xFFFFFFFF, 0xFFD32F2F), long("سایه بلند آبی", 0xFFFFFFFF, 0xFF1976D2),
        long("سایه بلند زرد", 0xFF212121, 0xFFFFC107), long("سایه بلند سبز", 0xFFFFFFFF, 0xFF2E7D32),
        long("سایه بلند بنفش", 0xFFFFFFFF, 0xFF6A1B9A), long("سایه بلند سیاه", 0xFFFFEB3B, 0xFF212121),
        // soft glow, 4
        soft("درخشش نرم سفید", 0xFFFFFFFF, 0xFFFFFFFF), soft("درخشش نرم صورتی", 0xFFFFE4F1, 0xFFFF4FA8),
        soft("درخشش نرم آبی", 0xFFE3F6FF, 0xFF29B6F6), soft("درخشش نرم طلایی", 0xFFFFF6D5, 0xFFFFB300)
    )
}
