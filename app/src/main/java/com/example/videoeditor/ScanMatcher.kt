package com.example.videoeditor

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.android.OpenCVLoader
import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.SIFT
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Stage 2 of the 3D scan: finds the points that the photos of one object share.
 * Each photo is matched with the few photos after it (and around the loop), so a turn around the object links up.
 * The result, [OUTPUT], lists the photos and the matched points of every pair that passes the geometry check.
 */
internal object ScanMatcher {
    const val OUTPUT = "matches.json"
    private const val TAG = "ScanMatcher"
    private const val MAX_SIDE = 1024
    private const val FEATURES = 1500
    private const val RATIO = 0.75
    private const val WINDOW = 3
    private const val MIN_MATCHES = 15
    private const val MAX_PHOTOS = 100

    private class Frame(val name: String, val width: Int, val height: Int, val scale: Double, val points: Array<Point>, val descriptors: Mat)

    /** Runs the matching for the photos in [dir] and writes [OUTPUT] there. Returns false when nothing could be done. */
    fun run(dir: File): Boolean {
        if (!OpenCVLoader.initLocal()) {
            Log.w(TAG, "OpenCV did not load")
            return false
        }
        val files = dir.listFiles { f -> f.extension.equals("jpg", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.take(MAX_PHOTOS)
            .orEmpty()
        if (files.size < 2) return false
        val sift = SIFT.create(FEATURES)
        val frames = files.mapNotNull { detect(it, sift) }
        sift.clear()
        if (frames.size < 2) return false

        val frameList = JSONArray()
        for (f in frames) {
            frameList.put(JSONObject().put("name", f.name).put("width", f.width).put("height", f.height).put("scale", f.scale))
        }
        val pairList = JSONArray()
        val seen = HashSet<Pair<Int, Int>>()
        for (i in frames.indices) for (k in 1..WINDOW) {
            val j = (i + k) % frames.size
            if (j == i || !seen.add(min(i, j) to max(i, j))) continue
            val inliers = matchPair(frames[i], frames[j]) ?: continue
            val points = JSONArray()
            for (p in inliers) {
                points.put(p.first.x).put(p.first.y).put(p.second.x).put(p.second.y)
            }
            pairList.put(JSONObject().put("a", i).put("b", j).put("count", inliers.size).put("points", points))
        }
        File(dir, OUTPUT).writeText(JSONObject().put("frames", frameList).put("pairs", pairList).toString())
        return pairList.length() > 0
    }

    /** Reads one photo in grey and at most [MAX_SIDE] pixels on its long side, and finds its points. */
    private fun detect(file: File, sift: SIFT): Frame? {
        val img = Imgcodecs.imread(file.absolutePath, Imgcodecs.IMREAD_GRAYSCALE)
        if (img.empty()) return null
        val scale = min(1.0, MAX_SIDE.toDouble() / max(img.cols(), img.rows()))
        if (scale < 1.0) Imgproc.resize(img, img, Size(), scale, scale, Imgproc.INTER_AREA)
        val kp = MatOfKeyPoint()
        val desc = Mat()
        sift.detectAndCompute(img, Mat(), kp, desc)
        if (desc.empty()) return null
        val points = kp.toArray().map { it.pt }.toTypedArray()
        return Frame(file.name, img.cols(), img.rows(), scale, points, desc)
    }

    /** Matched points of two photos that agree on one fundamental matrix (RANSAC). Null when there are too few. */
    private fun matchPair(a: Frame, b: Frame): List<Pair<Point, Point>>? {
        val matcher = BFMatcher(Core.NORM_L2)
        val knn = ArrayList<MatOfDMatch>()
        matcher.knnMatch(a.descriptors, b.descriptors, knn, 2)
        val src = ArrayList<Point>()
        val dst = ArrayList<Point>()
        for (m in knn) {
            val best = m.toArray()
            if (best.size < 2) continue
            // Lowe's ratio test: keep a match only when it is clearly better than the next candidate
            if (best[0].distance < RATIO * best[1].distance) {
                src.add(a.points[best[0].queryIdx])
                dst.add(b.points[best[0].trainIdx])
            }
        }
        if (src.size < MIN_MATCHES) return null
        val s = MatOfPoint2f(*src.toTypedArray())
        val d = MatOfPoint2f(*dst.toTypedArray())
        val mask = Mat()
        Calib3d.findFundamentalMat(s, d, Calib3d.FM_RANSAC, 3.0, 0.99, mask)
        if (mask.empty() || mask.rows() != src.size) return null
        val inliers = ArrayList<Pair<Point, Point>>()
        for (i in src.indices) {
            if (mask.get(i, 0)?.get(0)?.let { it != 0.0 } == true) inliers.add(src[i] to dst[i])
        }
        return if (inliers.size >= MIN_MATCHES) inliers else null
    }
}
