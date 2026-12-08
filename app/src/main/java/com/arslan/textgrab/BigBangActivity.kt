package com.arslan.textgrab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.arslan.textgrab.databinding.ActivityBigBangBinding
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.huaban.analysis.jieba.JiebaSegmenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

object WordTokenizer {
    private val segmenter by lazy { JiebaSegmenter() }

    suspend fun tokenize(text: String): List<String> = withContext(Dispatchers.Default) {
        segmenter.sentenceProcess(text)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
}

class BigBangActivity : AppCompatActivity() {
    private lateinit var binding: ActivityBigBangBinding
    private var item: BigBangHolder.Item? = null
    private var translating = false
    private val groupLoc = IntArray(2)
    private var dragMoved = false
    private var lastHitIndex = -1

    // Gesture state for chip selection: finger down = continuously select along the
    // path (across rows); finger lifted + tap elsewhere = start a new selection there.
    // A fast vertical fling triggers "explode again" (neighbour paragraph).
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastMoveY = 0f
    private var lastMoveTime = 0L
    private val gestureSlop by lazy { ViewConfiguration.get(this).scaledTouchSlop * 2f }
    private val flingVelocityPx by lazy { 700f * resources.displayMetrics.density }
    private val minFlingDistancePx by lazy { 64f * resources.displayMetrics.density }

    private var paragraphs: List<String> = emptyList()
    private var paragraphIndex = 0
    private var rerunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityBigBangBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val pending = BigBangHolder.take()
        if (pending == null) {
            finish()
            return
        }
        item = pending
        binding.previewImage.setImageBitmap(pending.bitmap)

        ViewCompat.setOnApplyWindowInsetsListener(binding.scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom + 12)
            insets
        }

        paragraphs = pending.paragraphs
        paragraphIndex = pending.paragraphIndex

        lifecycleScope.launch {
            val words = WordTokenizer.tokenize(pending.text)
            buildChips(words)
            applyInitialSelection(pending.text, words, pending.tapRange)
        }

        // Doubao-style interaction: tap toggles a chip; dragging across chips selects
        // every chip the finger passes over. Each chip handles its own touch stream
        // (children consume touches, so a group-level listener never fires); coordinates
        // are tracked via raw screen position to follow the finger across chips.
        binding.btnInvert.setOnClickListener {
            (0 until binding.chipGroup.childCount)
                .mapNotNull { binding.chipGroup.getChildAt(it) as? Chip }
                .forEach { it.isChecked = !it.isChecked }
            refreshSelection()
            binding.root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
        binding.btnSelectAll.setOnClickListener {
            setAllChips(checked = true)
            binding.root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
        binding.btnClear.setOnClickListener {
            clearSelection()
            binding.root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
        binding.btnCopy.setOnClickListener {
            val text = selectedText()
            if (text.isBlank()) return@setOnClickListener
            copyToClipboard(text)
            binding.root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        }
        binding.btnSearch.setOnClickListener {
            val text = selectedText()
            if (text.isBlank()) return@setOnClickListener
            runCatching {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=${Uri.encode(text)}")
                    )
                )
            }
        }
        binding.btnShare.setOnClickListener {
            val text = selectedText()
            if (text.isBlank()) return@setOnClickListener
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            runCatching { startActivity(Intent.createChooser(intent, null)) }
        }
        binding.btnTranslate.setOnClickListener {
            val text = selectedText()
            if (text.isBlank()) return@setOnClickListener
            translate(text)
        }
        binding.btnReOcr.setOnClickListener { rerunOcr() }
    }

