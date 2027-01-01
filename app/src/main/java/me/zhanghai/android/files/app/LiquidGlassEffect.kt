/*
 * Copyright (c) 2026 OpenManager Mod
 * Licensed under GPL-3.0-or-later.
 */
package me.zhanghai.android.files.app

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * Frosted-glass surfaces for the whole activity.
 *
 * A small, down-scaled copy of the screen is captured with the glass surfaces temporarily hidden.
 * The capture is blurred on the CPU and drawn back through each surface's rounded outline. This
 * provides a real backdrop blur on Android 6+ instead of merely tinting an opaque card.
 */
object LiquidGlassEffect {
    private val sessions = WeakHashMap<View, Session>()

    private val surfaceNames = setOf(
        "Toolbar", "MaterialToolbar", "MaterialCardView", "NavigationView",
        "BottomNavigationView", "TabLayout", "AppBarLayout", "Chip"
    )

    fun apply(root: View, enabled: Boolean) {
        if (!enabled) {
            clear(root)
            return
        }
        val session = sessions[root] ?: Session(root).also { sessions[root] = it }
        session.refreshSurfaces()
    }

    /** Restores surfaces and drops the view-tree listener when an activity is destroyed. */
    fun clear(root: View) {
        sessions.remove(root)?.close()
    }

    private data class OriginalState(
        val background: Drawable?,
        val tint: ColorStateList?,
        val tintMode: PorterDuff.Mode?,
        val elevation: Float,
        val clipToOutline: Boolean
    )

    private class Session(private val root: View) : ViewTreeObserver.OnPreDrawListener {
        private val originals = WeakHashMap<View, OriginalState>()
        private val surfaces = ArrayList<View>()
        private var lastCapture = 0L
        private var backdrop: Bitmap? = null
        private var closed = false

        init {
            root.viewTreeObserver.addOnPreDrawListener(this)
        }

        fun refreshSurfaces() {
            if (closed) return
            val found = ArrayList<View>()
            visit(root) { view ->
                if (view !== root && view.javaClass.simpleName in surfaceNames &&
                    view.width > 0 && view.height > 0 && view.isShown
                ) {
                    found.add(view)
                }
            }
            val removed = surfaces.filter { it !in found }
            for (view in removed) restoreSurface(view)
            surfaces.removeAll(removed.toSet())
            for (view in found) {
                if (view !in surfaces) {
                    prepareSurface(view)
                    surfaces.add(view)
                }
            }
        }

        private fun prepareSurface(view: View) {
            if (originals.containsKey(view)) return
            originals[view] = OriginalState(
                background = view.background,
                tint = view.backgroundTintList,
                tintMode = view.backgroundTintMode,
                elevation = view.elevation,
                clipToOutline = view.clipToOutline
            )
            val density = view.resources.displayMetrics.density
            val radius = when {
                view.javaClass.simpleName == "Chip" -> 18f * density
                view.javaClass.simpleName == "MaterialCardView" -> 16f * density
                else -> 10f * density
            }
            view.backgroundTintList = null
            view.background = GlassDrawable(radius, density, isDark(view))
            view.clipToOutline = true
            view.elevation = max(view.elevation, 3f * density)
        }

        override fun onPreDraw(): Boolean {
            if (closed || !root.isAttachedToWindow || root.width <= 0 || root.height <= 0) return true
            val now = SystemClock.uptimeMillis()
            if (now - lastCapture < CAPTURE_INTERVAL_MS) return true
            refreshSurfaces()
            if (surfaces.isEmpty()) return true
            lastCapture = now
            captureBackdrop()
            return true
        }

        private fun captureBackdrop() {
            val scale = min(1f, MAX_CAPTURE_DIMENSION.toFloat() / max(root.width, root.height))
            val width = max(1, (root.width * scale).toInt())
            val height = max(1, (root.height * scale).toInt())
            val raw = try {
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                return
            }
            val alpha = FloatArray(surfaces.size)
            for (i in surfaces.indices) {
                val view = surfaces[i]
                alpha[i] = view.alpha
                view.alpha = 0f
            }
            try {
                val canvas = Canvas(raw)
                canvas.scale(scale, scale)
                root.draw(canvas)
            } catch (_: Throwable) {
                raw.recycle()
                return
            } finally {
                for (i in surfaces.indices) {
                    if (i < alpha.size) surfaces[i].alpha = alpha[i]
                }
            }

            val blurred = try {
                blur(raw)
            } catch (_: OutOfMemoryError) {
                raw
            }
            if (blurred !== raw) raw.recycle()
            val previous = backdrop
            backdrop = blurred

            val rootLocation = IntArray(2)
            root.getLocationOnScreen(rootLocation)
            for (view in surfaces) {
                val glass = view.background as? GlassDrawable ?: continue
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                val left = ((location[0] - rootLocation[0]) * scale).toInt()
                val top = ((location[1] - rootLocation[1]) * scale).toInt()
                val right = ((location[0] - rootLocation[0] + view.width) * scale).toInt()
                val bottom = ((location[1] - rootLocation[1] + view.height) * scale).toInt()
                val source = Rect(
                    left.coerceIn(0, blurred.width - 1),
                    top.coerceIn(0, blurred.height - 1),
                    right.coerceIn(1, blurred.width),
                    bottom.coerceIn(1, blurred.height)
                )
                if (source.width() > 0 && source.height() > 0) glass.setBackdrop(blurred, source)
            }
            if (previous != null && previous !== blurred && !previous.isRecycled) previous.recycle()
        }

