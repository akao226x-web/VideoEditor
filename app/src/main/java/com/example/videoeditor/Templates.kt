package com.example.videoeditor

/** Ready-made moving texts: a look, how it comes in and out, and a loop while it stays. */
object Templates {
    class T(val name: String, val style: Int, val animIn: Int, val animOut: Int, val motion: Int, val text: String = "متن شما")

    val all = listOf(
        T("ضربان نئون", 28, 1, 1, 2), T("موج رنگی", 38, 2, 3, 3), T("تایپ‌رایتر", 3, 0, 1, 1),
        T("پرش شادی", 48, 7, 7, 8), T("فنری طلایی", 0, 11, 6, 0), T("گلیچ سایبر", 7, 18, 18, 15),
        T("چشمک ستاره‌ای", 33, 1, 1, 5), T("تاب‌خوردن", 39, 15, 15, 6), T("قلب تپنده", 59, 6, 1, 10),
        T("لرزش خشم", 5, 16, 1, 4), T("کلمه‌به‌کلمه", 58, 1, 1, 14, "این یک متن نمونه است"), T("چرخان", 52, 8, 8, 7),
        T("مدار", 67, 6, 6, 12), T("فلاشر", 29, 1, 1, 13), T("سقوط", 78, 13, 3, 0),
        T("زوم شدید", 4, 9, 6, 2), T("ورق‌خوردن", 12, 10, 10, 0), T("کشسان", 50, 12, 12, 11),
        T("چپ و راست", 69, 4, 5, 3), T("گلیچ رنگی", 72, 19, 18, 15), T("نرم و رویایی", 84, 1, 1, 3),
        T("برچسب پرشی", 60, 7, 6, 8), T("یخی تاب‌دار", 43, 2, 3, 6), T("آتشین ضربانی", 42, 6, 1, 2)
    )

    fun describe(t: T): String {
        val i = Animations.inNames.getOrElse(t.animIn) { "" }
        val m = TextMotion.names.getOrElse(t.motion) { "" }
        return listOf(if (t.animIn != 0) "ورود: $i" else "", if (t.motion != 0) "حرکت: $m" else "").filter { it.isNotEmpty() }.joinToString(" · ")
    }
}
