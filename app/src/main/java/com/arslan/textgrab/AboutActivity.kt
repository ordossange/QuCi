package com.arslan.textgrab

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.arslan.textgrab.databinding.ActivityAboutBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class AboutActivity : AppCompatActivity() {
    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        ViewCompat.setOnApplyWindowInsetsListener(binding.scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
            insets
        }

        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull().takeUnless { it.isNullOrBlank() } ?: "—"
        binding.version.text = getString(R.string.about_version, version)
        fillHistory(binding.myChanges, resources.getStringArray(R.array.about_my_changes))
        fillHistory(binding.originalFeatures, resources.getStringArray(R.array.about_original_features))

        binding.btnLicense.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.about_license)
                .setMessage(R.string.about_license_message)
                .setPositiveButton(R.string.about_close, null)
                .show()
        }
        binding.btnSource.setOnClickListener {
            openUrl(getString(R.string.about_project_url))
        }
        binding.btnHistory.setOnClickListener {
            val target = maxOf(0, binding.historySection.top - binding.toolbar.height)
            binding.scroll.smoothScrollTo(0, target)
        }
        binding.btnFeedback.setOnClickListener {
            openUrl(getString(R.string.about_issues_url))
        }
        binding.btnCredits.setOnClickListener {
            val entries = resources.getStringArray(R.array.about_credits_list).map { raw ->
                val i = raw.indexOf('|')
                if (i >= 0) raw.substring(0, i) to raw.substring(i + 1) else raw to ""
            }
            val pad = resources.getDimensionPixelSize(R.dimen.about_credits_padding)
            val gap = resources.getDimensionPixelSize(R.dimen.about_credits_gap)
            val descGap = resources.getDimensionPixelSize(R.dimen.about_credits_desc_gap)
            val list = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, pad / 4)
            }
            val wrap = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            entries.forEachIndexed { index, (title, desc) ->
                list.addView(TextView(this).apply {
                    text = title
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
                    setTextColor(com.google.android.material.color.MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                }, wrap.apply { topMargin = if (index > 0) gap else 0 })
                if (desc.isNotEmpty()) {
                    list.addView(TextView(this).apply {
                        text = desc
                        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
                        setTextColor(com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
                    }, wrap.apply { topMargin = descGap })
                }
            }
            val scroll = ScrollView(this).apply { addView(list) }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.about_credits)
                .setView(scroll)
                .setPositiveButton(R.string.about_close, null)
                .show()
        }
    }

    private fun fillHistory(container: LinearLayout, items: Array<String>) {
        container.removeAllViews()
        items.forEachIndexed { index, item ->
            TextView(this, null, 0, R.style.AboutReleaseItem).apply {
                text = "${index + 1}. $item"
                container.addView(this)
            }
        }
    }

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
}