        private fun restoreSurface(view: View) {
            val original = originals.remove(view) ?: return
            view.background = original.background
            view.backgroundTintList = original.tint
            view.backgroundTintMode = original.tintMode
            view.elevation = original.elevation
            view.clipToOutline = original.clipToOutline
        }

        fun close() {
            if (closed) return
            closed = true
            if (root.viewTreeObserver.isAlive) {
                root.viewTreeObserver.removeOnPreDrawListener(this)
            }
            surfaces.toList().forEach(::restoreSurface)
            surfaces.clear()
            backdrop?.let { if (!it.isRecycled) it.recycle() }
            backdrop = null
        }
    }

    private class GlassDrawable(
        private val radius: Float,
        private val density: Float,
        private val dark: Boolean
    ) : Drawable() {
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
        }
        private val rectF = RectF()
        private val path = Path()
        private var image: Bitmap? = null
        private var source: Rect? = null
        private var alpha = 255
        private var filter: ColorFilter? = null

        fun setBackdrop(bitmap: Bitmap, sourceRect: Rect) {
            image = bitmap
            source = Rect(sourceRect)
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val bounds = bounds
            if (bounds.isEmpty) return
            rectF.set(bounds)
            path.reset()
            path.addRoundRect(rectF, radius, radius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(path)

            val bitmap = image
            val src = source
            if (bitmap != null && !bitmap.isRecycled && src != null) {
                canvas.drawBitmap(bitmap, src, rectF, bitmapPaint)
            } else {
                canvas.drawColor(if (dark) Color.rgb(36, 42, 56) else Color.rgb(238, 244, 250))
            }

            fillPaint.color = if (dark) Color.argb(92, 22, 29, 43) else Color.argb(88, 255, 255, 255)
            fillPaint.alpha = alpha
            fillPaint.colorFilter = filter
            canvas.drawRoundRect(rectF, radius, radius, fillPaint)

            shinePaint.shader = LinearGradient(
                0f, rectF.top, 0f, rectF.bottom,
                if (dark) intArrayOf(Color.argb(68, 255, 255, 255), Color.argb(8, 255, 255, 255), Color.argb(18, 0, 0, 0))
                else intArrayOf(Color.argb(132, 255, 255, 255), Color.argb(24, 255, 255, 255), Color.argb(18, 40, 64, 88)),
                null,
                Shader.TileMode.CLAMP
            )
            shinePaint.alpha = alpha
            shinePaint.colorFilter = filter
            canvas.drawRoundRect(rectF, radius, radius, shinePaint)
            shinePaint.shader = null

            strokePaint.color = if (dark) Color.argb(92, 255, 255, 255) else Color.argb(176, 255, 255, 255)
            strokePaint.alpha = alpha
            strokePaint.colorFilter = filter
            val inset = density * 0.5f
            rectF.inset(inset, inset)
            canvas.drawRoundRect(rectF, radius, radius, strokePaint)
            canvas.restore()
        }

        override fun setAlpha(value: Int) {
            alpha = value.coerceIn(0, 255)
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            filter = colorFilter
            invalidateSelf()
        }

        @Suppress("DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun isDark(view: View): Boolean =
        (view.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private inline fun visit(view: View, action: (View) -> Unit) {
        action(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) visit(view.getChildAt(index), action)
        }
    }

    private fun blur(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val source = IntArray(width * height)
        bitmap.getPixels(source, 0, width, 0, 0, width, height)
        var current = source
        var spare = IntArray(source.size)
        val horizontal = IntArray(source.size)
        val radius = max(4, min(9, max(width, height) / 55))
        repeat(2) {
            blurPass(current, horizontal, width, height, radius, horizontal = true)
            blurPass(horizontal, spare, width, height, radius, horizontal = false)
            val old = current
            current = spare
            spare = old
        }
        return Bitmap.createBitmap(current, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun blurPass(
        input: IntArray,
        output: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        horizontal: Boolean
    ) {
        val outerCount = if (horizontal) height else width
        val innerCount = if (horizontal) width else height
        val divisor = radius * 2 + 1
        for (outer in 0 until outerCount) {
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (offset in -radius..radius) {
                val p = if (horizontal) outer * width + offset.coerceIn(0, width - 1)
                    else offset.coerceIn(0, height - 1) * width + outer
                val color = input[p]
                a += color ushr 24
                r += (color ushr 16) and 0xFF
                g += (color ushr 8) and 0xFF
                b += color and 0xFF
            }
            for (inner in 0 until innerCount) {
                val p = if (horizontal) outer * width + inner else inner * width + outer
                output[p] = ((a / divisor) shl 24) or
                    ((r / divisor) shl 16) or ((g / divisor) shl 8) or (b / divisor)

                val removeIndex = if (horizontal) {
                    outer * width + (inner - radius).coerceIn(0, width - 1)
                } else {
                    (inner - radius).coerceIn(0, height - 1) * width + outer
                }
                val addIndex = if (horizontal) {
                    outer * width + (inner + radius + 1).coerceIn(0, width - 1)
                } else {
                    (inner + radius + 1).coerceIn(0, height - 1) * width + outer
                }
                val remove = input[removeIndex]
                val add = input[addIndex]
                a += (add ushr 24) - (remove ushr 24)
                r += ((add ushr 16) and 0xFF) - ((remove ushr 16) and 0xFF)
                g += ((add ushr 8) and 0xFF) - ((remove ushr 8) and 0xFF)
                b += (add and 0xFF) - (remove and 0xFF)
            }
        }
    }

    private const val MAX_CAPTURE_DIMENSION = 480
    private const val CAPTURE_INTERVAL_MS = 200L
}
