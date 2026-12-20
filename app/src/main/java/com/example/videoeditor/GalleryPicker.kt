package com.example.videoeditor

import android.app.Dialog
import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** The pictures gallery of the app. Create it as a field of an activity, then call [open]. */
class GalleryPicker(private val activity: ComponentActivity) {
    private var pending: ((List<Uri>) -> Unit)? = null
    private var multiple = false

    private val fallback = activity.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) pending?.invoke(listOf(uri))
    }
    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) show()
        else fallback.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun permissions(): Array<String> =
        if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(android.Manifest.permission.READ_MEDIA_IMAGES)
        else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)

    fun open(several: Boolean = false, onPick: (List<Uri>) -> Unit) {
        pending = onPick
        multiple = several
        val ok = permissions().all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (ok) show() else permission.launch(permissions())
    }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
    private fun round(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }

    private class Item(val uri: Uri, val added: Long)

    private fun show() {
        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val items = ArrayList<Item>()
        val chosen = ArrayList<Item>()
        val thumbs = LruCache<Uri, Bitmap>(160)
        val loader = Executors.newFixedThreadPool(2)
        val ink = 0xFF07050B.toInt()
        val surface = 0xFF1C1428.toInt()
        val violet = 0xFF8E5CFF.toInt()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ink)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val head = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        head.addView(TextView(activity).apply { text = "گالری"; textSize = 18f; setTextColor(Color.WHITE) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(activity).apply {
            text = "بستن ✕"; textSize = 14f; setTextColor(Color.WHITE)
            background = round(surface, 18)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(head)
        val grid = GridView(activity).apply {
            numColumns = 3
            horizontalSpacing = dp(3)
            verticalSpacing = dp(3)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            selector = ColorDrawable(Color.TRANSPARENT)
        }
        val confirm = TextView(activity).apply {
            text = "افزودن"; textSize = 15f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = round(violet, 22)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener {
                val list = chosen.map { it.uri }
                dialog.dismiss()
                if (list.isNotEmpty()) pending?.invoke(list)
            }
        }
        fun updateConfirm() {
            confirm.visibility = if (multiple) View.VISIBLE else View.GONE
            confirm.text = if (chosen.isEmpty()) "افزودن" else "افزودن (${chosen.size})"
            confirm.alpha = if (chosen.isEmpty()) 0.4f else 1f
            confirm.isEnabled = chosen.isNotEmpty()
        }
        val side = activity.resources.displayMetrics.widthPixels / 3
        val adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(i: Int) = items[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val item = items[i]
                val cell = (old as? FrameLayout) ?: FrameLayout(activity).apply {
                    addView(ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(surface) },
                        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    addView(TextView(activity).apply { setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER },
                        FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.RIGHT).apply { setMargins(0, dp(4), dp(4), 0) })
                    layoutParams = AbsListView.LayoutParams(side, side)
                }
                val image = cell.getChildAt(0) as ImageView
                val mark = cell.getChildAt(1) as TextView
                image.tag = item.uri
                val cached = thumbs.get(item.uri)
                if (cached != null) image.setImageBitmap(cached) else {
                    image.setImageDrawable(null)
                    loader.execute {
                        val bitmap = runCatching { activity.contentResolver.loadThumbnail(item.uri, Size(240, 240), null) }.getOrNull()
                        if (bitmap != null) {
                            thumbs.put(item.uri, bitmap)
                            activity.runOnUiThread { if (image.tag == item.uri) image.setImageBitmap(bitmap) }
                        }
                    }
                }
                if (multiple) {
                    val order = chosen.indexOf(item)
                    mark.visibility = View.VISIBLE
                    mark.text = if (order >= 0) (order + 1).toString() else ""
                    mark.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        if (order >= 0) setColor(violet) else { setColor(0x55000000); setStroke(dp(2), Color.WHITE) }
                    }
                } else mark.visibility = View.GONE
                return cell
            }
        }
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, i, _ ->
            val item = items[i]
            if (multiple) {
                if (!chosen.remove(item)) chosen.add(item)
                adapter.notifyDataSetChanged()
                updateConfirm()
            } else {
                dialog.dismiss()
                pending?.invoke(listOf(item.uri))
            }
        }
        root.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(confirm, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(12), dp(6), dp(12), dp(10)) })
        updateConfirm()
        dialog.setContentView(root)
        dialog.setOnDismissListener { loader.shutdownNow() }
        dialog.show()
        thread {
            val found = ArrayList<Item>()
            runCatching {
                val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                activity.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED),
                    null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
                    var n = 0
                    while (c.moveToNext() && n++ < 800) found.add(Item(ContentUris.withAppendedId(collection, c.getLong(0)), c.getLong(1)))
                }
            }
            activity.runOnUiThread { items.addAll(found); adapter.notifyDataSetChanged() }
        }
    }
}
