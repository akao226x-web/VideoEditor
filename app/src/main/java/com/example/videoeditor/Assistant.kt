package com.example.videoeditor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Creative AI, layer 1: a small offline knowledge engine.
 *
 * Layer 2 (an optional local language model) plugs in through [LocalModel]; while no model is
 * installed or the device cannot run one, the assistant works on layer 1 alone.
 */

/** One tool or feature of Creative. [action] is reserved for opening the tool in a later version. */
class Knowledge(
    val id: String,
    val section: String,          // video, photo, home or all
    val title: String,
    val keys: String,
    val answer: String,
    val steps: List<String> = emptyList(),
    val where: String = "",
    val tip: String = "",
    val related: List<String> = emptyList(),
    val action: String = ""
)

/** Optional language model (layer 2). Nothing implements it yet. */
interface LocalModel {
    fun ready(): Boolean
    /** Rewrites [draft] (built from the knowledge base) more naturally, or returns null to keep it. */
    fun rewrite(question: String, draft: String, section: String): String?
}

object LocalModels {
    @Volatile var current: LocalModel? = null
}

class Reply(val text: String, val suggestions: List<String>, val entry: Knowledge?)

object Lang {
    private val phrases = listOf(
        "بک گراند" to "زمینه", "بکگراند" to "زمینه", "پس زمینه" to "زمینه", "پسزمینه" to "زمینه",
        "background" to "زمینه", "key frame" to "کیفریم", "keyframe" to "کیفریم", "کی فریم" to "کیفریم",
        "کلید فریم" to "کیفریم", "فریم کلیدی" to "کیفریم", "کیف فریم" to "کیفریم",
        "کات" to "انتقال", "ترنزیشن" to "انتقال", "transition" to "انتقال",
        "اسپلیت" to "برش", "split" to "برش", "تکه تکه" to "برش", "دو تکه" to "برش",
        "undo" to "برگشت", "redo" to "جلو"
    )
    private val words = mapOf(
        "جداکردن" to "برش", "قیچی" to "برش", "ببر" to "برش", "ببرم" to "برش", "کات" to "انتقال",
        "کوتاه" to "کوتاهی", "کوتاهکردن" to "کوتاهی", "تریم" to "کوتاهی",
        "فونت" to "فونت", "قلم" to "فونت", "خط" to "فونت",
        "نوشته" to "متن", "تکست" to "متن", "text" to "متن", "کپشن" to "متن", "زیرنویس" to "متن",
        "فیلم" to "ویدیو", "کلیپ" to "ویدیو", "video" to "ویدیو", "ویديو" to "ویدیو",
        "تصویر" to "عکس", "عکسها" to "عکس", "photo" to "عکس", "پیکچر" to "عکس",
        "موزیک" to "آهنگ", "music" to "آهنگ", "ترانه" to "آهنگ", "اهنگ" to "آهنگ", "صوت" to "صدا",
        "ولوم" to "صدا", "بلندی" to "صدا", "volume" to "صدا",
        "تندی" to "سرعت", "کندی" to "سرعت", "اسلو" to "سرعت", "slow" to "سرعت", "speed" to "سرعت",
        "فیلتر" to "فیلتر", "افکتها" to "افکت", "جلوه" to "افکت", "effect" to "افکت",
        "ذخیره" to "خروجی", "اکسپورت" to "خروجی", "export" to "خروجی", "save" to "خروجی", "دانلود" to "خروجی",
        "رنگ" to "رنگ", "کروما" to "رنگ", "رنگی" to "رنگ", "روشنایی" to "نور", "روشن" to "نور", "تاریک" to "نور",
        "کنتراست" to "کنتراست", "اشباع" to "اشباع", "تنظیم" to "تنظیم", "تنظیمات" to "تنظیم",
        "محوشدن" to "محو", "فید" to "محو", "fade" to "محو", "شفاف" to "محو", "شفافیت" to "محو", "ترنسپرنت" to "محو",
        "حرکت" to "کیفریم", "انیمیشن" to "کیفریم", "انیمیت" to "کیفریم", "متحرک" to "کیفریم",
        "پاک" to "حذف", "دیلیت" to "حذف", "delete" to "حذف", "برداشتن" to "حذف", "بردار" to "حذف",
        "کپی" to "کپی", "تکثیر" to "کپی", "دوبل" to "کپی", "copy" to "کپی",
        "بزرگ" to "اندازه", "کوچک" to "اندازه", "سایز" to "اندازه", "زوم" to "اندازه", "ریسایز" to "اندازه",
        "بچرخان" to "چرخش", "بچرخونم" to "چرخش", "بچرخانم" to "چرخش", "rotate" to "چرخش", "دوران" to "چرخش",
        "آینه" to "قرینه", "فلیپ" to "قرینه", "flip" to "قرینه",
        "بریدن" to "برش", "crop" to "برش", "کراپ" to "برش",
        "استیکر" to "شکل", "اشکال" to "شکل", "شکلها" to "شکل", "استیکرها" to "شکل",
        "نقاشی" to "نقاشی", "رسم" to "نقاشی", "قلممو" to "نقاشی", "بکش" to "نقاشی", "بکشم" to "نقاشی", "draw" to "نقاشی",
        "لایهها" to "لایه", "لایه" to "لایه", "layer" to "لایه",
        "اسم" to "نام", "ریتوش" to "روتوش", "صافکردن" to "روتوش", "پوست" to "روتوش", "جوش" to "روتوش",
        "تعقیب" to "ردیابی", "دنبال" to "ردیابی", "tracking" to "ردیابی",
        "منجمد" to "فریز", "freeze" to "فریز", "ثابت" to "فریز",
        "پروژه" to "پروژه", "پروژهها" to "پروژه",
        "هوش" to "هوش", "دستیار" to "هوش", "creative" to "کریتیو", "کریتیو" to "کریتیو"
    )
    private val stop = setOf(
        "ها", "های", "را", "رو", "از", "به", "در", "با", "که", "و", "این", "آن", "اون", "برای", "من", "ما", "تو", "هم", "یا",
        "چطور", "چطوری", "چگونه", "چجوری", "چیست", "چیه", "چی", "چه", "کجا", "کجاست", "کجاس", "میشه", "می", "شود",
        "کنم", "کنیم", "کرد", "کنید", "بکنم", "هست", "است", "ام", "دارم", "میخوام", "میخواهم", "خوام", "بگو",
        "توضیح", "بده", "بدی", "یه", "یک", "ی", "رو", "اگه", "اگر", "تا", "بعد", "هر", "همه", "کار", "کاری", "ازش",
        "توی", "تو", "داخل", "بخش", "قسمت", "برنامه", "ابزار", "امکان", "گزینه", "دکمه", "استفاده", "کردن", "میتونم", "میتوانم"
    )
    private val suffixes = listOf("های", "ها", "ات", "ان", "ین", "تر", "ی", "ه", "م", "ت", "ش")

    fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input.lowercase()) {
            when {
                ch == 'ي' || ch == 'ى' -> sb.append('ی')
                ch == 'ك' -> sb.append('ک')
                ch == 'ة' -> sb.append('ه')
                ch in '۰'..'۹' -> sb.append('0' + (ch - '۰'))
                ch in '٠'..'٩' -> sb.append('0' + (ch - '٠'))
                ch == '\u200c' -> sb.append(' ')
                ch in '\u064B'..'\u065F' || ch == '\u0670' || ch == 'ـ' -> Unit
                ch.isLetterOrDigit() -> sb.append(ch)
                else -> sb.append(' ')
            }
        }
        var s = sb.toString().replace(Regex("\\s+"), " ").trim()
        for ((from, to) in phrases) if (s.contains(from)) s = s.replace(from, to)
        return s
    }

    private fun stem(w: String): String {
        var t = w
        if (t.length > 4 && t.startsWith("می")) t = t.substring(2)
        for (suffix in suffixes) {
            if (t.length - suffix.length >= 3 && t.endsWith(suffix)) {
                t = t.substring(0, t.length - suffix.length)
                break
            }
        }
        return t
    }

    /** Canonical content words of a text. */
    fun tokens(text: String): List<String> =
        normalize(text).split(' ').filter { it.isNotEmpty() && it !in stop }
            .map { words[it] ?: words[stem(it)] ?: stem(it) }
            .filter { it !in stop }

    fun has(text: String, vararg any: String): Boolean {
        val n = " " + normalize(text)
        return any.any { n.contains(" " + normalize(it)) }
    }

    fun trigrams(text: String): Set<String> {
        val n = " " + normalize(text) + " "
        val out = HashSet<String>()
        for (i in 0..n.length - 3) out.add(n.substring(i, i + 3))
        return out
    }
}

object Assistant {
    class Memory(var last: Knowledge? = null, var lesson: Lesson? = null, var step: Int = 0)

    private class Doc(val e: Knowledge) {
        val title = Lang.tokens(e.title).toSet()
        val keys = Lang.tokens(e.keys).toSet()
        val body = Lang.tokens(e.answer + " " + e.steps.joinToString(" ") + " " + e.where).toSet()
        val grams = Lang.trigrams(e.title + " " + e.keys)
    }

    private val docs: List<Doc> by lazy { AssistantKnowledge.all.map { Doc(it) } }
    private val df: Map<String, Int> by lazy {
        val m = HashMap<String, Int>()
        for (d in docs) for (t in d.title + d.keys + d.body) m[t] = (m[t] ?: 0) + 1
        m
    }

    fun byId(id: String) = AssistantKnowledge.all.firstOrNull { it.id == id }

    fun sectionName(section: String) = when (section) {
        "cgi" -> "استودیوی سه‌بعدی"
        "home" -> "صفحه‌ی اصلی"
        "video" -> "ویرایش ویدیو"
        "photo" -> "ویرایش عکس"
        else -> "Creative"
    }

    fun starters(section: String): List<String> = when (section) {
        "video" -> listOf("چطور ویدیو را برش بدهم؟", "حذف بک‌گراند چطور است؟", "کیف‌فریم چیست؟", "چطور خروجی بگیرم؟")
        "photo" -> listOf("چطور بک‌گراند عکس را حذف کنم؟", "شکل‌ها چه کاری می‌کنند؟", "چطور متن اضافه کنم؟", "چه ابزارهایی دارم؟")
        "cgi" -> listOf("چطور یک شیء اضافه کنم؟", "چطور به شیء نور بدهم؟", "چطور کیف‌فریم بگذارم؟", "چطور ویدیو رندر کنم؟")
        "home" -> listOf("چطور پروژه‌ی تازه شروع کنم؟", "ویرایش عکس کجاست؟", "تو چه کارهایی بلدی؟")
        else -> listOf("تو چه کارهایی بلدی؟", "چطور ویدیو را برش بدهم؟", "چطور بک‌گراند عکس را حذف کنم؟")
    }

