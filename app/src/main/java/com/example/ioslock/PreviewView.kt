package com.example.ioslock

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.format.DateFormat
import android.view.View
import android.view.animation.LinearInterpolator
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Same timing and layout numbers as the wallpaper itself.
private const val P_STAGGER = 80f
private const val P_DIGIT = 600f
private const val P_DATE = 450f
private const val P_LEAD = 180f
private const val P_TOTAL = 1000f
private const val P_HIDDEN = -1_000_000f
private const val P_DONE = 1_000_000f
private const val P_GAP = 0.15f
private const val P_COLON = 0.32f

private class PCell(val ch: Char, val x: Float, val w: Float, val path: Path?)

/** A small live copy of the lock screen, shown at the top of the app. Tap it to replay. */
class PreviewView(context: Context) : View(context) {

    private val scene = Scene()
    private val digitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scrim = Paint()
    private val clip = Path()
    private val dst = RectF()
    private val bounds = RectF()

    private var presetIndex = 0
    private var photo: Bitmap? = null
    private var elapsed = P_DONE
    private var animator: ValueAnimator? = null

    var animEnabled = true
    val usingPhoto: Boolean get() = photo != null

    private val startRunnable = Runnable {
        animator = ValueAnimator.ofFloat(P_LEAD, P_TOTAL).apply {
            duration = (P_TOTAL - P_LEAD).toLong()
            interpolator = LinearInterpolator()
            addUpdateListener {
                elapsed = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    elapsed = P_DONE
                    invalidate()
                }
            })
            start()
        }
    }

    fun refresh(prefs: SharedPreferences, photoFile: File) {
        presetIndex = prefs.getInt(Presets.KEY, 0)
        animEnabled = prefs.getBoolean(Presets.KEY_ANIM, true)
        photo = if (prefs.getInt(Presets.KEY_BG_MODE, 0) == 1 && photoFile.exists()) {
            BitmapFactory.decodeFile(photoFile.path)
        } else {
            null
        }
        invalidate()
    }

    fun setLook(index: Int) {
        presetIndex = index
        invalidate()
    }

    fun replay() {
        animator?.cancel()
        removeCallbacks(startRunnable)
        if (!animEnabled) {
            elapsed = P_DONE
            invalidate()
            return
        }
        elapsed = P_HIDDEN
        invalidate()
        postDelayed(startRunnable, 300)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        removeCallbacks(startRunnable)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clip.reset()
        clip.addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), w * 0.133f, w * 0.133f, Path.Direction.CW)
        scrim.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.argb(120, 0, 0, 0), Color.argb(40, 0, 0, 0),
            Shader.TileMode.CLAMP
        )
    }

    private fun ease(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.save()
        canvas.clipPath(clip)
        scene.update(w, h, presetIndex)
        val p = photo
        if (p != null) {
            dst.set(0f, 0f, w, h)
            canvas.drawBitmap(p, null, dst, photoPaint)
            canvas.drawRect(0f, 0f, w, h, scrim)
        } else {
            scene.drawSky(canvas)
        }
        drawClock(canvas, w, h)
        canvas.restore()
    }

    private fun drawClock(canvas: Canvas, w: Float, h: Float) {
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
        val text = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())

        var units = P_GAP * (text.length - 1)
        text.forEach { units += if (it == ':') P_COLON else 1f }
        val dw = w * 0.86f / units
        val dh = h * 0.40f
        val top = h * 0.105f

        val glass = LinearGradient(
            0f, top, 0f, top + dh,
            intArrayOf(
                Color.argb(150, 150, 160, 172),
                Color.argb(176, 170, 185, 195),
                Color.argb(246, 232, 242, 236)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        digitPaint.shader = glass
        dotPaint.shader = glass
        val stroke = TallDigits.strokeWidth(dw)
        digitPaint.strokeWidth = stroke
        datePaint.textSize = w * 0.05f

        val cells = ArrayList<PCell>()
        var x = -units * dw / 2f
        var inkLeft = Float.MAX_VALUE
        var inkRight = -Float.MAX_VALUE
        text.forEach { ch ->
            val cw = if (ch == ':') P_COLON * dw else dw
            val path = if (ch == ':') null else TallDigits.path(ch, x, top, dw, dh)
            val left: Float
            val right: Float
            if (path == null) {
                left = x
                right = x + cw
            } else {
                path.computeBounds(bounds, true)
                left = bounds.left - stroke / 2f + (if (ch == '1') stroke * 0.3f else 0f)
                right = bounds.right + stroke / 2f
            }
            inkLeft = minOf(inkLeft, left)
            inkRight = maxOf(inkRight, right)
            cells.add(PCell(ch, x, cw, path))
            x += cw + P_GAP * dw
        }
        val shift = -(inkLeft + inkRight) / 2f

        val pattern2 = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM")
        val dateText = SimpleDateFormat(pattern2, Locale.getDefault()).format(Date())
        val dateP = ease(elapsed / P_DATE)
        datePaint.alpha = (238 * dateP).toInt()
        canvas.drawText(dateText, w / 2f, h * 0.075f + (1f - dateP) * h * 0.012f, datePaint)

        canvas.save()
        canvas.translate(w / 2f + shift, 0f)
        cells.forEachIndexed { index, cell ->
            val p = ease((elapsed - index * P_STAGGER) / P_DIGIT)
            val alpha = (255 * p).toInt()
            digitPaint.alpha = alpha
            dotPaint.alpha = alpha
            val scale = 0.9f + 0.1f * p
            canvas.save()
            canvas.translate(0f, (1f - p) * dh * 0.10f)
            canvas.scale(scale, scale, cell.x + cell.w / 2f, top + dh)
            val path = cell.path
            if (path == null) {
                val r = cell.w / 2f
                canvas.drawCircle(cell.x + r, top + dh * 0.315f, r, dotPaint)
                canvas.drawCircle(cell.x + r, top + dh * 0.757f, r, dotPaint)
            } else {
                canvas.drawPath(path, digitPaint)
            }
            canvas.restore()
        }
        canvas.restore()
    }
}