    // Full OCR pipeline on the current screenshot: ML Kit auto-detect plus Paddle
    // script refinement (Japanese/Korean/etc.). Replaces the exploded paragraphs
    // in place, so "explode again" continues from the new result.
    private fun rerunOcr() {
        val bitmap = item?.bitmap ?: return
        if (rerunning) return
        rerunning = true
        binding.btnReOcr.isEnabled = false
        Toast.makeText(this, R.string.big_bang_rerunning, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val texts = withContext(Dispatchers.Default) { BigBangOcr.rerun(bitmap) }
            rerunning = false
            binding.btnReOcr.isEnabled = true
            if (texts.isNullOrEmpty()) {
                Toast.makeText(this@BigBangActivity, R.string.no_text_found, Toast.LENGTH_SHORT).show()
            } else {
                paragraphs = texts
                paragraphIndex = paragraphIndex.coerceAtMost(texts.lastIndex)
                buildChips(WordTokenizer.tokenize(texts[paragraphIndex]))
                Toast.makeText(
                    this@BigBangActivity,
                    getString(R.string.big_bang_rerun_done, texts.size),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun buildChips(words: List<String>) {
        binding.chipGroup.removeAllViews()
        words.forEach { word ->
            val chip = Chip(this).apply {
                text = word
                isCheckable = true
                isChecked = false
                isClickable = true
                isFocusable = true
                setOnCheckedChangeListener { _, _ -> refreshSelection() }
                setOnTouchListener { _, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            dragMoved = false
                            downRawX = event.rawX
                            downRawY = event.rawY
                            lastMoveY = event.rawY
                            lastMoveTime = event.eventTime
                            lastHitIndex = -1
                            // Keep the outer scroll view from stealing the drag when the
                            // finger crosses into the next chip row.
                            binding.chipGroup.requestDisallowInterceptTouchEvent(true)
                            binding.chipGroup.getLocationOnScreen(groupLoc)
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            // Finger still down: keep selecting along the path, across rows.
                            val hit = chipAt(event.rawX - groupLoc[0], event.rawY - groupLoc[1])
                            val index = indexOfChip(hit)
                            if (hit != null && index >= 0 && !hit.isChecked) {
                                dragMoved = true
                                if (lastHitIndex >= 0 && lastHitIndex != index) {
                                    // Fast strokes skip chips; fill the path between.
                                    selectChipsBetween(lastHitIndex, index)
                                } else {
                                    hit.isChecked = true
                                }
                                hit.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            }
                            if (index >= 0) lastHitIndex = index
                            // Fast vertical fling: "explode again" to the neighbour paragraph.
                            val dt = event.eventTime - lastMoveTime
                            if (dt in 1..100) {
                                val velocity = abs(event.rawY - lastMoveY) / dt * 1000f
                                val flingDistance = abs(event.rawY - downRawY)
                                if (velocity >= flingVelocityPx &&
                                    flingDistance >= minFlingDistancePx
                                ) {
                                    switchParagraph(
                                        if (event.rawY < downRawY) 1 else -1,
                                        event.rawY, event.eventTime
                                    )
                                }
                            }
                            lastMoveY = event.rawY
                            lastMoveTime = event.eventTime
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            // Finger lifted and tapped elsewhere = a fresh selection point.
                            val moved = abs(event.rawX - downRawX) > gestureSlop ||
                                abs(event.rawY - downRawY) > gestureSlop
                            if (!moved) {
                                val hit = chipAt(event.rawX - groupLoc[0], event.rawY - groupLoc[1])
                                if (hit != null) {
                                    hit.isChecked = !hit.isChecked
                                    hit.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                }
                            }
                            lastHitIndex = -1
                            true
                        }
                        else -> false
                    }
                }
            }
            binding.chipGroup.addView(chip)
        }
        refreshSelection()
    }

    // "Explode again": pull in the neighbouring paragraph. delta 1 = the one below,
    // -1 = the one above. Resets the baseline so a continued fling can trigger again.
    private fun switchParagraph(delta: Int, rawY: Float, time: Long) {
        val newIndex = paragraphIndex + delta
        if (newIndex !in paragraphs.indices) return
        paragraphIndex = newIndex
        dragMoved = true
        downRawY = rawY
        lastMoveY = rawY
        lastMoveTime = time
        binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val text = paragraphs[paragraphIndex]
        lifecycleScope.launch {
            buildChips(WordTokenizer.tokenize(text))
        }
    }

    private fun chipAt(x: Float, y: Float): Chip? {        for (i in 0 until binding.chipGroup.childCount) {
            val child = binding.chipGroup.getChildAt(i)
            if (child.isVisible && x >= child.left && x < child.right &&
                y >= child.top && y < child.bottom
            ) {
                return child as? Chip
            }
        }
        return null
    }

    private fun setAllChips(checked: Boolean) {
        (0 until binding.chipGroup.childCount)
            .mapNotNull { binding.chipGroup.getChildAt(it) as? Chip }
            .forEach { it.isChecked = checked }
        refreshSelection()
    }

    private fun indexOfChip(chip: Chip?): Int {
        if (chip == null) return -1
        for (i in 0 until binding.chipGroup.childCount) {
            if (binding.chipGroup.getChildAt(i) === chip) return i
        }
        return -1
    }

    private fun selectChipsBetween(from: Int, to: Int) {
        val start = minOf(from, to)
        val end = maxOf(from, to)
        for (i in start..end) {
            (binding.chipGroup.getChildAt(i) as? Chip)?.isChecked = true
        }
        refreshSelection()
    }

    // Chips are emitted in reading order, so their offsets in the paragraph text can be
    // recovered by scanning with a moving cursor.
    private fun chipRanges(text: String, words: List<String>): List<IntRange> {
        val ranges = ArrayList<IntRange>(words.size)
        var cursor = 0
        words.forEach { word ->
            val index = text.indexOf(word, cursor)
            if (index >= 0) {
                ranges.add(index until index + word.length)
                cursor = index + word.length
            } else {
                ranges.add(IntRange.EMPTY)
            }
        }
        return ranges
    }

    private fun applyInitialSelection(text: String, words: List<String>, tapRange: IntRange?) {
        val target = tapRange ?: return
        val ranges = chipRanges(text, words)
        val hits = ranges.withIndex().filter { (_, range) ->
            range != IntRange.EMPTY && range.first <= target.last && target.first <= range.last
        }
        if (hits.isEmpty()) return
        hits.forEach { (index, _) ->
            (binding.chipGroup.getChildAt(index) as? Chip)?.isChecked = true
        }
        refreshSelection()
    }

    private fun selectedText(): String {
        val chips = (0 until binding.chipGroup.childCount)
            .mapNotNull { binding.chipGroup.getChildAt(it) as? Chip }
            .filter { it.isChecked }
            .map { it.text.toString() }
        val builder = StringBuilder()
        chips.forEach { word ->
            if (builder.isNotEmpty()) {
                val needSpace = builder.last().isAsciiWord() &&
                    word.firstOrNull()?.isAsciiWord() == true
                if (needSpace) builder.append(' ')
            }
            builder.append(word)
        }
        return builder.toString().trim()
    }

    private fun Char.isAsciiWord(): Boolean = isLetterOrDigit() && code < 128

    private fun refreshSelection() {
        binding.selectedText.text = selectedText().ifBlank {
            getString(R.string.big_bang_selected_empty)
        }
    }

    private fun clearSelection() {
        (0 until binding.chipGroup.childCount)
            .mapNotNull { binding.chipGroup.getChildAt(it) as? Chip }
            .forEach { it.isChecked = false }
        refreshSelection()
    }

    private fun copyToClipboard(text: String) {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun translate(text: String) {
        if (translating) return
        translating = true
        binding.btnTranslate.isEnabled = false
        lifecycleScope.launch {
            try {
                val box = RectF(0f, 0f, 1f, 1f)
                val result = OcrEngine.Result(
                    listOf(OcrEngine.Word(text, box, 0, 0)),
                    listOf(box),
                    listOf(0)
                )
                val target = Translator.defaultTarget(this@BigBangActivity)
                val outcome = Translator.translate(
                    this@BigBangActivity, result, target, null
                ) {}
                val translated = outcome.lines
                    .filterNotNull()
                    .joinToString(" ")
                    .trim()
                if (translated.isBlank()) {
                    Toast.makeText(
                        this@BigBangActivity,
                        getString(R.string.already_in_language, Translator.displayName(target)),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    MaterialAlertDialogBuilder(this@BigBangActivity)
                        .setTitle(R.string.translate)
                        .setMessage(translated)
                        .setPositiveButton(R.string.about_close, null)
                        .show()
                }
            } catch (e: Exception) {
                Toast.makeText(
                    this@BigBangActivity,
                    getString(R.string.translation_failed, userMessage(e)),
                    Toast.LENGTH_SHORT
                ).show()
            } finally {
                translating = false
                binding.btnTranslate.isEnabled = true
            }
        }
    }
}