    fun search(query: String, section: String): List<Pair<Knowledge, Double>> {
        val q = Lang.tokens(query)
        if (q.isEmpty()) return emptyList()
        val n = docs.size.toDouble()
        val qGrams = Lang.trigrams(query)
        var total = 0.0
        val idf = q.map { ln(1.0 + n / (1.0 + (df[it] ?: 0))).also { v -> total += v } }
        val out = ArrayList<Pair<Knowledge, Double>>()
        for (d in docs) {
            var s = 0.0
            for ((i, t) in q.withIndex()) {
                val w = when {
                    t in d.title -> 3.0
                    t in d.keys -> 2.2
                    t in d.body -> 1.0
                    t.length >= 3 && (d.title.any { it.startsWith(t) || t.startsWith(it) && it.length >= 3 } ||
                        d.keys.any { it.startsWith(t) || t.startsWith(it) && it.length >= 3 }) -> 1.2
                    else -> 0.0
                }
                s += idf[i] * w
            }
            var cov = s / (total * 3.0)
            val inter = qGrams.count { it in d.grams }
            if (inter > 0) cov += 0.25 * inter / sqrt((qGrams.size * max(1, d.grams.size)).toDouble())
            cov *= when {
                d.e.section == section -> 1.35
                d.e.section == "all" || section == "chat" -> 1.0
                else -> 0.7
            }
            if (cov > 0) out.add(d.e to cov)
        }
        out.sortByDescending { it.second }
        return out
    }

    private val greetWords = listOf("سلام", "درود", "hello", "hi", "صبح بخیر", "ظهر بخیر", "عصر بخیر", "شب بخیر", "شبت بخیر", "وقت بخیر", "روز بخیر", "خسته نباشی", "خسته نباشید")
    private val feelWords = listOf("خوبی", "خوبید", "خوبین", "حالت چطوره", "حال شما", "احوالت", "چه خبر", "چطوری", "چطورین", "چطورید", "حالت خوبه")

    private fun pick(vararg s: String) = s[((System.currentTimeMillis() / 1000) % s.size).toInt()]
    private fun hour() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    private fun exact(q: String, vararg any: String): Boolean {
        val n = Lang.normalize(q)
        return any.any { Lang.normalize(it) == n }
    }

    /** Short message shown beside the floating companion when a section opens. */
    fun sectionTip(section: String): String = when (section) {
        "video" -> "اینجا ویرایش ویدیوست. کلیپ‌ها را روی تایم‌لاین می‌چینی و با «برش» تکه‌تکه می‌کنی، متن و آهنگ می‌گذاری، با «افکت» و «تنظیم رنگ» حال‌وهوا می‌دهی و بین کلیپ‌ها انتقال می‌گذاری. با ◆ هم حرکت و محو شدن می‌سازی و آخر کار «خروجی» می‌گیری. برای سؤال، روی همین پیام بزن."
        "photo" -> "اینجا ویرایش عکسه. با «ابزار» برش و قاب می‌دی، با «فیلتر و افکت» و «تنظیم» رنگ را عوض می‌کنی، «روتوش» پوست را نرم می‌کند، «حذف زمینه» سوژه را جدا می‌کند، و «شکل‌ها»، «متن» و «نقاشی» روی عکس می‌گذاری. آخر هم «ذخیره». برای سؤال، روی همین پیام بزن."
        "cgi" -> "اینجا استودیوی سه‌بعدی است. شیء اضافه می‌کنی، با نما و نور و جلوه صحنه را می‌سازی، با تایم‌لاین حرکتش می‌دهی و آخر «خروجی» می‌گیری. برای سؤال، روی همین پیام بزن."
        else -> "سلام! من همراهتم. هر سؤالی درباره‌ی ابزارها داشتی همین‌جا بپرس."
    }

