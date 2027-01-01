package com.example.videoeditor

import android.text.SpannableString
import android.text.Spanned
import android.text.style.DynamicDrawableSpan
import android.text.style.ImageSpan
import android.widget.TextView

/**
 * Buttons show an icon instead of words. The words stay as the long-press name and for screen readers.
 * A new action gets an icon in tools/icons.py and a line here.
 */
object IconLabels {
    private val DANGER = 0xFFFF6B88.toInt()

    private val icons: Map<String, Int> = mapOf(
        "خروجی" to R.drawable.ic_export,
        "اشتراک‌گذاری" to R.drawable.ic_share_out,
        "منو" to R.drawable.ic_home,
        "انصراف" to R.drawable.ic_close,
        "جاذبه" to R.drawable.ic_cgi_gravity,
        "تکسچر های آماده" to R.drawable.ic_cgi_textures,
        "کشیدن" to R.drawable.ic_cgi_pull,
        "فشردن" to R.drawable.ic_cgi_push,
        "صاف" to R.drawable.ic_cgi_smooth,
        "جابه‌جا" to R.drawable.ic_cgi_move,
        "نقطه‌زن فشردن" to R.drawable.ic_cgi_poke_in,
        "نقطه‌زن کشیدن" to R.drawable.ic_cgi_poke_out,
        "رنگ با قلم" to R.drawable.ic_cgi_paint,
        "آتش" to R.drawable.ic_cgi_fire,
        "فایل از گوشی" to R.drawable.ic_cgi_import_file,
        "لغو" to R.drawable.ic_close,
        "بستن" to R.drawable.ic_close,
        "بستن ✕" to R.drawable.ic_close,
        "تأیید ✓" to R.drawable.ic_check,
        "✓" to R.drawable.ic_check,
        "افزودن" to R.drawable.ic_add,
        "افزودن فونت" to R.drawable.ic_add,
        "اعمال برش" to R.drawable.ic_check,
        "حذف" to R.drawable.ic_delete,
        "پاک" to R.drawable.ic_clear,
        "پاک کردن" to R.drawable.ic_clear,
        "پاک کردن ردیابی" to R.drawable.ic_clear,
        "▶ پیش‌نمایش" to R.drawable.ic_play,
        "پخش این بازه" to R.drawable.ic_play,
        "از اول" to R.drawable.ic_reset,
        "خواندن دوباره" to R.drawable.ic_reset,
        "تشخیص ضرب" to R.drawable.ic_beat,
        "◀ قبلی" to R.drawable.ic_prev,
        "بعدی ▶" to R.drawable.ic_next,
        "قبلی" to R.drawable.ic_key_prev,
        "بعدی" to R.drawable.ic_key_next,
        "＋ ذخیره منحنی" to R.drawable.ic_save,
        "برداشتن استایل" to R.drawable.ic_style_off,
        "باز کردن صفحه انیمیشن‌ها ▸" to R.drawable.ic_animation,
        "＋ دلخواه" to R.drawable.ic_palette,
        "بدون عکس" to R.drawable.ic_photo_off,
        "خاموش کردن" to R.drawable.ic_power,
        "جدا کردن گروه" to R.drawable.ic_ungroup,
        "🔗 گروه کردن" to R.drawable.ic_group,
        // masks
        "بیضی" to R.drawable.ic_mask_oval,
        "مستطیل" to R.drawable.ic_mask_rect,
        "قلم آزاد" to R.drawable.ic_mask_free,
        "قلم نقطه‌ای" to R.drawable.ic_mask_points,
        "نام" to R.drawable.ic_edit,
        "◆ ثبت جا و اندازه" to R.drawable.ic_key_add,
        "حذف کلید اینجا" to R.drawable.ic_key_remove,
        // tabs
        "استایل" to R.drawable.ic_style,
        "فونت" to R.drawable.ic_font,
        "انیمیشن" to R.drawable.ic_animation,
        "تنظیمات" to R.drawable.ic_adjust,
        "تمپلیت" to R.drawable.ic_template,
        "شکل" to R.drawable.ic_shapes,
        "افکت" to R.drawable.ic_effect,
        "ردیابی" to R.drawable.ic_track,
        "اندازه" to R.drawable.ic_size,
        "رنگ" to R.drawable.ic_palette,
        "حاشیه" to R.drawable.ic_border,
        "بک‌گراند" to R.drawable.ic_background,
        "سایه" to R.drawable.ic_shadow,
        "ظاهر" to R.drawable.ic_adjust,
        "چپ" to R.drawable.ic_align_left,
        "وسط" to R.drawable.ic_align_center,
        "راست" to R.drawable.ic_align_right,
        // photo editor
        "‹ ابزارها" to R.drawable.ic_chevron,
        "تار" to R.drawable.ic_blur,
        "گرادیان" to R.drawable.ic_gradient,
        "گرادیان روشن ✓" to R.drawable.ic_gradient,
        "پر" to R.drawable.ic_fill,
        "توخالی" to R.drawable.ic_outline,
        "بدون" to R.drawable.ic_none,
        "بدون خط" to R.drawable.ic_none,
        "بدون حاشیه" to R.drawable.ic_none,
        "بدون سایه" to R.drawable.ic_none,
        "تشخیص نوشته‌ها" to R.drawable.ic_scan,
        "زبان‌ها" to R.drawable.ic_globe,
        "کلمه" to R.drawable.ic_sel_word,
        "خط" to R.drawable.ic_sel_line,
        "پاراگراف" to R.drawable.ic_sel_para,
        "انتخاب دستی" to R.drawable.ic_sel_box,
        "انتخاب دستی ✓" to R.drawable.ic_sel_box,
        "همه" to R.drawable.ic_sel_all,
        "ویرایش متن" to R.drawable.ic_edit,
        "ویرایش نوشته" to R.drawable.ic_edit,
        "برداشتن نوشته" to R.drawable.ic_text_off,
        "افزودن متن" to R.drawable.ic_text_add,
        "متن تازه" to R.drawable.ic_text_add,
        "دانلود" to R.drawable.ic_download,
        "وارد کردن فایل" to R.drawable.ic_import,
        "انتخاب عکس از گالری" to R.drawable.ic_photo
    )

    /** Shows the icon that stands for [label], or the words when there is none. */
    fun set(view: TextView, label: String, tint: Int = view.currentTextColor, size: Int = 22) {
        val icon = icons[label]
        if (icon == null) view.text = label
        else show(view, icon, label, if (label == "حذف") DANGER else tint, size)
    }

    /** Puts an icon on a text button; [after] is kept beside it, such as a count. */
    fun show(view: TextView, icon: Int, name: String, tint: Int = view.currentTextColor, size: Int = 22, after: String = "") {
        val picture = view.context.getDrawable(icon)!!.mutate()
        picture.setTint(tint)
        val px = (size * view.resources.displayMetrics.density).toInt()
        picture.setBounds(0, 0, px, px)
        view.text = SpannableString("\u00A0$after").apply {
            setSpan(ImageSpan(picture, DynamicDrawableSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.contentDescription = name
        view.tooltipText = name
    }
}
