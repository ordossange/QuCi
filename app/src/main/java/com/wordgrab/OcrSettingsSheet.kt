package com.wordgrab

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import rikka.shizuku.Shizuku

class OcrSettingsSheet(private val context: Context) {

    private val dialog = BottomSheetDialog(context)
    private val appList: LinearLayout
    private var query = ""
    private val apps = loadApps(context)
    private val shizukuSwitch: MaterialSwitch
    private val shizukuStatus: TextView

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_REQUEST_CODE) {
                OrbPrefs.setShizukuCapture(
                    context,
                    grantResult == PackageManager.PERMISSION_GRANTED
                )
                refreshShizukuUi()
            }
        }

    init {
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_ocr_settings, null)
        dialog.setContentView(view)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED

        val bigBangSwitch = view.findViewById<MaterialSwitch>(R.id.bigBangSwitch)
        bigBangSwitch.isChecked = OrbPrefs.bigBangEnabled(context)
        bigBangSwitch.setOnCheckedChangeListener { _, checked ->
            OrbPrefs.setBigBangEnabled(context, checked)
        }

        val autoRadio = view.findViewById<RadioButton>(R.id.modeAuto)
        val forceRadio = view.findViewById<RadioButton>(R.id.modeForce)
        when (OrbPrefs.mode(context)) {
            "force" -> forceRadio.isChecked = true
            else -> autoRadio.isChecked = true
        }
        autoRadio.setOnCheckedChangeListener { _, checked ->
            if (checked) OrbPrefs.setMode(context, "auto")
        }
        forceRadio.setOnCheckedChangeListener { _, checked ->
            if (checked) OrbPrefs.setMode(context, "force")
        }

        val sizeSlider = view.findViewById<Slider>(R.id.orbSizeSlider)
        sizeSlider.value = OrbPrefs.orbSizeDp(context).toFloat().coerceIn(36f, 72f)
        sizeSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) OrbPrefs.setOrbSizeDp(context, value.toInt())
        }

        val opacitySlider = view.findViewById<Slider>(R.id.orbOpacitySlider)
        opacitySlider.value = OrbPrefs.orbOpacity(context).toFloat().coerceIn(40f, 100f)
        opacitySlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) OrbPrefs.setOrbOpacity(context, value.toInt())
        }

        val snapSwitch = view.findViewById<MaterialSwitch>(R.id.orbSnapSwitch)
        snapSwitch.isChecked = OrbPrefs.orbSnap(context)
        snapSwitch.setOnCheckedChangeListener { _, checked ->
            OrbPrefs.setOrbSnap(context, checked)
        }

        val onehandSwitch = view.findViewById<MaterialSwitch>(R.id.orbOnehandSwitch)
        onehandSwitch.isChecked = OrbPrefs.orbOnehand(context)
        onehandSwitch.setOnCheckedChangeListener { _, checked ->
            OrbPrefs.setOrbOnehand(context, checked)
        }

        val handLeft = view.findViewById<RadioButton>(R.id.orbHandLeft)
        val handRight = view.findViewById<RadioButton>(R.id.orbHandRight)
        if (OrbPrefs.orbHand(context) == "left") handLeft.isChecked = true else handRight.isChecked = true
        handLeft.setOnCheckedChangeListener { _, checked ->
            if (checked) OrbPrefs.setOrbHand(context, "left")
        }
        handRight.setOnCheckedChangeListener { _, checked ->
            if (checked) OrbPrefs.setOrbHand(context, "right")
        }

        val lockHeightSwitch = view.findViewById<MaterialSwitch>(R.id.orbLockHeightSwitch)
        lockHeightSwitch.isChecked = OrbPrefs.orbLockHeight(context)
        lockHeightSwitch.setOnCheckedChangeListener { _, checked ->
            OrbPrefs.setOrbLockHeight(context, checked)
        }

        val heightLabel = view.findViewById<TextView>(R.id.orbHeightLabel)
        val heightSlider = view.findViewById<Slider>(R.id.orbHeightSlider)
        fun refreshHeightLabel() {
            heightLabel.text = context.getString(R.string.orb_height, OrbPrefs.orbHeightPercent(context))
        }
        heightSlider.value = OrbPrefs.orbHeightPercent(context).toFloat().coerceIn(20f, 90f)
        refreshHeightLabel()
        heightSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                OrbPrefs.setOrbHeightPercent(context, value.toInt())
                refreshHeightLabel()
            }
        }

        val angleLabel = view.findViewById<TextView>(R.id.orbAngleLabel)
        val angleSlider = view.findViewById<Slider>(R.id.orbAngleSlider)
        fun refreshAngleLabel() {
            angleLabel.text = context.getString(R.string.orb_angle, OrbPrefs.orbAngleThreshold(context))
        }
        angleSlider.value = OrbPrefs.orbAngleThreshold(context).toFloat().coerceIn(0f, 60f)
        refreshAngleLabel()
        angleSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                OrbPrefs.setOrbAngleThreshold(context, value.toInt())
                refreshAngleLabel()
            }
        }

        shizukuSwitch = view.findViewById(R.id.shizukuSwitch)
        shizukuStatus = view.findViewById(R.id.shizukuStatus)
        shizukuSwitch.isChecked = OrbPrefs.shizukuCapture(context)
        refreshShizukuUi()
        shizukuSwitch.setOnCheckedChangeListener { _, checked ->
            when {
                !checked -> OrbPrefs.setShizukuCapture(context, false)
                ShizukuCapture.isReady() -> OrbPrefs.setShizukuCapture(context, true)
                ShizukuCapture.isBinderAlive() ->
                    ShizukuCapture.requestPermission(SHIZUKU_REQUEST_CODE)
            }
            refreshShizukuUi()
        }
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        dialog.setOnDismissListener { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }

        val searchView = view.findViewById<EditText>(R.id.appSearch)
        appList = view.findViewById(R.id.appList)
        renderApps()
        searchView.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim().orEmpty()
                renderApps()
            }
        })
    }

    fun show() {
        dialog.show()
    }

    private fun refreshShizukuUi() {
        shizukuStatus.text = when {
            !ShizukuCapture.isBinderAlive() -> context.getString(R.string.shizuku_status_no_shizuku)
            ShizukuCapture.isReady() -> context.getString(R.string.shizuku_status_ready)
            else -> context.getString(R.string.shizuku_status_no_permission)
        }
    }

    private fun renderApps() {
        val whitelist = OrbPrefs.whitelist(context)
        val inflater = LayoutInflater.from(context)
        appList.removeAllViews()
        val shown = apps.asSequence()
            .filter { query.isEmpty() || it.label.contains(query, ignoreCase = true) }
            .take(100)
        var count = 0
        shown.forEach { app ->
            val row = inflater.inflate(R.layout.item_ocr_app, appList, false)
            row.findViewById<ImageView>(R.id.appIcon).setImageDrawable(app.icon)
            row.findViewById<TextView>(R.id.appLabel).text = app.label
            val check = row.findViewById<CheckBox>(R.id.appCheck)
            check.isChecked = app.packageName in whitelist
            row.setOnClickListener {
                val next = OrbPrefs.whitelist(context).toMutableSet()
                if (check.isChecked) next.remove(app.packageName) else next.add(app.packageName)
                check.isChecked = !check.isChecked
                OrbPrefs.setWhitelist(context, next)
            }
            appList.addView(row)
            count++
        }
        if (count == 0) {
            val empty = TextView(context)
            empty.text = context.getString(R.string.ocr_whitelist_empty)
            empty.setPadding(0, 16, 0, 16)
            appList.addView(empty)
        }
    }

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable,
    )

    private fun loadApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .asSequence()
            .filter { it.activityInfo.packageName != context.packageName }
            .map {
                AppEntry(
                    it.activityInfo.packageName,
                    it.loadLabel(pm).toString(),
                    it.loadIcon(pm)
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    companion object {
        private const val SHIZUKU_REQUEST_CODE = 20001
    }
}