    private val periodic = mapOf(
        "cgi" to listOf(
            "نکته: «نور از خودش» در پنل «متریال» شیء را به منبع نور تبدیل می‌کند.",
            "برای حرکت نرم، بین دو کیف‌فریم را «نرم» بگذار.",
            "قبل از رندر، پیش‌نمایش را پخش کن تا حرکت را ببینی."
        ),
        "video" to listOf(
            "نکته: «تشخیص ضرب» روی آهنگ ضرب‌ها را علامت می‌زند تا برش‌هایت با موسیقی هماهنگ شوند.",
            "می‌دانستی؟ با دکمه‌ی ◆ می‌توانی به هر چیز حرکت، چرخش و محو شدن بدهی.",
            "برای ادیت حرفه‌ای‌تر یک نوع انتقال را در کل پروژه تکرار کن.",
            "«تنظیم رنگ» رنگ همه‌ی کلیپ‌ها را یکدست می‌کند؛ کنتراست و اشباع را کمی بالا ببر.",
            "متن کوتاه و درشت بهتر خوانده می‌شود؛ ورودش را در تب «انیمیشن» بگذار.",
            "با «سرعت» می‌توانی صحنه‌ی مهم را آهسته و بقیه را تند کنی.",
            "افکت کمتر، اثر بیشتر؛ روی هر ضرب قوی فقط یک افکت بگذار.",
            "می‌خواهی ادیت بسازی؟ بپرس «چه نوع ادیتی با این بخش می‌شود ساخت؟»",
            "«خروجی» ویدیو را در گالری می‌گذارد؛ قبلش پیش‌نمایش را کامل ببین.",
            "قوی‌ترین لحظه را اول ویدیو بگذار تا بیننده نرود."
        ),
        "photo" to listOf(
            "با «افزودن عکس» عکس‌ها را روی هم می‌گذاری و هر کدام جدا قابل ویرایش می‌مانند؛ دکمه‌ی بالا سمت راست لایه‌ها را نشان می‌دهد.",
            "با دو انگشت روی عکس زوم کن؛ سه ضربه‌ی تند زوم را برمی‌گرداند.",
            "«متن» استایل، فونت و تنظیمات اندازه، رنگ، حاشیه و سایه دارد.",
            "«حذف زمینه» سوژه را جدا می‌کند تا پشتش عکس یا شکل دیگری بگذاری.",
            "«تنظیم» نور و رنگ را عوض می‌کند؛ کمی کنتراست عکس را جان می‌دهد.",
            "شکل سه‌بعدی بزرگ پشت سوژه به پوستر عمق می‌دهد.",
            "می‌خواهی ادیت بسازی؟ بپرس «چه نوع ادیتی با این بخش می‌شود ساخت؟»",
            "«روتوش» لکه و جوش را نرم می‌کند؛ ملایم استفاده کن تا طبیعی بماند.",
            "در آخر «ذخیره» را بزن تا عکس در گالری بماند."
        )
    )

    /** A rotating hint for the section, shown every little while by the companion. */
    fun periodicTip(section: String, n: Int): String {
        val l = periodic[section] ?: return sectionTip(section)
        return l[n % l.size]
    }

    /** Longer description of what a section is for. */
    fun sectionIntro(section: String): String = when (section) {
        "video" -> "الان توی «ویرایش ویدیو» هستی.\n\nاینجا پروژه‌ی ویدیویی‌ات را می‌سازی: ویدیو و عکس را از «افزودن» وارد می‌کنی، روی تایم‌لاین می‌چینی، با «برش» تکه می‌کنی و با کشیدن لبه‌ها کوتاه و بلند می‌کنی. «متن» و «آهنگ» برای نوشته و صدا هستند، «افکت» و «تنظیم رنگ» ظاهر تصویر را عوض می‌کنند، «حذف زمینه» پس‌زمینه را برمی‌دارد و کیف‌فریم ◆ به هر چیز حرکت، چرخش، بزرگ و کوچک شدن و محو شدن می‌دهد. بین کلیپ‌ها هم می‌توانی انتقال (کات) بگذاری. وقتی کار تمام شد، «خروجی» ویدیوی نهایی را می‌سازد.\n\nاز هر ابزار که بپرسی، توضیح و مراحلش را می‌گویم."
        "photo" -> "الان توی «ویرایش عکس» هستی.\n\nاینجا روی یک عکس کار می‌کنی: «ابزار» برای برش، قاب، فیت، چرخش و قرینه است. «فیلتر و افکت» و «تنظیم» رنگ و حال‌وهوا را عوض می‌کنند، «روتوش» لکه و جوش را نرم می‌کند و «حذف زمینه» سوژه را جدا می‌کند. «شکل‌ها» شکل‌های هندسی قابل ویرایش و حتی سه‌بعدی دارد، «متن» استایل و فونت دارد و «نقاشی» پنج قلم، شکل‌کشی و پاک‌کن. با «افزودن عکس» عکس‌های دیگر را روی هم می‌گذاری. در آخر «ذخیره» عکس را در گالری می‌گذارد.\n\nاسم هر ابزار را بپرس تا کامل توضیح بدهم."
        "cgi" -> "الان توی «استودیوی سه‌بعدی» هستی.\n\nاینجا صحنه‌ی سه‌بعدی می‌سازی: با «+» شیء اضافه می‌کنی، با یک انگشت دوربین را می‌چرخانی و با دو انگشت زوم می‌کنی. ابزارهای سمت چپ در دو پنل «انتخاب» و «ساخت» هستند. نور، جلوه و جنس هر شیء را تنظیم می‌کنی، کیف‌فریم‌ها را روی تایم‌لاین می‌گذاری و آخر «خروجی» می‌گیری.\n\nاسم هر ابزار را بپرس تا کامل توضیح بدهم."
        "home" -> "اینجا صفحه‌ی اصلی Creative است.\n\nاز کارت بزرگ «ساخت ویدیو» یک پروژه‌ی تازه شروع می‌کنی، «ویدیو افقی» برای ویدیوی افقی است و «عکس» ویرایشگر عکس را باز می‌کند. پروژه‌های قبلی‌ات زیر همین کادر چت در «پروژه‌های من» هستند. با من هم می‌توانی درباره‌ی هر ابزار گپ بزنی."
        else -> "من دستیار Creative هستم و ابزارهای ویرایش ویدیو و عکس را می‌شناسم. بگو کدام بخش یا ابزار را می‌خواهی، یا از «چه ابزارهایی دارم؟» شروع کن."
    }

