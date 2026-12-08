package com.arslan.textgrab

import android.app.Application
import com.google.android.material.color.DynamicColors

class App : Application() {
    companion object {
        lateinit var instance: App
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}

internal fun userMessage(error: Throwable?): String =
    (error as? TranslationException)?.message?.takeUnless { it.isNullOrBlank() }
        ?: App.instance.getString(R.string.error_unknown)
