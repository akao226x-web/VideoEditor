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
    class Memory(var last: Knowledge? = null)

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
        "home" -> "صفحه‌ی اصلی"
        "video" -> "ویرایش ویدیو"
        "photo" -> "ویرایش عکس"
        else -> "Creative"
    }

    fun starters(section: String): List<String> = when (section) {
        "video" -> listOf("چطور ویدیو را برش بدهم؟", "حذف بک‌گراند چطور است؟", "کیف‌فریم چیست؟", "چطور خروجی بگیرم؟")
        "photo" -> listOf("چطور بک‌گراند عکس را حذف کنم؟", "شکل‌ها چه کاری می‌کنند؟", "چطور متن اضافه کنم؟", "چه ابزارهایی دارم؟")
        "home" -> listOf("چطور پروژه‌ی تازه شروع کنم؟", "ویرایش عکس کجاست؟", "تو چه کارهایی بلدی؟")
        else -> listOf("تو چه کارهایی بلدی؟", "چطور ویدیو را برش بدهم؟", "چطور بک‌گراند عکس را حذف کنم؟")
    }

    private fun search(query: String, section: String): List<Pair<Knowledge, Double>> {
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

    fun reply(question: String, section: String, memory: Memory): Reply {
        val q = question.trim()
        val here = sectionName(section)
        val chips = starters(section)

        // Small talk
        val short = Lang.normalize(q).split(' ').size <= 4
        if (short && Lang.has(q, "سلام", "درود", "وقت بخیر", "hello")) {
            return Reply("سلام! من دستیار Creative هستم. " +
                (if (section == "chat") "هر چیزی درباره‌ی ابزارهای برنامه می‌خوای بپرس." else "الان توی بخش $here هستی؛ هر چیزی درباره‌ی ابزارهای همین‌جا می‌خوای بپرس."), chips, null)
        }
        if (short && Lang.has(q, "ممنون", "مرسی", "تشکر", "دمت گرم", "thanks", "مچکر")) {
            return Reply("خواهش می‌کنم! اگه سؤال دیگه‌ای داری بپرس.", chips, null)
        }
        if (Lang.has(q, "کی هستی", "اسمت", "چه کارهایی بلدی", "چیکار میکنی", "چه کار میکنی", "چه کمکی", "میتونی چیکار", "چی بلدی")) {
            return Reply("من دستیار هوشمند Creative هستم و بدون اینترنت کار می‌کنم. ابزارهای ویرایش ویدیو و عکس رو می‌شناسم و می‌تونم مرحله‌به‌مرحله راهنمایی‌ات کنم. چون می‌دونم الان کجای برنامه‌ای، جواب‌ها رو برای همون بخش انتخاب می‌کنم.", chips, null)
        }

        // Follow-up on the last answer
        if (memory.last != null && Lang.has(q, "بعدش", "بعد چی", "ادامه", "بیشتر", "مثال", "نکته", "دیگه چی")) {
            val e = memory.last!!
            val rel = e.related.mapNotNull { byId(it) }
            val text = buildString {
                if (e.tip.isNotEmpty()) append("نکته: ${e.tip}\n")
                if (rel.isNotEmpty()) append((if (isEmpty()) "" else "\n") + "ابزارهای مرتبط: " + rel.joinToString("، ") { it.title })
                if (isEmpty()) append("درباره‌ی «${e.title}» همین‌قدر می‌دونم. می‌تونی از یک ابزار دیگه بپرسی.")
            }
            return Reply(text, rel.map { "چطور از ${it.title} استفاده کنم؟" }.ifEmpty { chips }.take(4), e)
        }

        // Listing the tools
        if (Lang.has(q, "چه ابزار", "لیست", "فهرست", "چه قابلیت", "امکانات", "چی داره", "چه امکان", "قابلیتها", "ابزارها")) {
            val list = AssistantKnowledge.all.filter { it.section == (if (section == "chat" || section == "home") "video" else section) }
            val name = sectionName(if (section == "chat" || section == "home") "video" else section)
            return Reply("ابزارهای $name:\n" + list.joinToString("، ") { it.title } + "\n\nاز هرکدوم بپرسی، توضیح و مراحلش رو می‌گم.",
                list.take(4).map { "«${it.title}» چیست؟" }, null)
        }

        val results = search(q, section)
        val best = results.firstOrNull()
        if (best == null || best.second < 0.1) {
            return Reply("متوجه نشدم دقیقاً کدوم ابزار یا کار رو می‌گی. می‌تونی اسم ابزار رو بگی (مثلاً برش، متن، حذف زمینه) یا بپرسی «چه ابزارهایی دارم؟».", chips, null)
        }
        val e = best.first
        val unsure = best.second < 0.22
        val how = Lang.has(q, "چطور", "چگونه", "چجوری", "چطوری", "چجور", "نحوه", "آموزش", "مراحل", "مرحله", "راهنما", "چه جوری")
        val where = Lang.has(q, "کجا", "کجاست", "کجاس", "پیدا")
        val what = Lang.has(q, "چیست", "چیه", "یعنی چی", "چه کاری", "به چه دردی", "فرق")

        val text = buildString {
            if (unsure) append("فکر می‌کنم منظورت «${e.title}» باشه:\n\n")
            if (e.section != section && e.section != "all" && section != "chat") {
                append("این مربوط به بخش ${sectionName(e.section)} است، نه ${here}. ")
            }
            when {
                where && e.where.isNotEmpty() -> append("«${e.title}»: ${e.where}\n\n${e.answer}")
                what -> append("«${e.title}»\n${e.answer}" + if (e.where.isNotEmpty()) "\n\nجای ابزار: ${e.where}" else "")
                how || e.steps.isNotEmpty() && !where -> {
                    append("«${e.title}»\n${e.answer}")
                    if (e.steps.isNotEmpty()) {
                        append("\n\nمراحل:\n")
                        append(e.steps.withIndex().joinToString("\n") { "${it.index + 1}. ${it.value}" })
                    }
                    if (e.where.isNotEmpty() && e.steps.isEmpty()) append("\n\nجای ابزار: ${e.where}")
                }
                else -> append("«${e.title}»\n${e.answer}")
            }
            if (e.tip.isNotEmpty() && (how || what)) append("\n\nنکته: ${e.tip}")
        }
        memory.last = e
        val sug = ArrayList<String>()
        if (!how && e.steps.isNotEmpty()) sug.add("مراحل «${e.title}» را بگو")
        if (e.where.isNotEmpty() && !where) sug.add("«${e.title}» کجاست؟")
        e.related.mapNotNull { byId(it) }.forEach { sug.add("«${it.title}» چیست؟") }
        results.drop(1).take(2).filter { it.second > 0.12 && it.first.id != e.id }.forEach { sug.add("«${it.first.title}» چیست؟") }
        val draft = text
        val polished = LocalModels.current?.takeIf { it.ready() }?.let { runCatching { it.rewrite(q, draft, section) }.getOrNull() }
        return Reply(polished ?: draft, sug.distinct().take(4).ifEmpty { chips }, e)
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

    @Synchronized
    private fun ensure(context: Context) {
        if (loaded) return
        loaded = true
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
