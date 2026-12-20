package com.shanjie.ime

import android.content.SharedPreferences

data class FloatState(val mode: Boolean, val fx: Float, val fy: Float, val fw: Float = 0.86f, val fh: Float = 1f)

class FloatingPrefs(private val prefs: SharedPreferences) {
    fun load(landscape: Boolean): FloatState {
        val suffix = if (landscape) "l" else "p"
        val mode = try { prefs.getBoolean("float_mode_$suffix", false) } catch (_: ClassCastException) { false }
        fun readFraction(key: String, default: Float): Float {
            val value = try { prefs.getFloat(key, default) } catch (_: ClassCastException) { default }
            return if (value.isFinite() && value in 0f..1f) value else default
        }
        return FloatState(mode, readFraction("float_fx_$suffix", 0.5f), readFraction("float_fy_$suffix", 1f), readFraction("float_fw_$suffix", 0.86f), loadScale("float_fh_$suffix"))
    }

    private fun loadScale(key: String): Float {
        val v = try { prefs.getFloat(key, 1f) } catch (_: ClassCastException) { 1f }
        return if (v.isFinite()) v.coerceIn(0.6f, 1.8f) else 1f
    }

    fun save(landscape: Boolean, state: FloatState) {
        val suffix = if (landscape) "l" else "p"
        prefs.edit().putBoolean("float_mode_$suffix", state.mode)
            .putFloat("float_fx_$suffix", state.fx).putFloat("float_fy_$suffix", state.fy)
            .putFloat("float_fw_$suffix", state.fw).putFloat("float_fh_$suffix", state.fh).apply()
    }
}
