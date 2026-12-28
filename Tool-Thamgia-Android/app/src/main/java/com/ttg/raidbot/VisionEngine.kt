package com.ttg.raidbot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class MatchResult(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val score: Double,
    val left: Int,
    val top: Int,
    val label: String,
    val greenRatio: Double,
)

data class NormalizedFrame(
    val bgr: Mat,
    val scaleBackX: Double,
    val scaleBackY: Double,
)

object VisionEngine {
    const val CANONICAL_W = 1080
    const val CANONICAL_H = 1920

    val JOIN_CHAT_SCALES = doubleArrayOf(0.75, 0.85, 0.92, 1.0, 1.08, 1.18, 1.35, 1.45, 1.50, 1.58, 1.68)
    val JOIN_ROOM_SCALES = doubleArrayOf(0.60, 0.70, 0.80, 0.90, 1.0, 1.10, 1.22, 1.35, 1.45, 1.50, 1.58, 1.68)
    val UI_SCALES = doubleArrayOf(0.75, 0.85, 0.93, 1.0, 1.08, 1.18, 1.35, 1.45, 1.50, 1.58, 1.68)

    fun bitmapToNormalizedBgr(bitmap: Bitmap): NormalizedFrame {
        val rgba = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        val bgr = Mat()
        Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
        rgba.release()

        val sw = bgr.cols()
        val sh = bgr.rows()
        val aspect = sw.toDouble() / max(1, sh).toDouble()
        if (sh > sw && aspect in 0.45..0.70 && (sw != CANONICAL_W || sh != CANONICAL_H)) {
            val resized = Mat()
            val interp = if (sw < CANONICAL_W) Imgproc.INTER_CUBIC else Imgproc.INTER_AREA
            Imgproc.resize(bgr, resized, Size(CANONICAL_W.toDouble(), CANONICAL_H.toDouble()), 0.0, 0.0, interp)
            bgr.release()
            return NormalizedFrame(
                bgr = resized,
                scaleBackX = sw.toDouble() / CANONICAL_W.toDouble(),
                scaleBackY = sh.toDouble() / CANONICAL_H.toDouble(),
            )
        }
        return NormalizedFrame(bgr = bgr, scaleBackX = 1.0, scaleBackY = 1.0)
    }

    fun loadTemplate(context: Context, filename: String): Mat? {
        // Prefer user-overridden template in app external/files dir if present
        val externalFile = File(context.filesDir, "templates/$filename")
        val bmp = if (externalFile.isFile) {
            BitmapFactory.decodeFile(externalFile.absolutePath)
        } else {
            try {
                context.assets.open("templates/$filename").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } catch (_: Exception) {
                null
            }
        } ?: return null

        val rgba = Mat()
        Utils.bitmapToMat(bmp, rgba)
        bmp.recycle()
        val bgr = Mat()
        Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
        rgba.release()
        return bgr
    }

    fun computeGreenRatio(bgr: Mat): Double {
        if (bgr.empty()) return 0.0
        val hsv = Mat()
        val mask = Mat()
        Imgproc.cvtColor(bgr, hsv, Imgproc.COLOR_BGR2HSV)
        Core.inRange(hsv, Scalar(30.0, 75.0, 95.0), Scalar(88.0, 255.0, 255.0), mask)
        val count = Core.countNonZero(mask).toDouble()
        val total = (mask.rows() * mask.cols()).toDouble().coerceAtLeast(1.0)
        hsv.release()
        mask.release()
        return count / total
    }

    fun computeGreenExcess(bgr: Mat): Double {
        if (bgr.empty()) return 0.0
        val channels = ArrayList<Mat>(3)
        Core.split(bgr, channels)
        val b = Mat(); val g = Mat(); val r = Mat()
        channels[0].convertTo(b, CvType.CV_16S)
        channels[1].convertTo(g, CvType.CV_16S)
        channels[2].convertTo(r, CvType.CV_16S)
        channels.forEach { it.release() }

        val maxRB = Mat()
        val excess = Mat()
        Core.max(r, b, maxRB)
        Core.subtract(g, maxRB, excess)
        val mean = Core.mean(excess).`val`[0]
        b.release(); g.release(); r.release(); maxRB.release(); excess.release()
        return mean
    }

