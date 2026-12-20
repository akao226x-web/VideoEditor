package com.example.videoeditor

import java.io.File

/** Remembers the user's name (only on this phone) and keeps answers from repeating. */
object UserMemory {
    private var cache: String? = null
    private var loaded = false

    private fun file() = File(ChatStore.dir, "user_name.txt")

    fun name(): String? {
        if (!loaded && ChatStore.dir.path != "/") {
            loaded = true
            cache = runCatching { file().takeIf { it.exists() }?.readText()?.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
        return cache
    }

    fun remember(n: String) = set(n)

    private fun set(n: String?) {
        cache = n
        loaded = true
        runCatching { if (n == null) file().delete() else file().writeText(n) }
    }

    private val notNames = setOf(
        "چیه", "چی", "چیست", "کیه", "کی", "هستم", "هست", "است", "اینه", "اینجا", "اونه", "نمیدونم", "نمیگم", "نمیخوام",
        "من", "تو", "شما", "یه", "یک", "این", "اون", "دیگه", "خیلی", "فقط", "الان", "کاربر", "خوبم", "خوبی", "خسته", "مبتدی",
        "تازه", "عکاس", "ادیتور", "طراح", "ویدیو", "عکس", "ادیت", "آماده", "اینجام", "برگشتم", "اومدم"
    )
    private val skip = setOf("هست", "است", "ه", "اینه", "رو", "را", "رو", "هستش")

    private fun clean(token: String?): String? {
        val t = token?.trim() ?: return null
        if (t.length !in 2..16 || t in notNames) return null
        if (!t.all { it.isLetter() }) return null
        return if (t[0] in 'a'..'z') t.replaceFirstChar { it.uppercase() } else t
    }

    private val endsWithYe = setOf("مرضیه", "راضیه", "سمیه", "هدیه", "عطیه", "مهدیه", "رقیه", "حلیمه", "صدیقه", "نجیه", "تقیه", "فاطمیه", "رومیه")

    /** "اسمم علیه" is spoken for "اسمم علی است": drops the fused "ه" when the name is the last word. */
    private fun unfuse(token: String?, last: Boolean): String? {
        if (token != null && last && token.length >= 4 && token.endsWith("یه") && token !in endsWithYe) return token.dropLast(1)
        return token
    }

    private fun after(words: List<String>, markers: Set<String>): String? {
        for ((i, w) in words.withIndex()) {
            if (w in markers) {
                var j = i + 1
                while (j < words.size && words[j] in skip) j++
                return clean(unfuse(words.getOrNull(j), j == words.size - 1))
            }
        }
        return null
    }

    /** Handles "my name is ...", "what is my name" and "forget my name". Returns null for anything else. */
    fun handle(q: String): Reply? {
        val n = Lang.normalize(q)
        val w = n.split(' ').filter { it.isNotEmpty() }
        val asks = Lang.has(q, "چیه", "چیست", "یادته", "میدونی", "بگو", "میشناسی", "چی بود")
        val mine = w.any { it == "اسمم" || it == "نامم" } || n.contains("اسم من") || n.contains("نام من")

        if (mine && Lang.has(q, "فراموش", "پاک کن", "حذف کن", "پاک شه", "یادت نمونه")) {
            set(null)
            return Reply(Variety.pick(listOf("باشه، اسمت را فراموش کردم و از گوشی‌ات هم پاک شد.", "انجام شد؛ دیگر اسمت را یادم نیست و چیزی ذخیره نشده.")), Assistant.starters("chat"), null)
        }
        if (mine && asks) {
            val nm = name()
            return Reply(
                if (nm != null) Variety.pick(listOf("اسمت $nm است.", "تو $nm هستی؛ اسمت را یادم هست!"))
                else "هنوز اسمت را به من نگفته‌ای. اگر خواستی بنویس «اسمم ... است» تا یادم بماند.",
                Assistant.starters("chat"), null
            )
        }
        if (Lang.has(q, "منو میشناسی", "من کیم", "من کی هستم") && !mine) {
            val nm = name()
            return Reply(if (nm != null) "بله، تو $nm هستی!" else "هنوز اسمت را نمی‌دانم. اگر بگویی «اسمم ... است» یادم می‌ماند.", Assistant.starters("chat"), null)
        }

        var found: String? = null
        if (mine) found = after(w, setOf("اسمم", "نامم")) ?: run {
            val i = w.indexOf("من")
            if (i >= 0 && i + 1 < w.size && (w[i + 1] == "اسم" || w[i + 1] == "نام")) null else null
        }
        if (found == null && mine) {
            // "اسم من X است"
            val i = w.indexOfFirst { it == "اسم" || it == "نام" }
            if (i >= 0 && w.getOrNull(i + 1) == "من") {
                var j = i + 2
                while (j < w.size && w[j] in skip) j++
                found = clean(unfuse(w.getOrNull(j), j == w.size - 1))
            }
        }
        if (found == null && w.size <= 5) {
            // "منو X صدا کن"
            val i = w.indexOf("صدا")
            if (i > 0 && (w.getOrNull(i - 2) == "منو" || w.getOrNull(i - 2) == "من" || w.getOrNull(i - 3) == "من")) found = clean(w[i - 1])
            // "من X هستم"
            val k = w.indexOf("هستم")
            if (found == null && k >= 2 && w[k - 2] == "من") found = clean(w[k - 1])
        }
        if (found == null) return null
        set(found)
        val text = Variety.pick(listOf(
            "خوشبختم $found! از حالا اسمت را یادم می‌ماند (فقط روی همین گوشی ذخیره می‌شود). چه کاری داری؟",
            "$found عزیز، از آشنایی‌ات خوشحالم! اسمت را به خاطر سپردم. بگو چه کمکی از من برمی‌آید؟",
            "باشه $found، ثبت شد. هر وقت خواستی اسمت را عوض کنی یا پاک کنم بگو."
        ))
        return Reply(text, Assistant.starters("chat"), null)
    }
}

/** Picks a text variant that was not used in the last answers. */
object Variety {
    private val recent = ArrayDeque<String>()
    private var turn = 0

    fun pick(variants: List<String>): String {
        if (variants.size == 1) return variants[0]
        turn++
        val start = turn % variants.size
        for (k in variants.indices) {
            val v = variants[(start + k) % variants.size]
            if (v !in recent) { remember(v); return v }
        }
        val v = variants[start]
        remember(v)
        return v
    }

    private fun remember(v: String) {
        recent.addLast(v)
        while (recent.size > 8) recent.removeFirst()
    }
}
