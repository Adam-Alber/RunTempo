package com.runtempo.android.audio

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Salt Player 风格桌面悬浮歌词服务：
 * - 可拖拽、可锁定位置、半透明圆角深色胶囊外观
 * - 主歌词 + 可选译文双行显示
 * - 直接通过弱引用刷新文本，避免广播开销
 * - 所有 WindowManager 操作安全包裹 runCatching
 */
class FloatingLyricsService : Service() {

    companion object {
        const val ACTION_UPDATE = "com.runtempo.android.action.UPDATE_LYRIC"
        const val ACTION_STOP = "com.runtempo.android.action.STOP_LYRIC"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_TRANSLATION = "translation"

        @Volatile
        var isRunning: Boolean = false
            private set

        private var activeRef: WeakReference<FloatingLyricsService>? = null

        @Volatile
        private var lastText: String = ""

        @Volatile
        private var lastTranslation: String = ""

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            runCatching {
                context.startService(Intent(context, FloatingLyricsService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, FloatingLyricsService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
            activeRef?.get()?.stopSelf()
        }

        fun updateLyric(context: Context, text: String, translation: String = "") {
            lastText = text
            lastTranslation = translation
            val live = activeRef?.get()
            if (live != null && isRunning) {
                live.applyLyricOnMain(text, translation)
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var primaryTextView: TextView? = null
    private var translationTextView: TextView? = null
    private var lockButton: ImageButton? = null

    private var isLocked = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        activeRef = WeakReference(this)
        isRunning = true
        createOverlayView()
        applyLyricOnMain(lastText, lastTranslation)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val text = intent.getStringExtra(EXTRA_TEXT) ?: ""
                val translation = intent.getStringExtra(EXTRA_TRANSLATION) ?: ""
                lastText = text
                lastTranslation = translation
                applyLyricOnMain(text, translation)
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        clampOverlayPosition()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        removeOverlayView()
        if (activeRef?.get() === this) {
            activeRef = null
        }
        isRunning = false
        super.onDestroy()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayView() {
        val wm = windowManager ?: return
        val metrics = getScreenBounds()
        val widthPx = (metrics.first * 0.88f).toInt().coerceIn(dp(220), dp(420))

        val params = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ((metrics.first - widthPx) / 2).coerceAtLeast(0)
            y = (metrics.second * 0.12f).toInt().coerceAtLeast(dp(24))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(8), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#CC101520"))
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#2EFFFFFF"))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = dp(8).toFloat()
            }
        }

        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }

        val primary = TextView(this).apply {
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.START
            setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#AA000000"))
        }

        val secondary = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.START
            visibility = View.GONE
            setPadding(0, dp(2), 0, 0)
            setShadowLayer(3f, 0f, 1f, Color.parseColor("#99000000"))
        }

        textColumn.addView(primary)
        textColumn.addView(secondary)

        val btnSize = dp(30)
        val lockBtn = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                marginEnd = dp(2)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = createPillButtonBackground()
            contentDescription = "锁定悬浮歌词位置"
            setImageDrawable(LockIconDrawable(locked = false))
            setOnClickListener { toggleLock() }
        }

        val closeBtn = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = createPillButtonBackground()
            contentDescription = "关闭桌面歌词"
            setImageDrawable(CloseIconDrawable())
            setOnClickListener { stopSelf() }
        }

        container.addView(textColumn)
        container.addView(lockBtn)
        container.addView(closeBtn)