    fun isVividGreenButton(bgrCrop: Mat, minGreenRatio: Double = 0.30, minExcess: Double = 28.0): Boolean {
        if (bgrCrop.empty()) return false
        val h = bgrCrop.rows()
        val w = bgrCrop.cols()
        val padY = max(1, (h * 0.12).toInt())
        val padX = max(1, (w * 0.05).toInt())
        val innerH = max(1, h - padY * 2)
        val innerW = max(1, w - padX * 2)
        if (padY + innerH > h || padX + innerW > w) return false
        val inner = bgrCrop.submat(Rect(padX, padY, innerW, innerH))
        val ratio = computeGreenRatio(inner)
        val excess = computeGreenExcess(inner)
        inner.release()
        return ratio >= minGreenRatio && excess >= minExcess
    }

    /**
     * Strict structural check for the bottom chat input bar:
     * 1. Pale grey/lavender input box ('Nhấn để nhập...')
     * 2. Purple emoji circle
     * 3. Green send circle
     */
    fun hasChatInputBar(screen: Mat): Boolean {
        if (screen.empty()) return false
        val sh = screen.rows()
        val sw = screen.cols()

        val by1 = (sh * 0.82).toInt()
        val by2 = (sh * 0.92).toInt()
        val bx1 = (sw * 0.18).toInt()
        val bx2 = (sw * 0.68).toInt()
        if (by2 <= by1 || bx2 <= bx1) return false

        val boxRoi = screen.submat(Rect(bx1, by1, bx2 - bx1, by2 - by1))
        val boxHsv = Mat()
        val boxMask = Mat()
        Imgproc.cvtColor(boxRoi, boxHsv, Imgproc.COLOR_BGR2HSV)
        Core.inRange(boxHsv, Scalar(0.0, 0.0, 155.0), Scalar(180.0, 65.0, 255.0), boxMask)
        val boxRatio = Core.countNonZero(boxMask).toDouble() / (boxMask.rows() * boxMask.cols()).toDouble().coerceAtLeast(1.0)
        boxRoi.release(); boxHsv.release(); boxMask.release()
        if (boxRatio < 0.55) return false

        val y1 = (sh * 0.80).toInt()
        val y2 = (sh * 0.94).toInt()
        val px1 = (sw * 0.65).toInt()
        val px2 = (sw * 0.86).toInt()
        val gx1 = (sw * 0.81).toInt()
        val gx2 = (sw * 0.99).toInt()
        if (y2 <= y1 || px2 <= px1 || gx2 <= gx1) return false

        val purpleRoi = screen.submat(Rect(px1, y1, px2 - px1, y2 - y1))
        val greenRoi = screen.submat(Rect(gx1, y1, gx2 - gx1, y2 - y1))
        val pHsv = Mat(); val gHsv = Mat()
        val pMask = Mat(); val gMask = Mat()
        Imgproc.cvtColor(purpleRoi, pHsv, Imgproc.COLOR_BGR2HSV)
        Imgproc.cvtColor(greenRoi, gHsv, Imgproc.COLOR_BGR2HSV)
        Core.inRange(pHsv, Scalar(120.0, 90.0, 90.0), Scalar(165.0, 255.0, 255.0), pMask)
        Core.inRange(gHsv, Scalar(30.0, 80.0, 100.0), Scalar(88.0, 255.0, 255.0), gMask)

        val pRatio = Core.countNonZero(pMask).toDouble() / (pMask.rows() * pMask.cols()).toDouble().coerceAtLeast(1.0)
        val gRatio = Core.countNonZero(gMask).toDouble() / (gMask.rows() * gMask.cols()).toDouble().coerceAtLeast(1.0)

        purpleRoi.release(); greenRoi.release()
        pHsv.release(); gHsv.release()
        pMask.release(); gMask.release()
        return pRatio >= 0.22 && gRatio >= 0.20
    }

