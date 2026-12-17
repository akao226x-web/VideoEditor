package com.example.videoeditor

/** A ready-made look for a text: colours, font, border, shadow, glow, background and the way it comes and goes. */
class TextTemplate(val category: String, val name: String, val make: (TextLayer) -> TextLayer)

object TextTemplates {
    private fun clean(t: TextLayer) = t.copy(
        background = 0, stroke = 0, glow = false, shadow = 0, shadowBlur = 0.3f, shadowX = 0.05f, shadowY = 0.08f,
        strokeWidth = 0.14f, bgPadding = 0.3f, bgRadius = 0.3f, animIn = 0, animOut = 0, inMs = 500, outMs = 500,
        motion = 0, motionPower = 0.5f, motionSpeed = 0.5f
    )

    private fun tpl(category: String, name: String, f: (TextLayer) -> TextLayer) =
        TextTemplate(category, name) { f(clean(it)) }

    private val white = -1
    private val black = 0xFF000000.toInt()

    val all: List<TextTemplate> = listOf(
        tpl("سینمایی", "فیلم") { it.copy(color = white, font = 3, shadow = 0xCC000000.toInt(), shadowBlur = 0.5f, shadowX = 0.02f, shadowY = 0.06f, animIn = 1, inMs = 1000, animOut = 1, outMs = 800) },
        tpl("سینمایی", "تیتر طلایی") { it.copy(color = 0xFFFFD54F.toInt(), font = 1, stroke = 0xFF5D3A00.toInt(), strokeWidth = 0.16f, shadow = 0xAA000000.toInt(), shadowBlur = 0.4f, animIn = 6, inMs = 900, animOut = 1) },
        tpl("سینمایی", "تریلر") { it.copy(color = white, font = 10, shadow = black, shadowBlur = 0.6f, shadowX = 0f, shadowY = 0.05f, animIn = 6, inMs = 1400, inPower = 0.7f, animOut = 1, outMs = 900) },
        tpl("سینمایی", "نقره‌ای") { it.copy(color = 0xFFE0E0E0.toInt(), font = 7, stroke = 0xFF424242.toInt(), strokeWidth = 0.12f, glow = true, animIn = 1, inMs = 900) },
        tpl("نئون", "نئون بنفش") { it.copy(color = 0xFFB388FF.toInt(), glow = true, font = 13, animIn = 1, motion = 13) },
        tpl("نئون", "نئون قرمز") { it.copy(color = 0xFFFF4D5E.toInt(), glow = true, font = 13, motion = 2, motionPower = 0.3f) },
        tpl("نئون", "نئون آبی") { it.copy(color = 0xFF4FC3F7.toInt(), glow = true, shadow = 0xFF0288D1.toInt(), shadowBlur = 0.8f, shadowX = 0f, shadowY = 0f, font = 13, animIn = 1) },
        tpl("نئون", "نئون سبز") { it.copy(color = 0xFF69F0AE.toInt(), glow = true, shadow = 0xFF00C853.toInt(), shadowBlur = 0.8f, shadowX = 0f, shadowY = 0f, font = 14, animIn = 1) },
        tpl("نئون", "نئون صورتی") { it.copy(color = 0xFFFF80AB.toInt(), glow = true, font = 13, motion = 5, motionSpeed = 0.35f) },
        tpl("کمیک", "کمیک زرد") { it.copy(color = 0xFFFFEB3B.toInt(), stroke = black, strokeWidth = 0.3f, shadow = 0xFFE53935.toInt(), shadowBlur = 0f, shadowX = 0.06f, shadowY = 0.08f, font = 6, animIn = 7, motion = 9, motionPower = 0.3f) },
        tpl("کمیک", "بوم") { it.copy(color = white, stroke = 0xFFE53935.toInt(), strokeWidth = 0.3f, shadow = black, shadowBlur = 0f, shadowX = 0.07f, shadowY = 0.09f, font = 6, animIn = 7, motion = 8, motionPower = 0.4f) },
        tpl("کمیک", "کمیک آبی") { it.copy(color = 0xFF29B6F6.toInt(), stroke = white, strokeWidth = 0.28f, shadow = 0xFF1A237E.toInt(), shadowBlur = 0f, shadowX = 0.06f, shadowY = 0.08f, font = 6, animIn = 12, motion = 4, motionPower = 0.25f) },
        tpl("شاد", "رنگین") { it.copy(color = 0xFFFF9800.toInt(), stroke = white, strokeWidth = 0.22f, shadow = 0x88000000.toInt(), shadowBlur = 0.3f, font = 12, animIn = 7, motion = 3) },
        tpl("شاد", "کپسول شاد") { it.copy(color = white, background = 0xFFEC407A.toInt(), bgRadius = 1f, bgPadding = 0.4f, font = 2, animIn = 7, motion = 2, motionPower = 0.3f) },
        tpl("شاد", "قلب") { it.copy(color = 0xFFFF5C8A.toInt(), stroke = white, strokeWidth = 0.2f, font = 2, animIn = 7, motion = 10) },
        tpl("شاد", "لیمویی") { it.copy(color = 0xFFCDDC39.toInt(), stroke = 0xFF33691E.toInt(), strokeWidth = 0.2f, font = 12, animIn = 11, motion = 11) },
        tpl("رترو", "ریترو ۸۰") { it.copy(color = white, stroke = 0xFF7C4DFF.toInt(), strokeWidth = 0.2f, shadow = 0xFFE53935.toInt(), shadowBlur = 0f, shadowX = 0.08f, shadowY = 0.08f, font = 1, animIn = 4) },
        tpl("رترو", "غروب") { it.copy(color = 0xFFFFB74D.toInt(), stroke = 0xFFAD1457.toInt(), strokeWidth = 0.2f, shadow = 0xFF4A148C.toInt(), shadowBlur = 0f, shadowX = -0.07f, shadowY = 0.07f, font = 1, animIn = 5) },
        tpl("رترو", "قدیمی") { it.copy(color = 0xFFFFF3C4.toInt(), font = 3, background = 0xCC3E2A14.toInt(), bgRadius = 0.1f, bgPadding = 0.35f, animIn = 1) },
        tpl("گلیچ", "گلیچ") { it.copy(color = white, shadow = 0xFF00E5FF.toInt(), shadowBlur = 0f, shadowX = -0.05f, shadowY = 0f, stroke = 0xFFFF1744.toInt(), strokeWidth = 0.05f, font = 13, animIn = 17, motion = 15) },
        tpl("گلیچ", "دیجیتال") { it.copy(color = 0xFF00E676.toInt(), background = 0xFF000000.toInt(), bgRadius = 0.05f, bgPadding = 0.3f, font = 13, motion = 1, glow = true) },
        tpl("گلیچ", "لرزان") { it.copy(color = white, stroke = 0xFF7C4DFF.toInt(), strokeWidth = 0.12f, font = 6, animIn = 16, motion = 4, motionPower = 0.4f) },
        tpl("تایپ", "تایپ‌رایتر") { it.copy(color = white, background = 0x99000000.toInt(), bgRadius = 0.15f, font = 13, motion = 1) },
        tpl("تایپ", "کلمه‌به‌کلمه") { it.copy(color = 0xFFFFEB3B.toInt(), stroke = black, strokeWidth = 0.2f, font = 0, motion = 14) },
        tpl("تایپ", "یادداشت") { it.copy(color = 0xFF07090D.toInt(), background = 0xFFFFF59D.toInt(), bgRadius = 0.1f, bgPadding = 0.4f, font = 8, motion = 1, shadow = 0x66000000.toInt(), shadowX = 0.03f, shadowY = 0.06f) },
        tpl("زیرنویس", "زیرنویس زرد") { it.copy(color = 0xFFFFEB3B.toInt(), stroke = black, strokeWidth = 0.18f, font = 0, animIn = 1, inMs = 200, animOut = 1, outMs = 200) },
        tpl("زیرنویس", "زیرنویس سفید") { it.copy(color = white, shadow = 0xCC000000.toInt(), shadowBlur = 0.5f, shadowX = 0.02f, shadowY = 0.05f, font = 0, animIn = 1, inMs = 200, animOut = 1, outMs = 200) },
        tpl("زیرنویس", "زیرنویس کادر") { it.copy(color = white, background = 0xCC000000.toInt(), bgRadius = 0.2f, bgPadding = 0.3f, font = 0, animIn = 1, inMs = 200, animOut = 1, outMs = 200) },
        tpl("عنوان", "لوئر ثرد") { it.copy(color = 0xFF07090D.toInt(), background = white, bgRadius = 0.1f, bgPadding = 0.35f, font = 0, animIn = 4, inMs = 500, inPower = 0.6f, animOut = 4) },
        tpl("عنوان", "عنوان بنفش") { it.copy(color = white, background = 0xFF7C4DFF.toInt(), bgRadius = 0.15f, bgPadding = 0.35f, font = 1, animIn = 2, inMs = 500, animOut = 3) },
        tpl("عنوان", "کپسول مشکی") { it.copy(color = white, background = black, bgRadius = 1f, bgPadding = 0.4f, shadow = 0xFFB388FF.toInt(), shadowBlur = 0.4f, shadowX = 0f, shadowY = 0f, font = 0, animIn = 6) },
        tpl("عنوان", "برچسب") { it.copy(color = 0xFF07090D.toInt(), background = white, bgRadius = 1f, bgPadding = 0.4f, shadow = 0x88000000.toInt(), shadowBlur = 0.3f, shadowX = 0f, shadowY = 0.1f, font = 2, animIn = 7) },
        tpl("آتشین", "آتش") { it.copy(color = 0xFFFFB300.toInt(), stroke = 0xFFD84315.toInt(), strokeWidth = 0.18f, glow = true, font = 1, animIn = 7, motion = 4, motionPower = 0.2f) },
        tpl("آتشین", "یخی") { it.copy(color = 0xFFB3E5FC.toInt(), stroke = 0xFF0277BD.toInt(), strokeWidth = 0.16f, glow = true, font = 1, animIn = 6) },
        tpl("آتشین", "طلای مذاب") { it.copy(color = 0xFFFFD54F.toInt(), stroke = 0xFFE65100.toInt(), strokeWidth = 0.2f, shadow = 0xFFBF360C.toInt(), shadowBlur = 0f, shadowX = 0.05f, shadowY = 0.07f, font = 6, animIn = 11, motion = 2, motionPower = 0.25f) }
    )

    val categories: List<String> = all.map { it.category }.distinct()
}