    private fun where(section: String) = when (section) {
        "video" -> "الان توی ویرایش ویدیو هستی. می‌توانم درباره‌ی برش، متن، آهنگ، افکت، انتقال بین کلیپ‌ها، کیف‌فریم و خروجی راهنمایی‌ات کنم."
        "photo" -> "الان توی ویرایش عکس هستی. می‌توانم درباره‌ی ابزار، فیلتر، روتوش، حذف زمینه، شکل‌ها، متن و نقاشی راهنمایی‌ات کنم."
        "cgi" -> "الان توی استودیوی سه‌بعدی هستی. می‌توانم درباره‌ی افزودن شیء، جابه‌جایی، نور، کیف‌فریم، رنگ و جنس، تراش، صدا و رندر راهنمایی‌ات کنم."
        "home" -> "از همین‌جا می‌توانی پروژه‌ی تازه شروع کنی یا ویرایشگر عکس را باز کنی، و هر سؤالی درباره‌ی ابزارها داشتی بپرسی."
        else -> "درباره‌ی هر ابزار ویدیو یا عکس می‌توانی بپرسی."
    }

    private fun greeting(q: String, section: String, hasGreet: Boolean, asksFeel: Boolean): Reply {
        val h = hour()
        val salam = when {
            Lang.has(q, "صبح بخیر") -> "صبح شما هم بخیر!"
            Lang.has(q, "ظهر بخیر") -> "ظهر بخیر!"
            Lang.has(q, "عصر بخیر") -> "عصر بخیر!"
            Lang.has(q, "شب بخیر", "شبت بخیر") -> "شب بخیر!"
            Lang.has(q, "خسته نباشی", "خسته نباشید") -> "ممنون، سلامت باشی!"
            !hasGreet -> ""
            h in 5..11 -> "سلام، صبح بخیر!"
            h in 12..16 -> "سلام، وقت بخیر!"
            h in 17..20 -> "سلام، عصر بخیر!"
            else -> "سلام، شب بخیر!"
        }
        val nm = UserMemory.name()
        val salamN = if (nm != null && salam.endsWith("!")) salam.dropLast(1) + " $nm!" else salam
        val feel = if (asksFeel) pick("من خوبم، ممنون که پرسیدی!", "عالی‌ام، مرسی که پرسیدی!", "خوبم و آماده‌ی کمک!") else ""
        val text = listOf(salamN, feel).filter { it.isNotEmpty() }.joinToString(" ") + "\n" + where(section) + "\n" + pick("چه کمکی از دستم برمی‌آید؟", "دنبال چه کاری می‌گردی؟", "بگو چه کاری می‌خواهی انجام بدهی.")
        return Reply(text.trim(), starters(section), null)
    }

    fun reply(question: String, section: String, memory: Memory): Reply {
        val q = question.trim()
        UserMemory.handle(q)?.let { return it }
        AiBridge.control?.let { run -> if (AiBridge.isCommand(q)) run(q)?.let { return Reply(it, starters(section), null) } }
        var rest = " " + Lang.normalize(q) + " "
        var hasGreet = false
        var asksFeel = false
        for (g in greetWords) {
            val n = " " + Lang.normalize(g) + " "
            if (rest.contains(n)) { hasGreet = true; rest = rest.replace(n, " ") }
        }
        for (f in feelWords) {
            val n = " " + Lang.normalize(f) + " "
            if (rest.contains(n)) { asksFeel = true; rest = rest.replace(n, " ") }
        }
        if ((hasGreet || asksFeel) && Lang.tokens(rest).isEmpty()) return greeting(q, section, hasGreet, asksFeel)
        val inner = answer(if (hasGreet) rest.trim() else q, section, memory)
        if (!hasGreet) return inner
        return Reply(pick("سلام! ", "سلام، خوش آمدی! ") + inner.text, inner.suggestions, inner.entry)
    }

