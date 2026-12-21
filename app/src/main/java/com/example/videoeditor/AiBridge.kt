package com.example.videoeditor

/** Lets the assistant carry out what the person asks, in whichever editor is open. */
object AiBridge {
    /** Set by the editor on screen; returns the answer when it did something, or null when the text is no command. */
    var control: ((String) -> String?)? = null

    private val questionWords = listOf("چطور", "چگونه", "کجاست", "کجا ", "چیست", "چیه", "چی هست", "چرا", "یاد بده", "آموزش", "توضیح", "؟", "?")
    private val verbs = listOf(
        "بذار", "بزار", "بگذار", "اضافه", "بنویس", "بزن", "بساز", "اعمال", "فعال", "باز کن", "بکن", "برش", "حذف", "ذخیره",
        "بگیر", "پخش", "برگرد", "سرعت", "تشخیص ضرب", "ضبط", "بخون", "تنظیم کن", "کن"
    )

    fun isCommand(q: String): Boolean = !Lang.has(q, *questionWords.toTypedArray()) && Lang.has(q, *verbs.toTypedArray())

    private val stop = setOf(
        "یه", "یک", "متن", "بنویس", "بذار", "بزار", "بگذار", "اضافه", "کن", "روی", "ویدیو", "عکس", "لطفا", "رو", "را", "بزن", "بساز",
        "با", "این", "جمله", "که", "بگو", "برام", "من", "ی", "بنویسی", "بنویسید", "تصویر", "بذارید", "بخط"
    )

    /** The words to write: what stands in quotes, or what is left once the command words are taken away. */
    fun textToWrite(q: String): String? {
        Regex("[«\"“'](.+?)[»\"”']").find(q)?.let { return it.groupValues[1].trim().ifEmpty { null } }
        val left = q.trim().split(Regex("\\s+")).filter { it !in stop && it.isNotBlank() }.joinToString(" ")
        return left.ifEmpty { null }
    }

    fun number(q: String): Int? = Regex("\\d+").find(Lang.normalize(q))?.value?.toIntOrNull()

    val emojiNames = listOf(
        listOf("قلب") to "❤️", listOf("آتش", "اتیش") to "🔥", listOf("ستاره") to "⭐", listOf("خنده", "بخند") to "😂",
        listOf("لایک") to "👍", listOf("تاج") to "👑", listOf("موشک") to "🚀", listOf("موسیقی", "نت") to "🎵",
        listOf("تشویق", "دست") to "👏", listOf("جشن") to "🎉", listOf("چشم") to "👀", listOf("الماس") to "💎",
        listOf("رعد", "برق") to "⚡", listOf("ماه") to "🌙", listOf("خورشید") to "☀️", listOf("گریه") to "😭"
    )

    fun emojiFor(q: String): String? {
        val n = Lang.normalize(q)
        Regex("[\\p{So}\\p{Cs}]+").find(q)?.let { return it.value }
        return emojiNames.firstOrNull { (words, _) -> words.any { n.contains(it) } }?.second
    }
}
