package com.tweak.tuner

import android.app.Activity
import android.content.Context
import android.content.res.Configuration

/** Mode tampilan: 0 = ikuti sistem, 1 = terang, 2 = gelap (bawaan). */
object Night {
    const val KEY = "ikuti sistem"

    fun mode(c: Context): Int =
        c.getSharedPreferences("tweak", Context.MODE_PRIVATE).getInt(KEY, 0)

    /** Terapkan mode ke Activity sebelum resource dimuat. Cara ini andal untuk tema terang. */
    fun apply(activity: Activity, base: Context) {
        val m = mode(base)
        if (m == 0) return
        val cfg = Configuration()
        val flag = if (m == 2) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        cfg.uiMode = (base.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or flag
        activity.applyOverrideConfiguration(cfg)
    }
}