    private fun answer(q: String, section: String, memory: Memory): Reply {
        val here = sectionName(section)
        val chips = starters(section)
        val results = search(q, section)
        val best = results.firstOrNull()
        val strong = best != null && best.second >= 0.12
        val words = Lang.normalize(q).split(' ').size
        val short = words <= 5

        // Coach, personality and advisor (added on top of the knowledge engine)
        Coach.handle(q, section, memory)?.let { return it }
        Persona.handle(q, section, memory, strong)?.let { return it }
        Advisor.handle(q, section)?.let { return it }

        // Small talk (only when the message is not clearly about a tool)
        if (!strong && short) {
            if (Lang.has(q, "کی ساخت", "سازنده", "کی ساخته", "تو رو کی", "ساختت")) {
                return Reply("من را برای برنامه‌ی Creative ساخته‌اند تا کار با ابزارهای ویدیو و عکس راحت‌تر شود. همه‌ی دانشم داخل خود برنامه است، برای همین بدون اینترنت هم جواب می‌دهم.", chips, null)
            }
            if (Lang.has(q, "آفلاین", "اینترنت", "بدون نت", "نت میخواد", "نت لازم")) {
                return Reply("بله، کاملاً آفلاین کار می‌کنم. همه‌ی اطلاعاتم درباره‌ی ابزارها داخل برنامه است و هیچ‌چیزی به اینترنت یا سرور فرستاده نمی‌شود.", chips, null)
            }
            if (Lang.has(q, "ساعت چنده", "ساعت چند", "ساعت الان", "ساعت رو بگو")) {
                val c = java.util.Calendar.getInstance()
                return Reply("ساعت الان %02d:%02d است.".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE)), chips, null)
            }
            if (Lang.has(q, "جوک", "بخندون", "بگو بخندم", "شوخی")) {
                return Reply(pick(
                    "ویرایشگر به ویدیو می‌گوید: «من فقط یه برش کوچیک می‌خوام!» ... و پروژه سه ساعت طول کشید.",
                    "چرا فیلم‌ساز از تایم‌لاین ناراحت بود؟ چون هیچ‌وقت وقت کافی نداشت!",
                    "فیلتر به عکس گفت: «تو بدون من هم قشنگی»؛ عکس گفت: «پس چرا هر دفعه منو می‌زنی؟»"
                ), chips, null)
            }
            if (Lang.has(q, "کی هستی", "اسمت", "تو کی", "چیکار میکنی", "چه کار میکنی", "چه کمکی", "میتونی چیکار", "چی بلدی", "چه کارهایی", "چه کار هایی", "بلدی", "کاربردت")) {
                return Reply("من «Creative AI»، دستیار هوشمند و آفلاین برنامه‌ام.\n\nابزارهای ویرایش ویدیو و عکس را می‌شناسم، می‌توانم برای هر ابزار توضیح و راهنمای مرحله‌به‌مرحله بدهم، فرق ابزارها را بگویم و بر اساس بخشی که در آن هستی جواب بدهم. می‌توانی بپرسی «چه ابزارهایی دارم؟» یا اسم یک ابزار را بنویسی.", chips, null)
            }
            if (Lang.has(q, "ممنون", "مرسی", "تشکر", "دمت گرم", "thanks", "مچکر", "عالی", "احسنت", "آفرین", "باحال", "دوستت دارم", "خیلی خوبه", "عالیه")) {
                return Reply(pick("خواهش می‌کنم! خوشحالم که کمک کرد.", "قابل نداشت! هر وقت سؤالی داشتی من اینجام.", "ممنون از لطفت! اگر کار دیگری هست بگو."), chips, null)
            }
            if (Lang.has(q, "خداحافظ", "بای", "فعلا", "شب خوش", "تا بعد")) {
                return Reply(pick("موفق باشی! هر وقت خواستی من همین‌جا هستم.", "خداحافظ! پروژه‌ات را فراموش نکن؛ خروجی بگیر."), chips, null)
            }
            if (exact(q, "باشه", "اوکی", "ok", "okay", "آره", "بله", "نه", "فهمیدم", "حله", "خب", "خوبه", "اها", "آها")) {
                val m = memory.last
                return Reply(if (m != null) "خب! اگر خواستی درباره‌ی «${m.title}» بیشتر بگویم بنویس «بیشتر»، یا یک ابزار دیگر بپرس." else "خب! هر سؤالی داشتی بپرس.", chips, null)
            }
            if (Lang.has(q, "کار نمیکنه", "کار نمی کنه", "خراب", "مشکل", "باگ", "ایراد", "نمیشه", "نمی شه", "اشکال", "هنگ", "قفل")) {
                return Reply("متأسفم که مشکل پیش آمده. بگو دقیقاً کدام ابزار و چه اتفاقی می‌افتد (مثلاً کجا گیر می‌کند یا چه چیزی نمایش داده می‌شود) تا قدم‌به‌قدم بررسی کنیم. اگر اسم ابزار را بنویسی، مراحل درست استفاده‌اش را هم یادآوری می‌کنم.", chips, null)
            }
        }
        if (Lang.has(q, "گزارش خطا", "گزارش کرش", "آخرین کرش", "آخرین خطا")) {
            val f = java.io.File(ChatStore.dir, "last_crash.txt")
            return Reply(if (f.exists()) "آخرین خطای ثبت‌شده:\n\n" + f.readText() else "خطایی ثبت نشده است.", chips, null)
        }
        if ((!strong || short) && Lang.has(q, "این بخش", "اینجا چیه", "اینجا چه", "اینجا چی", "این صفحه", "این قسمت", "کجام", "کجا هستم", "بخش فعلی")) {
            return Reply(sectionIntro(section), chips, null)
        }

        // Follow-up on the last answer
        if ((!strong || short) && Lang.has(q, "بعدش", "بعد چی", "ادامه", "بیشتر", "مثال", "نکته", "دیگه چی", "مفصل", "کاملتر", "کامل تر")) {
            val e = memory.last ?: return Reply("هنوز درباره‌ی ابزار خاصی صحبت نکردیم. اسم یک ابزار را بنویس تا کامل توضیح بدهم.", chips, null)
            val rel = e.related.mapNotNull { byId(it) }
            val more = AssistantKnowledge.more[e.id].orEmpty()
            val text = buildString {
                append("«${e.title}» — جزئیات بیشتر:\n")
                if (more.isNotEmpty()) append("\n$more")
                if (e.tip.isNotEmpty()) append("\n\nنکته: ${e.tip}")
                if (rel.isNotEmpty()) append("\n\nابزارهای مرتبط: " + rel.joinToString("، ") { it.title })
                if (more.isEmpty() && e.tip.isEmpty() && rel.isEmpty()) append("\nهمین‌قدر که گفتم برای این ابزار کافی است. اگر جایی گیر کردی دقیق‌تر بپرس.")
            }
            return Reply(text, rel.map { "چطور از ${it.title} استفاده کنم؟" }.ifEmpty { chips }.take(4), e)
        }

        // Listing the tools
        if (Lang.has(q, "چه ابزار", "لیست", "فهرست", "چه قابلیت", "امکانات", "چی داره", "چه امکان", "قابلیتها", "ابزارها")) {
            val sec = if (section == "chat" || section == "home") "video" else section
            val list = AssistantKnowledge.all.filter { it.section == sec }
            return Reply("ابزارهای ${sectionName(sec)}:\n" + list.joinToString("، ") { it.title } + "\n\nاز هرکدام بپرسی توضیح کامل و مراحلش را می‌گویم.",
                list.take(4).map { "«${it.title}» چیست؟" }, null)
        }

        if (best == null || best.second < 0.1) {
            val close = results.take(3).filter { it.second > 0.04 }
            val text = if (close.isNotEmpty())
                "دقیق متوجه نشدم. منظورت یکی از این‌هاست؟\n" + close.joinToString("\n") { "• ${it.first.title}" } + "\n\nاگر نه، اسم ابزار را کامل‌تر بنویس."
            else
                "دقیق متوجه نشدم کدام ابزار یا کار را می‌گویی. می‌توانی اسم ابزار را بنویسی (مثلاً برش، متن، حذف زمینه، کیف‌فریم) یا بپرسی «چه ابزارهایی دارم؟»."
            return Reply(text, close.map { "«${it.first.title}» چیست؟" }.ifEmpty { chips }, null)
        }

        // Difference between two tools
        if (Lang.has(q, "فرق", "تفاوت", "مقایسه") && results.size >= 2 && results[1].second > 0.1) {
            val a = results[0].first
            val b = results[1].first
            memory.last = a
            return Reply("«${a.title}»:\n${a.answer}\n\n«${b.title}»:\n${b.answer}\n\nدر کوتاه: اولی برای «${a.title}» و دومی برای «${b.title}» است. اگر مراحل هرکدام را خواستی بپرس.",
                listOf("چطور از ${a.title} استفاده کنم؟", "چطور از ${b.title} استفاده کنم؟"), a)
        }

        val e = best.first
        val unsure = best.second < 0.22
        val how = Lang.has(q, "چطور", "چگونه", "چجوری", "چطوری", "چجور", "نحوه", "آموزش", "مراحل", "مرحله", "راهنما", "چه جوری")
        val where = Lang.has(q, "کجا", "کجاست", "کجاس", "پیدا")
        val what = Lang.has(q, "چیست", "چیه", "یعنی چی", "چه کاری", "به چه دردی", "کاربرد")
        val detail = Lang.has(q, "بیشتر", "مفصل", "کامل", "دقیق", "جزئیات", "کاربرد")
        val complaint = Lang.has(q, "کار نمیکنه", "کار نمی کنه", "نمیشه", "نمی شه", "مشکل", "خراب", "ایراد")
        val more = AssistantKnowledge.more[e.id].orEmpty()

        val text = buildString {
            if (complaint) append("متأسفم که مشکل پیش آمده. بیا یک بار مراحل درست «${e.title}» را با هم بررسی کنیم:\n\n")
            else if (unsure) append("فکر می‌کنم منظورت «${e.title}» باشد:\n\n")
            if (e.section != section && e.section != "all" && section != "chat") {
                append("این ابزار مربوط به بخش ${sectionName(e.section)} است، نه ${here}. ")
            }
            when {
                where && e.where.isNotEmpty() -> {
                    append("«${e.title}»: ${e.where}\n\n${e.answer}")
                }
                how || complaint || (e.steps.isNotEmpty() && !where && !what && !detail) -> {
                    append("«${e.title}»\n${e.answer}")
                    if (e.steps.isNotEmpty()) append("\n\nمراحل:\n" + e.steps.withIndex().joinToString("\n") { "${it.index + 1}. ${it.value}" })
                    else if (e.where.isNotEmpty()) append("\n\nجای ابزار: ${e.where}")
                    if (detail && more.isNotEmpty()) append("\n\n$more")
                }
                else -> {
                    append("«${e.title}»\n${e.answer}")
                    if (more.isNotEmpty()) append("\n\n$more")
                    if (e.where.isNotEmpty()) append("\n\nجای ابزار: ${e.where}")
                    if (detail && e.steps.isNotEmpty()) append("\n\nمراحل:\n" + e.steps.withIndex().joinToString("\n") { "${it.index + 1}. ${it.value}" })
                }
            }
            if (e.tip.isNotEmpty() && (how || what || detail || complaint)) append("\n\nنکته: ${e.tip}")
            if (unsure) {
                val alt = results.drop(1).take(2).filter { it.second > 0.1 && it.first.id != e.id }
                if (alt.isNotEmpty()) append("\n\nاگر منظورت چیز دیگری بود: " + alt.joinToString("، ") { it.first.title })
            }
        }
        memory.last = e
        val sug = ArrayList<String>()
        if (!how && e.steps.isNotEmpty()) sug.add("مراحل «${e.title}» را بگو")
        if (e.where.isNotEmpty() && !where) sug.add("«${e.title}» کجاست؟")
        e.related.mapNotNull { byId(it) }.forEach { sug.add("«${it.title}» چیست؟") }
        results.drop(1).take(2).filter { it.second > 0.12 && it.first.id != e.id }.forEach { sug.add("«${it.first.title}» چیست؟") }
        val polished = LocalModels.current?.takeIf { it.ready() }?.let { runCatching { it.rewrite(q, text, section) }.getOrNull() }
        return Reply(polished ?: text, sug.distinct().take(4).ifEmpty { chips }, e)
    }
}