    fun matchTemplateMultiScale(
        screen: Mat,
        template: Mat,
        threshold: Double,
        scales: DoubleArray,
        requireGreen: Boolean = false,
        minGreenRatio: Double = 0.30,
        searchRoi: Rect? = null,
        label: String = "",
    ): MatchResult? {
        if (screen.empty() || template.empty()) return null
        val sh = screen.rows()
        val sw = screen.cols()

        val roi = if (searchRoi != null) {
            val x1 = max(0, min(sw - 1, searchRoi.x))
            val y1 = max(0, min(sh - 1, searchRoi.y))
            val x2 = max(x1 + 1, min(sw, searchRoi.x + searchRoi.width))
            val y2 = max(y1 + 1, min(sh, searchRoi.y + searchRoi.height))
            Rect(x1, y1, x2 - x1, y2 - y1)
        } else {
            Rect(0, 0, sw, sh)
        }

        val region = screen.submat(roi)
        val rw = region.cols()
        val rh = region.rows()
        val tw0 = template.cols()
        val th0 = template.rows()

        val regionGray = Mat()
        val tplGray0 = Mat()
        Imgproc.cvtColor(region, regionGray, Imgproc.COLOR_BGR2GRAY)
        Imgproc.cvtColor(template, tplGray0, Imgproc.COLOR_BGR2GRAY)
        region.release()

        var best: MatchResult? = null

        for (scale in scales) {
            val tw = max(8, (tw0 * scale).roundToInt())
            val th = max(8, (th0 * scale).roundToInt())
            if (tw >= rw || th >= rh) continue

            val tplGray = if (abs(scale - 1.0) < 1e-3) {
                tplGray0.clone()
            } else {
                val resized = Mat()
                val interp = if (scale < 1.0) Imgproc.INTER_AREA else Imgproc.INTER_CUBIC
                Imgproc.resize(tplGray0, resized, Size(tw.toDouble(), th.toDouble()), 0.0, 0.0, interp)
                resized
            }

            val res = Mat()
            Imgproc.matchTemplate(regionGray, tplGray, res, Imgproc.TM_CCOEFF_NORMED)
            tplGray.release()

            if (!requireGreen) {
                val mm = Core.minMaxLoc(res)
                if (mm.maxVal >= threshold) {
                    val left = roi.x + mm.maxLoc.x.toInt()
                    val top = roi.y + mm.maxLoc.y.toInt()
                    val crop = screen.submat(Rect(left, top, tw, th))
                    val gr = computeGreenRatio(crop)
                    crop.release()
                    val cand = MatchResult(
                        x = left + tw / 2,
                        y = top + th / 2,
                        w = tw,
                        h = th,
                        score = mm.maxVal,
                        left = left,
                        top = top,
                        label = label,
                        greenRatio = gr,
                    )
                    if (best == null || cand.score > best.score) best = cand
                }
            } else {
                val rows = res.rows()
                val cols = res.cols()
                val data = FloatArray(rows * cols)
                res.get(0, 0, data)

                val hits = ArrayList<Triple<Int, Int, Float>>()
                for (r in 0 until rows) {
                    val rowOff = r * cols
                    for (c in 0 until cols) {
                        val v = data[rowOff + c]
                        if (v >= threshold) {
                            hits.add(Triple(c, r, v))
                        }
                    }
                }
                if (hits.isNotEmpty()) {
                    hits.sortByDescending { it.third }
                    val checked = ArrayList<Pair<Int, Int>>()
                    val limit = min(hits.size, 200)
                    for (i in 0 until limit) {
                        val (lx, ly, score) = hits[i]
                        if (checked.any { abs(lx - it.first) < tw * 0.5 && abs(ly - it.second) < th * 0.5 }) {
                            continue
                        }
                        checked.add(lx to ly)
                        val left = roi.x + lx
                        val top = roi.y + ly
                        val crop = screen.submat(Rect(left, top, tw, th))
                        val gr = computeGreenRatio(crop)
                        val isGreen = isVividGreenButton(crop, minGreenRatio = minGreenRatio)
                        crop.release()
                        if (isGreen) {
                            val cand = MatchResult(
                                x = left + tw / 2,
                                y = top + th / 2,
                                w = tw,
                                h = th,
                                score = score.toDouble(),
                                left = left,
                                top = top,
                                label = label,
                                greenRatio = gr,
                            )
                            if (best == null || cand.score > best.score) best = cand
                            break
                        }
                    }
                }
            }
            res.release()
        }

        regionGray.release()
        tplGray0.release()
        return best
    }
}