        var startX = 0
        var startY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        container.setOnTouchListener { _, event ->
            if (isLocked) return@setOnTouchListener false
            val p = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = p.x
                    startY = p.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchStartX
                    val dy = event.rawY - touchStartY
                    if (!moved && (abs(dx) > dp(4) || abs(dy) > dp(4))) {
                        moved = true
                    }
                    if (moved) {
                        val bounds = getScreenBounds()
                        val viewW = container.width.takeIf { it > 0 } ?: p.width
                        val viewH = container.height.takeIf { it > 0 } ?: dp(60)
                        val maxX = (bounds.first - viewW).coerceAtLeast(0)
                        val maxY = (bounds.second - viewH).coerceAtLeast(0)
                        p.x = (startX + dx.toInt()).coerceIn(0, maxX)
                        p.y = (startY + dy.toInt()).coerceIn(0, maxY)
                        runCatching { wm.updateViewLayout(container, p) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }

        layoutParams = params
        overlayView = container
        primaryTextView = primary
        translationTextView = secondary
        lockButton = lockBtn

        val added = runCatching {
            wm.addView(container, params)
            true
        }.getOrDefault(false)
        if (!added) {
            overlayView = null
            stopSelf()
        }
    }

    private fun toggleLock() {
        isLocked = !isLocked
        lockButton?.setImageDrawable(LockIconDrawable(locked = isLocked))
        lockButton?.contentDescription = if (isLocked) "解锁悬浮歌词位置" else "锁定悬浮歌词位置"
        val bg = overlayView?.background as? GradientDrawable
        bg?.setStroke(
            dp(1).coerceAtLeast(1),
            if (isLocked) Color.parseColor("#663B82F6") else Color.parseColor("#2EFFFFFF")
        )
    }

    private fun clampOverlayPosition() {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val p = layoutParams ?: return
        val bounds = getScreenBounds()
        val viewW = view.width.takeIf { it > 0 } ?: p.width
        val viewH = view.height.takeIf { it > 0 } ?: dp(60)
        val maxX = (bounds.first - viewW).coerceAtLeast(0)
        val maxY = (bounds.second - viewH).coerceAtLeast(0)
        p.x = p.x.coerceIn(0, maxX)
        p.y = p.y.coerceIn(0, maxY)
        runCatching { wm.updateViewLayout(view, p) }
    }

    private fun removeOverlayView() {
        val view = overlayView ?: return
        runCatching { windowManager?.removeView(view) }
        overlayView = null
        layoutParams = null
        primaryTextView = null
        translationTextView = null
        lockButton = null
    }

    private fun applyLyricOnMain(text: String, translation: String) {
        mainHandler.post {
            val primary = primaryTextView ?: return@post
            val secondary = translationTextView ?: return@post
            primary.text = text.ifBlank { "RunTempo · 桌面歌词" }
            if (translation.isNotBlank()) {
                secondary.text = translation
                secondary.visibility = View.VISIBLE
            } else {
                secondary.text = ""
                secondary.visibility = View.GONE
            }
        }
    }

    private fun getScreenBounds(): Pair<Int, Int> {
        val wm = windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val rect = wm.currentWindowMetrics.bounds
            return rect.width().coerceAtLeast(1) to rect.height().coerceAtLeast(1)
        }
        val dm = resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun createPillButtonBackground(): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor("#1FFFFFFF"))
    }

    private inner class CloseIconDrawable : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            strokeWidth = dp(2).coerceAtLeast(2).toFloat()
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val r = (minOf(b.width(), b.height()) * 0.22f)
            canvas.drawLine(cx - r, cy - r, cx + r, cy + r, paint)
            canvas.drawLine(cx + r, cy - r, cx - r, cy + r, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private inner class LockIconDrawable(private val locked: Boolean) : Drawable() {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (locked) Color.parseColor("#60A5FA") else Color.parseColor("#E2E8F0")
            strokeWidth = dp(1).coerceAtLeast(2).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            style = Paint.Style.STROKE
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokePaint.color
            style = Paint.Style.FILL
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val u = minOf(b.width(), b.height()) / 24f

            val body = RectF(cx - 5.5f * u, cy - 0.5f * u, cx + 5.5f * u, cy + 7f * u)
            canvas.drawRoundRect(body, 1.8f * u, 1.8f * u, strokePaint)

            val shackle = Path()
            if (locked) {
                shackle.moveTo(cx - 3.3f * u, cy - 0.5f * u)
                shackle.lineTo(cx - 3.3f * u, cy - 3.8f * u)
                shackle.arcTo(
                    RectF(cx - 3.3f * u, cy - 7.1f * u, cx + 3.3f * u, cy - 0.5f * u),
                    180f,
                    180f,
                    false
                )
                shackle.lineTo(cx + 3.3f * u, cy - 0.5f * u)
            } else {
                shackle.moveTo(cx - 3.3f * u, cy - 0.5f * u)
                shackle.lineTo(cx - 3.3f * u, cy - 4.2f * u)
                shackle.arcTo(
                    RectF(cx - 3.3f * u, cy - 7.5f * u, cx + 3.3f * u, cy - 0.9f * u),
                    180f,
                    155f,
                    false
                )
            }
            canvas.drawPath(shackle, strokePaint)
            canvas.drawCircle(cx, cy + 3.2f * u, 1.1f * u, fillPaint)
        }

        override fun setAlpha(alpha: Int) {
            strokePaint.alpha = alpha
            fillPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            strokePaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