object AssistantPrefs {
    fun companion(context: Context) = context.applicationContext.getSharedPreferences("creative_ai", Context.MODE_PRIVATE).getBoolean("companion", true)
    fun setCompanion(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences("creative_ai", Context.MODE_PRIVATE).edit().putBoolean("companion", on).apply()
    }
}

/** Saved conversations (small JSON file; shared by the full chat and the floating panel). */
object ChatStore {
    class Msg(val user: Boolean, val text: String, val time: Long)
    class Conv(val id: String, var title: String, val msgs: MutableList<Msg>, var updated: Long)

    val convs = ArrayList<Conv>()
    private var currentId = ""
    private var loaded = false
    private val io = Executors.newSingleThreadExecutor()
    val memory = Assistant.Memory()
    var dir: File = File("/")

    @Synchronized
    private fun ensure(context: Context) {
        if (loaded) return
        loaded = true
        dir = context.applicationContext.filesDir
        runCatching {
            val f = File(context.applicationContext.filesDir, "assistant.json")
            if (f.exists()) {
                val o = JSONObject(f.readText())
                currentId = o.optString("current")
                val a = o.getJSONArray("convs")
                for (i in 0 until a.length()) {
                    val c = a.getJSONObject(i)
                    val ms = ArrayList<Msg>()
                    val ma = c.getJSONArray("msgs")
                    for (j in 0 until ma.length()) {
                        val m = ma.getJSONObject(j)
                        ms.add(Msg(m.getBoolean("u"), m.getString("t"), m.optLong("d")))
                    }
                    convs.add(Conv(c.getString("id"), c.getString("title"), ms, c.optLong("up")))
                }
            }
        }
        if (convs.none { it.id == currentId }) {
            convs.add(0, Conv(System.nanoTime().toString(), "گفتگوی تازه", ArrayList(), System.currentTimeMillis()))
            currentId = convs[0].id
        }
    }

