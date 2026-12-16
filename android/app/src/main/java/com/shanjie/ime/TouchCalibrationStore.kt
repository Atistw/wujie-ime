package com.shanjie.ime

import android.content.Context

class TouchCalibrationStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(landscape: Boolean): TouchCalibration {
        val p = prefix(landscape)
        val count = prefs.getInt(p + "count", 0)
        if (count < TouchCalibration.MIN_SAMPLES) {
            return TouchCalibration(enabled = false, sampleCount = 0)
        }
        return TouchCalibration(
            enabled = prefs.getBoolean(p + "enabled", false),
            sampleCount = count,
            row0DyNorm = prefs.getFloat(p + "r0y", 0f),
            row1DyNorm = prefs.getFloat(p + "r1y", 0f),
            row2DyNorm = prefs.getFloat(p + "r2y", 0f),
            leftDxNorm = prefs.getFloat(p + "ldx", 0f),
            rightDxNorm = prefs.getFloat(p + "rdx", 0f),
            updatedAtMs = prefs.getLong(p + "ts", 0L),
        )
    }

    fun save(landscape: Boolean, cal: TouchCalibration) {
        val p = prefix(landscape)
        prefs.edit()
            .putBoolean(p + "enabled", cal.enabled)
            .putInt(p + "count", cal.sampleCount)
            .putFloat(p + "r0y", cal.row0DyNorm)
            .putFloat(p + "r1y", cal.row1DyNorm)
            .putFloat(p + "r2y", cal.row2DyNorm)
            .putFloat(p + "ldx", cal.leftDxNorm)
            .putFloat(p + "rdx", cal.rightDxNorm)
            .putLong(p + "ts", cal.updatedAtMs)
            .apply()
    }

    fun setEnabled(landscape: Boolean, enabled: Boolean) {
        val p = prefix(landscape)
        prefs.edit().putBoolean(p + "enabled", enabled).apply()
    }

    fun reset(landscape: Boolean) {
        val p = prefix(landscape)
        prefs.edit()
            .remove(p + "enabled")
            .remove(p + "count")
            .remove(p + "r0y")
            .remove(p + "r1y")
            .remove(p + "r2y")
            .remove(p + "ldx")
            .remove(p + "rdx")
            .remove(p + "ts")
            .apply()
    }

    private fun prefix(landscape: Boolean): String = if (landscape) "land_" else "port_"

    companion object {
        private const val PREFS_NAME = "shanjie_touch_calibration"
    }
}
