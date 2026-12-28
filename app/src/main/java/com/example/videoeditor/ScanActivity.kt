package com.example.videoeditor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Takes the photos of one object from all sides for a 3D scan. The photos go into one folder for this scan.
 * When the scan is finished, the folder and the number of photos are returned to the caller.
 */
class ScanActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_DIR = "scan_dir"
        const val EXTRA_COUNT = "scan_count"
    }

    private var capture: ImageCapture? = null
    private val shots = ArrayList<File>()
    private lateinit var previewView: PreviewView
    private lateinit var counter: TextView
    private lateinit var dir: File

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dir = File(getExternalFilesDir(null) ?: filesDir, "scans/${System.currentTimeMillis()}").apply { mkdirs() }

        previewView = PreviewView(this)
        counter = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            text = "0"
        }
        val shoot = ImageView(this).apply {
            setImageResource(R.drawable.ic_cgi_scan_shoot)
            setColorFilter(Color.WHITE)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF8E5CFF.toInt()) }
            contentDescription = "عکس گرفتن"
            setOnClickListener { shoot() }
        }
        val done = ImageView(this).apply {
            setImageResource(R.drawable.ic_check)
            setColorFilter(Color.WHITE)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF2A2A2A.toInt()) }
            contentDescription = "پایان اسکن"
            setOnClickListener { finishScan() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(20))
            addView(counter, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(shoot, LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginStart = dp(24); marginEnd = dp(24) })
            addView(done, LinearLayout.LayoutParams(dp(56), dp(56)))
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(previewView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        setContentView(root)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val cap = ImageCapture.Builder().build()
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, cap)
            capture = cap
        }, ContextCompat.getMainExecutor(this))
    }

    private fun shoot() {
        val cap = capture ?: return
        val file = File(dir, "%03d.jpg".format(shots.size + 1))
        cap.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    shots.add(file)
                    counter.text = shots.size.toString()
                }

                override fun onError(exc: ImageCaptureException) {
                    file.delete()
                }
            }
        )
    }

    private fun finishScan() {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_DIR, dir.absolutePath).putExtra(EXTRA_COUNT, shots.size))
        finish()
    }
}