    @Synchronized
    fun current(context: Context): Conv {
        ensure(context)
        return convs.first { it.id == currentId }
    }

    @Synchronized
    fun add(context: Context, user: Boolean, text: String) {
        val c = current(context)
        c.msgs.add(Msg(user, text, System.currentTimeMillis()))
        c.updated = System.currentTimeMillis()
        if (user && c.title == "گفتگوی تازه") c.title = text.take(32)
        save(context)
    }

    @Synchronized
    fun newConversation(context: Context) {
        ensure(context)
        if (current(context).msgs.isEmpty()) return
        val c = Conv(System.nanoTime().toString(), "گفتگوی تازه", ArrayList(), System.currentTimeMillis())
        convs.add(0, c)
        currentId = c.id
        memory.last = null
        while (convs.size > 30) convs.removeAt(convs.size - 1)
        save(context)
    }

    @Synchronized
    fun clear(context: Context) {
        current(context).msgs.clear()
        current(context).title = "گفتگوی تازه"
        memory.last = null
        save(context)
    }

    @Synchronized
    fun select(context: Context, id: String) {
        ensure(context)
        if (convs.any { it.id == id }) currentId = id
        memory.last = null
        save(context)
    }

    @Synchronized
    fun deleteAll(context: Context) {
        ensure(context)
        convs.clear()
        loaded = true
        convs.add(Conv(System.nanoTime().toString(), "گفتگوی تازه", ArrayList(), System.currentTimeMillis()))
        currentId = convs[0].id
        memory.last = null
        save(context)
    }

    @Synchronized
    private fun save(context: Context) {
        val o = JSONObject()
        o.put("current", currentId)
        val a = JSONArray()
        for (c in convs) {
            val co = JSONObject()
            co.put("id", c.id); co.put("title", c.title); co.put("up", c.updated)
            val ma = JSONArray()
            for (m in c.msgs.takeLast(80)) ma.put(JSONObject().put("u", m.user).put("t", m.text).put("d", m.time))
            co.put("msgs", ma)
            a.put(co)
        }
        o.put("convs", a)
        val text = o.toString()
        val file = File(context.applicationContext.filesDir, "assistant.json")
        io.execute { runCatching { file.writeText(text) } }
    }
}
