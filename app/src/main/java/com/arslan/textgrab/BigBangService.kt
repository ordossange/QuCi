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
import kotlin.math.abs
import kotlin.math.max

object BigBangHolder {
    class Item(
        val text: String,
        val bitmap: Bitmap,
        val tapRange: IntRange? = null,
        val paragraphs: List<String> = listOf(text),
        val paragraphIndex: Int = 0,
    )

    @Volatile
    private var item: Item? = null

    @Synchronized
    fun put(value: Item) {
        item = value
    }

    @Synchronized
    fun take(): Item? = item.also { item = null }
}

class BigBangService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var job: Job? = null
    private var spin: android.animation.ObjectAnimator? = null
    private var state = STATE_IDLE

    private var bubble: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var preview: BigBangPreviewView? = null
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
        removePreview()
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
            NotificationChannel(CHANNEL, getString(R.string.big_bang_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, BigBangService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_text)
            .setContentTitle(getString(R.string.big_bang))
            .setContentText(getString(R.string.big_bang_active))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.projection_stop), stop).build())
            .build()
    }

    private fun showBubble() {
        val themed = ContextThemeWrapper(this, R.style.Theme_TextGrab)
        val view = FrameLayout(themed)
        val icon = ImageView(themed).apply {
            setImageResource(R.drawable.ic_text)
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
        params.y = (140 * metrics.density).toInt()
        view.alpha = OrbPrefs.orbOpacity(this) / 100f

        var downX = 0f
        var downY = 0f
        var moved = false
        val menuRunnable = Runnable {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showOrbMenu(params)
        }

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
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
                    } else if (moved && event.actionMasked == MotionEvent.ACTION_UP &&
                        OrbPrefs.orbSnap(this)
                    ) {
                        snapToEdge(view, params)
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
        val targetX = if (params.x + params.width / 2f < metrics.widthPixels / 2f) {
            margin
        } else {
            metrics.widthPixels - params.width - margin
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
            STATE_IDLE -> startCapture()
            STATE_PREVIEW -> {
                removePreview()
                setIdle()
            }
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
            removePreview()
            setIdle()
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

    private fun startCapture() {
        if (job?.isActive == true) return
        state = STATE_WORKING
        startSpin()
        job = scope.launch {
            try {
                android.util.Log.d("TextGrab", "BigBang: capture start")
                val bitmap = captureScreen()
                android.util.Log.d(
                    "TextGrab",
                    "BigBang: capture done bitmap=${bitmap != null} " +
                        "${bitmap?.width}x${bitmap?.height}"
                )
                if (bitmap == null) {
                    setIdle()
                    return@launch
                }
                // Prefer exact text from the accessibility node tree (natural order,
                // zero OCR mistakes); fall back to OCR for image-only content. Apps in
                // the whitelist (or force mode) always go straight to full-screen OCR.
                val captureService = CaptureService.instance.value
                val forceOcr = OrbPrefs.mode(this@BigBangService) == "force" ||
                    captureService?.foregroundPackage()
                        ?.let { it in OrbPrefs.whitelist(this@BigBangService) } == true
                val nodeTexts = if (forceOcr) {
                    emptyList()
                } else {
                    captureService?.readScreenTexts().orEmpty()
                }
                android.util.Log.d("TextGrab", "BigBang: nodeTexts=${nodeTexts.size} forceOcr=$forceOcr")
                val ocrReading = runCatching {
                    withTimeoutOrNull(OCR_TIMEOUT_MS) { OcrEngine.read(bitmap) }
                }.getOrNull()
                android.util.Log.d(
                    "TextGrab",
                    "BigBang: ocr done reading=${ocrReading != null} " +
                        "words=${ocrReading?.result?.words?.size ?: -1}"
                )
                val paragraphs: List<Paragraph>
                if (nodeTexts.isNotEmpty()) {
                    val entries = nodeTexts.map { it.bounds to it.text }
                    paragraphs = groupParagraphs(
                        entries, ocrReading?.result?.lineBoxes.orEmpty()
                    )
                } else {
                    if (ocrReading == null) {
                        toast(R.string.ocr_timed_out)
                        bitmap.recycle()
                        setIdle()
                        return@launch
                    }
                    if (ocrReading.result.isEmpty) {
                        toast(R.string.no_text_found)
                        bitmap.recycle()
                        setIdle()
                        return@launch
                    }
                    val entries = ocrReading.result.lineBoxes.indices
                        .mapNotNull { i ->
                            val text = ocrReading.result.lineTexts.getOrElse(i) { "" }.trim()
                            if (text.isBlank()) null
                            else ocrReading.result.lineBoxes[i] to text
                        }
                        .sortedBy { it.first.top }
                    paragraphs = groupParagraphs(entries, emptyList())
                }
                showPreview(bitmap, paragraphs)
                android.util.Log.d(
                    "TextGrab", "BigBang: preview shown paragraphs=${paragraphs.size}"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("TextGrab", "BigBang: failed", e)
                toast(getString(R.string.big_bang_failed, userMessage(e)))
                setIdle()
            }
        }
    }

    // Merge text fragments into visual paragraphs, keeping source order. Fragments on
    // the same line are joined inline; lines close below each other form one paragraph.
    // Tall fragments (a whole comment in one node) are subdivided into visual lines
    // using OCR line geometry, so a tap maps to the line the finger actually pressed.
    private fun groupParagraphs(
        entries: List<Pair<RectF, String>>,
        ocrLineBoxes: List<RectF>,
    ): List<Paragraph> {
        val boxes = ArrayList<RectF>()
        val texts = ArrayList<StringBuilder>()
        val ranges = ArrayList<MutableList<IntRange>>()
        val entryBoxes = ArrayList<MutableList<RectF>>()
        entries.forEach { (box, text) ->
            val previous = boxes.lastOrNull()
            val merge = previous != null && belongsToParagraph(previous, box)
            if (previous != null && merge) {
                if (isSameLine(previous, box)) {
                    val needSpace = texts.last().lastOrNull()?.isAsciiWord() == true &&
                        text.firstOrNull()?.isAsciiWord() == true
                    if (needSpace) texts.last().append(' ')
                } else {
                    texts.last().append('\n')
                }
                previous.union(box)
                val start = texts.last().length
                texts.last().append(text)
                ranges.last().add(start until texts.last().length)
                entryBoxes.last().add(box)
            } else {
                boxes.add(RectF(box))
                texts.add(StringBuilder(text))
                ranges.add(mutableListOf(0 until text.length))
                entryBoxes.add(mutableListOf(box))
            }
        }
        val paragraphs = ArrayList<Paragraph>(boxes.size)
        boxes.indices.forEach { i ->
            val fragmentBoxes = ArrayList<RectF>()
            val fragmentRanges = ArrayList<IntRange>()
            entryBoxes[i].forEachIndexed { j, entryBox ->
                val entryRange = ranges[i][j]
                val entryText = texts[i].substring(entryRange)
                val lineCount = ocrLineBoxes.count { line ->
                    line.centerY() >= entryBox.top && line.centerY() <= entryBox.bottom &&
                        minOf(line.right, entryBox.right) -
                            maxOf(line.left, entryBox.left) > 0f
                }.coerceAtLeast(1)
                val bandBoxes = bandBoxes(entryBox, lineCount)
                val bandRanges = bandCharRanges(entryText, lineCount)
                bandBoxes.forEachIndexed { b, bandBox ->
                    val sub = bandRanges.getOrNull(b) ?: return@forEachIndexed
                    if (sub.isEmpty()) return@forEachIndexed
                    fragmentBoxes.add(bandBox)
                    fragmentRanges.add((entryRange.first + sub.first)..(entryRange.first + sub.last))
                }
            }
            val text = texts[i].toString()
            if (text.isNotBlank() && fragmentBoxes.isNotEmpty()) {
                paragraphs.add(Paragraph(boxes[i], text, fragmentRanges, fragmentBoxes))
            }
        }
        return paragraphs
    }

    private class Paragraph(
        val box: RectF,
        val text: String,
        val ranges: List<IntRange>,
        val boxes: List<RectF>,
    )

    private fun bandBoxes(box: RectF, count: Int): List<RectF> {
        if (count <= 1) return listOf(box)
        val step = box.height() / count
        return (0 until count).map { i ->
            RectF(box.left, box.top + i * step, box.right, box.top + (i + 1) * step)
        }
    }

    // Char ranges of visual text lines inside one fragment, assuming uniform glyph
    // width (CJK chars count double compared to ASCII).
    private fun bandCharRanges(text: String, count: Int): List<IntRange> {
        if (count <= 1) return listOf(text.indices)
        val units = FloatArray(text.length) { if (isWide(text[it])) 1f else 0.5f }
        val total = units.sum()
        if (total <= 0f) return listOf(text.indices)
        val perBand = total / count
        val result = ArrayList<IntRange>(count)
        var acc = 0f
        var band = 0
        var start = 0
        for (i in text.indices) {
            if (band < count - 1 && acc >= (band + 1) * perBand) {
                result.add(start until i)
                start = i
                band++
            }
            acc += units[i]
        }
        result.add(start until text.length)
        while (result.size < count) result.add(IntRange.EMPTY)
        return result
    }

    private fun isWide(c: Char): Boolean = when (c.code) {
        in 0x2E80..0x9FFF, in 0xAC00..0xD7AF, in 0xF900..0xFAFF, in 0xFF00..0xFFEF -> true
        else -> false
    }

    private fun belongsToParagraph(previous: RectF, box: RectF): Boolean {
        return if (isSameLine(previous, box)) {
            val gapX = box.left - previous.right
            val avgHeight = (previous.height() + box.height()) / 2f
            gapX <= avgHeight * 1.5f
        } else {
            val gap = box.top - previous.bottom
            val avgHeight = (previous.height() + box.height()) / 2f
            val hOverlap = minOf(previous.right, box.right) - maxOf(previous.left, box.left)
            gap <= avgHeight * 0.9f && hOverlap > 0f
        }
    }

    private fun isSameLine(a: RectF, b: RectF): Boolean {
        val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return overlap > 0f && overlap > 0.5f * minOf(a.height(), b.height())
    }

    private fun Char.isAsciiWord(): Boolean = isLetterOrDigit() && code < 128

    private fun showPreview(bitmap: Bitmap, paragraphs: List<Paragraph>) {
        removePreview()
        val view = BigBangPreviewView(this, bitmap, paragraphs).apply {
            listener = { x, y -> onPreviewTapped(x, y) }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
            preview = view
            state = STATE_PREVIEW
            stopSpin()
        }.onFailure {
            bitmap.recycle()
            setIdle()
        }
    }

    private fun onPreviewTapped(x: Float, y: Float) {
        val view = preview ?: return
        val (text, tapRange, index) = view.paragraphAt(x, y) ?: return
        BigBangHolder.put(
            BigBangHolder.Item(
                text, view.bitmap, tapRange,
                paragraphs = view.paragraphs.map { it.text },
                paragraphIndex = index,
            )
        )
        val intent = Intent(this, BigBangActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        runCatching { startActivity(intent) }
        removePreview()
        setIdle()
    }

    private fun removePreview() {
        val view = preview
        preview = null
        if (view != null) {
            runCatching { windowManager.removeView(view) }
            view.release()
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

    private class BigBangPreviewView(
        context: Context,
        val bitmap: Bitmap,
        val paragraphs: List<Paragraph>,
    ) : View(context) {

        var listener: ((Float, Float) -> Unit)? = null

        private val density = resources.displayMetrics.density
        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val scrimPaint = Paint().apply { color = SCRIM }
        private val hintPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 16f * density
            setShadowLayer(4f * density, 0f, 2f * density, 0xFF000000.toInt())
        }
        private val hint = context.getString(R.string.big_bang_tap_hint)
        private val dest = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            dest.set(0f, 0f, w, h)
            canvas.drawBitmap(bitmap, null, dest, bitmapPaint)
            canvas.drawRect(dest, scrimPaint)
            val y = h * 0.12f + hintPaint.textSize
            canvas.drawText(hint, w / 2f, y, hintPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_UP) return true
            val sx = bitmap.width / width.toFloat()
            val sy = bitmap.height / height.toFloat()
            listener?.invoke(event.x * sx, event.y * sy)
            return true
        }

        // Returns the paragraph text, the char range of the line under the tap, and
        // the paragraph index (for the "explode again" neighbour switching).
        fun paragraphAt(x: Float, y: Float): Triple<String, IntRange?, Int>? {
            var best: Pair<Float, Int>? = null
            paragraphs.forEachIndexed { index, paragraph ->
                val distance = distanceTo(paragraph.box, x, y)
                if (best == null || distance < best.first) best = distance to index
            }
            val index = best?.second ?: return null
            val paragraph = paragraphs[index]
            var nearest: Pair<Float, Int>? = null
            paragraph.boxes.forEachIndexed { i, box ->
                val distance = distanceTo(box, x, y)
                if (nearest == null || distance < nearest.first) nearest = distance to i
            }
            val range = nearest?.second?.let { paragraph.ranges.getOrNull(it) }
            return Triple(paragraph.text, range, index)
        }

        private fun distanceTo(rect: RectF, x: Float, y: Float): Float {
            val dx = when {
                x < rect.left -> rect.left - x
                x > rect.right -> x - rect.right
                else -> 0f
            }
            val dy = when {
                y < rect.top -> rect.top - y
                y > rect.bottom -> y - rect.bottom
                else -> 0f
            }
            return dx * dx + dy * dy
        }

        fun release() {
            // Bitmap ownership moves to BigBangHolder after a successful tap; service teardown
            // must not recycle it while the result activity may still be opening.
        }

        private companion object {
            const val SCRIM = 0x40000000
        }
    }

    companion object {
        private const val CHANNEL = "big_bang"
        private const val NOTIFICATION_ID = 3
        private const val ACTION_STOP = "com.arslan.textgrab.action.STOP_BIG_BANG"
        private const val CAPTURE_CONNECT_MS = 2_000L
        private const val SPIN_MS = 900L
        private const val LONG_PRESS_CLOSE_MS = 700L
        private const val OCR_TIMEOUT_MS = 20_000L
        private const val STATE_IDLE = 0
        private const val STATE_WORKING = 1
        private const val STATE_PREVIEW = 2
        private const val INK_DARK = 0xFF202020.toInt()
        private const val INK_LIGHT = 0xFFEDEDED.toInt()

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context, Intent(context, BigBangService::class.java)
                )
            }
        }
    }
}
