package com.arslan.textgrab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class LiveTranslateService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var job: Job? = null
    private var spin: android.animation.ObjectAnimator? = null
    private var state = STATE_IDLE

    private var bubble: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var overlay: LiveOverlayView? = null
    private var orbMenu: View? = null
    private val appearanceListener = {
        mainHandler.post { applyAppearance() }
        Unit
    }
    private val windowManager get() = getSystemService(WindowManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        OrbPrefs.addListener(appearanceListener)
        startAsForeground()
        showBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        OrbPrefs.removeListener(appearanceListener)
        removeOrbMenu()
        removeOverlay()
        removeBubble()
        scope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground() {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.live_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, LiveTranslateService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_translate)
            .setContentTitle(getString(R.string.live_translate))
            .setContentText(getString(R.string.live_active))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.projection_stop), stop).build())
            .build()
    }

    private fun showBubble() {
        val themed = ContextThemeWrapper(this, R.style.Theme_TextGrab)
        val view = FrameLayout(themed)
        val icon = ImageView(themed).apply {
            setImageResource(R.drawable.ic_translate)
            val size = (18 * resources.displayMetrics.density).toInt()
            layoutParams = FrameLayout.LayoutParams(size, size, Gravity.CENTER)
        }
        val background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                MaterialColors.getColor(
                    view, androidx.appcompat.R.attr.colorPrimary, Color.WHITE
                )
            )
        }
        val bubbleColor = MaterialColors.getColor(
            view, androidx.appcompat.R.attr.colorPrimary, Color.WHITE
        )
        val luminance = 0.299f * Color.red(bubbleColor) +
            0.587f * Color.green(bubbleColor) + 0.114f * Color.blue(bubbleColor)
        icon.imageTintList = if (luminance > 140f) {
            android.content.res.ColorStateList.valueOf(INK_DARK)
        } else {
            android.content.res.ColorStateList.valueOf(INK_LIGHT)
        }
        view.addView(icon)
        view.background = background
        background.setStroke((1.5f * resources.displayMetrics.density).toInt(), 0x66FFFFFF)
        view.elevation = 6 * resources.displayMetrics.density
        view.isClickable = true
        view.isFocusable = true

        val size = (OrbPrefs.orbSizeDp(this) * resources.displayMetrics.density).toInt()
        val metrics = resources.displayMetrics
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) params.fitInsetsTypes = 0
        params.x = (metrics.widthPixels - size - 16 * metrics.density).toInt()
        params.y = (200 * metrics.density).toInt()
        view.alpha = OrbPrefs.orbOpacity(this) / 100f

        var downX = 0f
        var downY = 0f
        var moved = false
        var originX = 0f
        var originY = 0f
        val menuRunnable = Runnable {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showOrbMenu(params)
        }

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    originX = event.rawX
                    originY = event.rawY
                    moved = false
                    view.removeCallbacks(menuRunnable)
                    view.postDelayed(menuRunnable, LONG_PRESS_CLOSE_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!moved && abs(dx) + abs(dy) > touchSlop) {
                        moved = true
                        view.removeCallbacks(menuRunnable)
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    }
                    if (moved) {
                        params.x = (params.x + dx).toInt().coerceAtLeast(0)
                        params.y = (params.y + dy).toInt().coerceAtLeast(0)
                        downX = event.rawX
                        downY = event.rawY
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(menuRunnable)
                    if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        onBubbleTapped()
                    } else if (moved && event.actionMasked == MotionEvent.ACTION_UP) {
                        // Angle trigger: a release dragged mostly vertically (>= threshold
                        // from horizontal) fires capture directly, NovaText-style.
                        val angle = Math.toDegrees(
                            kotlin.math.atan2(
                                abs(event.rawY - originY).toDouble(),
                                abs(event.rawX - originX).toDouble()
                            )
                        ).toFloat()
                        val threshold = OrbPrefs.orbAngleThreshold(this)
                        if (threshold > 0 && angle >= threshold) {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            onBubbleTapped()
                        }
                        if (OrbPrefs.orbSnap(this)) {
                            snapToEdge(view, params)
                        }
                    }
                    true
                }
                else -> false
            }
        }

        runCatching { windowManager.addView(view, params) }.onSuccess {
            bubble = view
            bubbleParams = params
            toast(R.string.bubble_close_hint)
        }.onFailure { stopSelf() }
    }

    private fun removeBubble() {
        mainHandler.removeCallbacksAndMessages(null)
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        bubbleParams = null
        stopSpin()
    }

    private fun snapToEdge(view: View, params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        val margin = (8 * metrics.density).toInt()
        val nearLeft = params.x + params.width / 2f < metrics.widthPixels / 2f
        val lockLeft = OrbPrefs.orbOnehand(this) && OrbPrefs.orbHand(this) == "left"
        val lockRight = OrbPrefs.orbOnehand(this) && OrbPrefs.orbHand(this) == "right"
        val targetX = if (lockLeft || (!lockRight && nearLeft)) {
            margin
        } else {
            metrics.widthPixels - params.width - margin
        }
        if (OrbPrefs.orbLockHeight(this)) {
            params.y = (metrics.heightPixels * OrbPrefs.orbHeightPercent(this) / 100f)
                .toInt().coerceIn(0, (metrics.heightPixels - params.height).coerceAtLeast(0))
        }
        android.animation.ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 220
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { animator ->
                params.x = animator.animatedValue as Int
                runCatching { windowManager.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun applyAppearance() {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        val size = (OrbPrefs.orbSizeDp(this) * resources.displayMetrics.density).toInt()
        params.width = size
        params.height = size
        view.alpha = OrbPrefs.orbOpacity(this) / 100f
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun onBubbleTapped() {
        removeOrbMenu()
        when (state) {
            STATE_IDLE -> runCycle()
            STATE_SHOWN -> hideOverlay()
            else -> Unit
        }
    }

    private fun showOrbMenu(anchor: WindowManager.LayoutParams) {
        removeOrbMenu()
        val themed = ContextThemeWrapper(this, R.style.Theme_TextGrab)
        val density = resources.displayMetrics.density
        val box = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            elevation = 10f * density
        }
        box.background = GradientDrawable().apply {
            cornerRadius = 16f * density
            setColor(
                MaterialColors.getColor(
                    box, com.google.android.material.R.attr.colorSurface, Color.WHITE
                )
            )
        }

        fun addItem(label: Int, action: () -> Unit) {
            val pad = (14 * density).toInt()
            box.addView(TextView(themed).apply {
                setText(label)
                textSize = 14f
                setTextColor(
                    MaterialColors.getColor(
                        box, com.google.android.material.R.attr.colorOnSurface, Color.BLACK
                    )
                )
                setPadding(pad, pad, pad * 2, pad)
                isClickable = true
                setOnClickListener {
                    removeOrbMenu()
                    action()
                }
            })
        }
        addItem(R.string.orb_menu_home) {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            )
            hideOverlay()
        }
        addItem(R.string.orb_menu_close) { stopSelf() }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) params.fitInsetsTypes = 0
        params.x = anchor.x
        params.y = anchor.y + anchor.width + (4 * density).toInt()
        box.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) removeOrbMenu()
            false
        }
        runCatching { windowManager.addView(box, params) }.onSuccess { orbMenu = box }
    }

    private fun removeOrbMenu() {
        orbMenu?.let { runCatching { windowManager.removeView(it) } }
        orbMenu = null
    }

    private fun runCycle() {
        if (job?.isActive == true) return
        state = STATE_WORKING
        startSpin()
        job = scope.launch {
            try {
                val bitmap = captureScreen()
                if (bitmap == null) {
                    setIdle()
                    return@launch
                }
                val reading = withTimeoutOrNull(OCR_TIMEOUT_MS) { OcrEngine.read(bitmap) }
                if (reading == null) {
                    toast(R.string.ocr_timed_out)
                    bitmap.recycle()
                    setIdle()
                    return@launch
                }
                val result = reading.result
                if (result.isEmpty) {
                    toast(R.string.no_text_found)
                    setIdle()
                    return@launch
                }
                val target = Translator.defaultTarget(this@LiveTranslateService)
                val outcome = try {
                    Translator.translate(applicationContext, result, target, null) {}
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(getString(R.string.translation_failed, userMessage(e)))
                    setIdle()
                    return@launch
                }
                if (outcome.sources.isEmpty()) {
                    toast(getString(R.string.already_in_language, Translator.displayName(target)))
                    setIdle()
                    return@launch
                }
                showOverlay(bitmap, result, outcome)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(getString(R.string.translation_failed, userMessage(e)))
                setIdle()
            }
        }
    }

    private fun setIdle() {
        stopSpin()
        state = STATE_IDLE
    }

    private suspend fun captureScreen(): Bitmap? {
        if (OrbPrefs.shizukuCapture(this) && ShizukuCapture.isReady()) {
            ShizukuCapture.capture()?.let { return it }
        }
        return if (Build.VERSION.SDK_INT >= 30) {
            val service = withTimeoutOrNull(CAPTURE_CONNECT_MS) {
                CaptureService.instance.filterNotNull().first()
            }
            if (service == null) {
                toast(R.string.a11y_not_ready)
                return null
            }
            service.capture()
        } else {
            if (!ProjectionCapture.isReady && !ProjectionCapture.request(this)) return null
            ProjectionCapture.capture(this)
        }
    }

    private fun showOverlay(bitmap: Bitmap, result: OcrEngine.Result, outcome: Translator.Outcome) {
        removeOverlay()
        val view = LiveOverlayView(this, bitmap, result, outcome.lines, outcome.blocks)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 30) params.fitInsetsTypes = 0
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        runCatching { windowManager.addView(view, params) }.onSuccess {
            overlay = view
            state = STATE_SHOWN
            stopSpin()
        }.onFailure {
            bitmap.recycle()
            setIdle()
        }
    }

    private fun hideOverlay() {
        removeOverlay()
        setIdle()
    }

    private fun removeOverlay() {
        val view = overlay
        overlay = null
        if (view != null) {
            runCatching { windowManager.removeView(view) }
            view.release()
        }
    }

    private fun startSpin() {
        val view = bubble ?: return
        spin?.cancel()
        spin = android.animation.ObjectAnimator.ofFloat(view, View.ROTATION, 0f, 360f).apply {
            duration = SPIN_MS
            interpolator = LinearInterpolator()
            repeatCount = android.animation.ObjectAnimator.INFINITE
            start()
        }
    }

    private fun stopSpin() {
        spin?.cancel()
        spin = null
        bubble?.rotation = 0f
    }

    private fun toast(resId: Int) = toast(getString(resId))

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private val touchSlop: Int
        get() = android.view.ViewConfiguration.get(this).scaledTouchSlop

    private class LiveOverlayView(
        context: Context,
        private val bitmap: Bitmap,
        private val result: OcrEngine.Result,
        lines: List<String?>,
        blocks: List<Translator.Block>,
    ) : View(context) {

        private class Card(val box: RectF, val original: String?, val text: String)

        private val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

        private val density = resources.displayMetrics.density
        private val scrimPaint = Paint().apply { color = if (night) SCRIM_NIGHT else SCRIM_DAY }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
            color = if (night) BORDER_NIGHT else BORDER_DAY
        }
        private val origPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
        private val transPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        private val cards: List<Card>
        private val rect = RectF()

        init {
            val used = HashSet<Int>()
            val list = ArrayList<Card>()
            blocks.forEach { block ->
                if (block.lines.size < 2) return@forEach
                used.addAll(block.lines)
                val union = RectF(result.lineBoxes[block.lines.first()])
                block.lines.drop(1).forEach { union.union(result.lineBoxes[it]) }
                val original = block.lines.joinToString(" ") {
                    result.lineTexts.getOrElse(it) { "" }
                }.takeUnless { it.isBlank() }
                list.add(Card(union, original, block.text))
            }
            result.lineBoxes.forEachIndexed { i, box ->
                if (i in used) return@forEachIndexed
                val text = lines.getOrNull(i)?.takeUnless { it.isBlank() } ?: return@forEachIndexed
                val original = result.lineTexts.getOrNull(i)?.takeUnless { it.isBlank() }
                list.add(Card(box, original, text))
            }
            cards = list.sortedBy { it.box.top }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            canvas.drawRect(0f, 0f, w, h, scrimPaint)
            val sx = w / bitmap.width
            val sy = h / bitmap.height
            cards.forEachIndexed { index, card ->
                rect.set(
                    (card.box.left * sx - 2f * density).coerceAtLeast(2f * density),
                    (card.box.top * sy - 2f * density).coerceAtLeast(2f * density),
                    (card.box.right * sx + 2f * density).coerceAtMost(w - 2f * density),
                    (card.box.bottom * sy + 2f * density).coerceAtMost(h - 2f * density)
                )
                if (rect.width() < 8f || rect.height() < 8f) return@forEachIndexed
                val maxBottom = cards.getOrNull(index + 1)
                    ?.let { (it.box.top * sy - 3f * density).coerceAtLeast(rect.top + 20f * density) }
                    ?: (h - 2f * density)
                val pad = 3f * density
                val origSize = if (card.original != null) {
                    var s = minOf(rect.height() * 0.30f, 13f * density)
                    origPaint.textSize = s
                    val maxW = rect.width() - 2f * pad
                    val m = origPaint.measureText(card.original)
                    if (m > maxW && m > 0f) s *= (maxW / m).coerceIn(0.4f, 1f)
                    origPaint.textSize = s
                    s * 1.2f
                } else 0f
                val availW = (rect.width() - 2f * pad).toInt().coerceAtLeast(1)
                val availH = (maxBottom - rect.top).coerceAtLeast(rect.height())
                var tSize = if (card.original != null) {
                    14f * density
                } else {
                    minOf(rect.height() * 0.62f, 16f * density)
                }
                var layout = buildLayout(card.text, tSize, availW)
                var needed = 2f * pad + origSize + layout.height
                var guard = 0
                while (needed > availH && guard++ < 6 && tSize > 9f * density) {
                    tSize *= 0.85f
                    layout = buildLayout(card.text, tSize, availW)
                    needed = 2f * pad + origSize + layout.height
                }
                rect.bottom = maxOf(rect.bottom, minOf(rect.top + needed, maxBottom))
                val bg = if (night) CARD_NIGHT else edgeColor(card.box)
                val radius = minOf(rect.height() * 0.18f, 12f * density)
                bgPaint.color = bg
                canvas.drawRoundRect(rect, radius, radius, bgPaint)
                canvas.drawRoundRect(rect, radius, radius, borderPaint)
                var ty = rect.top + pad
                if (card.original != null) {
                    origPaint.color = if (night) ORIG_NIGHT else ORIG_DAY
                    val baseline = ty + origSize * 0.5f -
                        (origPaint.fontMetrics.ascent + origPaint.fontMetrics.descent) / 2f
                    canvas.drawText(card.original, rect.centerX(), baseline, origPaint)
                    ty += origSize
                }
                transPaint.color = if (night) TRANS_NIGHT else inkFor(bg)
                canvas.save()
                canvas.translate(rect.left + pad, ty)
                layout.draw(canvas)
                canvas.restore()
            }
        }

        private fun buildLayout(text: String, size: Float, width: Int): android.text.StaticLayout {
            transPaint.textSize = size
            return android.text.StaticLayout.Builder
                .obtain(text, 0, text.length, transPaint, width)
                .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.15f)
                .setIncludePad(false)
                .build()
        }

        private fun edgeColor(box: RectF): Int {
            val left = box.left.toInt().coerceIn(0, bitmap.width - 1)
            val right = (box.right.toInt() - 1).coerceIn(0, bitmap.width - 1)
            val top = box.top.toInt().coerceIn(0, bitmap.height - 1)
            val bottom = (box.bottom.toInt() - 1).coerceIn(0, bitmap.height - 1)
            if (right < left || bottom < top) return Color.WHITE
            var r = 0L; var g = 0L; var b = 0L; var n = 0
            fun sample(x: Int, y: Int) {
                val c = bitmap.getPixel(x, y)
                r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++
            }
            val stepX = max(1, (right - left) / 8)
            val stepY = max(1, (bottom - top) / 8)
            var x = left
            while (x <= right) {
                sample(x, top); sample(x, bottom); x += stepX
            }
            var y = top
            while (y <= bottom) {
                sample(left, y); sample(right, y); y += stepY
            }
            if (n == 0) return Color.WHITE
            return Color.argb(235, (r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        }

        private fun inkFor(bg: Int): Int {
            val r = (bg shr 16) and 0xFF
            val g = (bg shr 8) and 0xFF
            val b = bg and 0xFF
            val luminance = 0.299f * r + 0.587f * g + 0.114f * b
            return if (luminance > 140f) INK_DARK else INK_LIGHT
        }

        fun release() {
            bitmap.recycle()
        }

        private companion object {
            const val SCRIM_DAY = 0x24000000
            const val SCRIM_NIGHT = 0x66000000
            const val CARD_NIGHT = 0xF01E1E24.toInt()
            const val BORDER_NIGHT = 0x33FFC24B.toInt()
            const val BORDER_DAY = 0x1F000000
            const val TRANS_NIGHT = 0xFFFFC24B.toInt()
            const val ORIG_NIGHT = 0xFF9AA0A6.toInt()
            const val ORIG_DAY = 0xFF5F6368.toInt()
            const val INK_DARK = 0xFF202020.toInt()
            const val INK_LIGHT = 0xFFEDEDED.toInt()
        }
    }

    companion object {
        private const val CHANNEL = "live_translate"
        private const val NOTIFICATION_ID = 2
        private const val ACTION_STOP = "com.arslan.textgrab.action.STOP_LIVE"
        private const val CAPTURE_CONNECT_MS = 2_000L
        private const val SPIN_MS = 900L
        private const val LONG_PRESS_CLOSE_MS = 700L
        private const val OCR_TIMEOUT_MS = 20_000L
        private const val STATE_IDLE = 0
        private const val STATE_WORKING = 1
        private const val STATE_SHOWN = 2
        private const val INK_DARK = 0xFF202020.toInt()
        private const val INK_LIGHT = 0xFFEDEDED.toInt()

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context, Intent(context, LiveTranslateService::class.java)
                )
            }
        }
    }
}
