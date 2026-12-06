package com.chunlong.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * 左侧悬浮箭头（半透明 + 外发光，即方案 K）。
 *
 * 造型：26×58dp 的胶囊，一半在屏幕外 → 看起来就是贴边的一个 D 形小把手；
 * 底色 #2B2118 约 55% 透明，外圈一层白色柔光，中间一个白色箭头。
 *
 * 交互：点一下 = 唤出/收起菜单；按住上下拖 = 改位置（松手记住）。
 */
class EdgeHandleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    var onClick: (() -> Unit)? = null
    var onDragEnd: ((Float) -> Unit)? = null

    private val d = resources.displayMetrics.density

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * d
        color = Color.argb(70, 255, 255, 255)
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    private val bodyRect = RectF()
    private val arrowPath = Path()

    private var downRawY = 0f
    private var startTrans = 0f
    private var dragging = false
    private val touchSlop = 6f * d

    init {
        alpha = IDLE_ALPHA
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 胶囊正好跨在屏幕左沿：左半在屏幕外（会被父布局裁掉）
        val cy = h / 2f
        val halfW = 13f * d
        val halfH = 29f * d
        bodyRect.set(-halfW, cy - halfH, halfW, cy + halfH)

        glowPaint.shader = RadialGradient(
            halfW * 0.6f, cy, 34f * d,
            intArrayOf(Color.argb(95, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        bodyPaint.color = Color.argb(152, 43, 33, 24)

        // 白色箭头 ›
        val ax = halfW * 0.55f
        val s = 4.6f * d
        arrowPath.reset()
        arrowPath.moveTo(ax - s * 0.45f, cy - s)
        arrowPath.lineTo(ax + s * 0.5f, cy)
        arrowPath.lineTo(ax - s * 0.45f, cy + s)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 外发光
        canvas.drawCircle(bodyRect.width() * 0.3f, height / 2f, 34f * d, glowPaint)
        // 胶囊
        canvas.drawRoundRect(bodyRect, 13f * d, 13f * d, bodyPaint)
        canvas.drawRoundRect(bodyRect, 13f * d, 13f * d, borderPaint)
        // 箭头
        canvas.drawPath(arrowPath, arrowPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawY = event.rawY
                startTrans = translationY
                dragging = false
                animate().alpha(1f).setDuration(120).start()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - downRawY
                if (!dragging && abs(dy) > touchSlop) dragging = true
                if (dragging) {
                    val parentH = (parent as? View)?.height ?: return true
                    val max = (parentH - height).coerceAtLeast(0).toFloat()
                    translationY = (startTrans + dy).coerceIn(0f, max)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    onDragEnd?.invoke(translationY)
                } else {
                    performClick()
                }
                dragging = false
                animate().alpha(IDLE_ALPHA).setDuration(200).start()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        onClick?.invoke()
        return true
    }

    companion object {
        private const val IDLE_ALPHA = 0.92f
    }
}
