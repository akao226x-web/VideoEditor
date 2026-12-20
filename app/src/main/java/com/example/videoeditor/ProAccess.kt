package com.example.videoeditor

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.util.Patterns
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** The Pro version: which things are locked, the dialog that tells how to get it, and the hidden activation. */
object Pro {
    private const val PREFS = "creative_pro"
    // SHA-256 of the activation word; the word itself is not kept in the app.
    private const val HASH = "b92fa82e572a3a15de192ea91ba68a746d0a131d70e29f9e86093f433d04bc89"
    const val CONTACT = "@sayan266"

    @Volatile var on = false
        private set
    private var loaded = false
    var onChange: (() -> Unit)? = null

    fun isPro(context: Context): Boolean {
        if (!loaded) {
            loaded = true
            on = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("pro", false)
        }
        return on
    }

    fun set(context: Context, value: Boolean) {
        loaded = true
        on = value
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("pro", value).apply()
        Accounts.rememberPro(context, value)
        onChange?.invoke()
    }

    // ---- what is locked ----
    /** Video effects (ids are positions in FX_NAMES). */
    val lockedFx: Set<Int> = setOf(
        3, 4, 5, 8, 9, 21, 22, 23, 24, 26, 27, 28, 29, 30, 31, 32, 33, 34, 37, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53
    )
    fun styleLocked(i: Int) = i >= 12          // text styles
    fun fontLocked(i: Int) = i >= 9            // fonts
    fun animLocked(k: Int) = k >= 8            // text entrance / exit animations
    fun motionLocked(k: Int) = k >= 9          // looping text motions
    fun photoEffectLocked(i: Int) = i >= 4     // photo effects
    val menuLocked = setOf("حذف بک‌گراند", "تعقیب سوژه")

    /** True when the user may go on; otherwise shows how to get Pro and returns false. */
    fun gate(context: Context): Boolean {
        if (isPro(context)) return true
        showInfo(context)
        return false
    }

    fun showInfo(context: Context) {
        AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (isPro(context)) "نسخه‌ی pro فعال است" else "نسخه‌ی pro")
            .setMessage(
                if (isPro(context)) "همه‌ی امکانات باز است."
                else "برای دریافت ورژن pro در تلگرام یا روبیکا به این ایدی پیام دهید\n\n$CONTACT"
            )
            .setPositiveButton("باشه", null)
            .apply {
                if (!isPro(context)) setNeutralButton("کپی ایدی") { _, _ ->
                    runCatching {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("id", CONTACT))
                    }
                }
            }
            .show()
    }

    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }

    /** The hidden activation word typed into the assistant. Returns true when it was the word (and turns Pro on). */
    fun tryCode(context: Context, text: String): Boolean {
        val n = text.trim().lowercase().replace(" ", "")
        if (n.length != 4 || sha(n) != HASH) return false
        set(context, true)
        return true
    }
}

/** Accounts kept on this phone: email, a chosen name, and what belongs to the account (Pro). */
object Accounts {
    class Account(val email: String, var name: String, var pro: Boolean)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("creative_account", Context.MODE_PRIVATE)

    private fun load(context: Context): MutableList<Account> {
        val list = ArrayList<Account>()
        runCatching {
            val a = JSONArray(prefs(context).getString("list", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                list.add(Account(o.getString("email"), o.getString("name"), o.optBoolean("pro")))
            }
        }
        return list
    }

    private fun save(context: Context, list: List<Account>, current: String?) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("email", it.email).put("name", it.name).put("pro", it.pro)) }
        prefs(context).edit().putString("list", a.toString()).putString("current", current ?: "").apply()
    }

    fun current(context: Context): Account? {
        val email = prefs(context).getString("current", "").orEmpty()
        return load(context).firstOrNull { it.email == email }
    }

    fun rememberPro(context: Context, value: Boolean) {
        val me = current(context) ?: return
        val list = load(context)
        list.firstOrNull { it.email == me.email }?.pro = value
        save(context, list, me.email)
    }

    private fun input(context: Context, hint: String, type: Int): EditText = EditText(context).apply {
        this.hint = hint
        setHintTextColor(0x88FFFFFF.toInt())
        setTextColor(Color.WHITE)
        inputType = type
        setSingleLine()
        gravity = Gravity.START
    }

    private fun box(context: Context, view: android.view.View): LinearLayout = LinearLayout(context).apply {
        val d = context.resources.displayMetrics.density
        setPadding((22 * d).toInt(), (8 * d).toInt(), (22 * d).toInt(), 0)
        addView(view, LinearLayout.LayoutParams(-1, -2))
    }

    private fun dialog(context: Context) = AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    /** Create an account / sign in. [done] runs after anything changed. */
    fun show(context: Context, done: () -> Unit) {
        val me = current(context)
        if (me != null) {
            dialog(context)
                .setTitle(me.name)
                .setMessage(me.email + if (Pro.isPro(context)) "\n\nنسخه‌ی pro فعال است" else "")
                .setPositiveButton("بستن", null)
                .setNegativeButton("خروج از حساب") { _, _ ->
                    save(context, load(context), null)
                    done()
                }
                .show()
            return
        }
        askEmail(context, done)
    }

    private fun askEmail(context: Context, done: () -> Unit) {
        val field = input(context, "ایمیل", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        field.textDirection = android.view.View.TEXT_DIRECTION_LTR
        val d = dialog(context).setTitle("ایمیل خودت را وارد کن").setView(box(context, field))
            .setPositiveButton("ادامه", null).setNegativeButton("انصراف", null).create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val email = field.text.toString().trim().lowercase()
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                field.error = "ایمیل درست نیست"
                return@setOnClickListener
            }
            val list = load(context)
            val old = list.firstOrNull { it.email == email }
            d.dismiss()
            if (old != null) {
                // Signing in again: the saved data (like Pro) comes back
                save(context, list, old.email)
                if (old.pro) Pro.set(context, true)
                UserMemory.remember(old.name)
                done()
            } else askName(context, email, done)
        }
    }

    private fun askName(context: Context, email: String, done: () -> Unit) {
        val field = input(context, "اسم", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val d = dialog(context).setTitle("یک اسم برای خودت انتخاب کن").setView(box(context, field))
            .setPositiveButton("ساخت حساب", null).setNegativeButton("انصراف", null).create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = field.text.toString().trim()
            if (name.length !in 2..20) {
                field.error = "اسم باید بین ۲ تا ۲۰ حرف باشد"
                return@setOnClickListener
            }
            val list = load(context)
            list.add(Account(email, name, Pro.isPro(context)))
            save(context, list, email)
            UserMemory.remember(name)
            d.dismiss()
            done()
        }
    }
}
