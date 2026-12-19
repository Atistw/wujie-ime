package com.shanjie.ime

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test

class FloatingPrefsTest {
    private class MemoryPrefs : SharedPreferences {
        val values = mutableMapOf<String, Any>()
        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String, defValue: String?): String? = values[key] as String? ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = values[key] as MutableSet<String>? ?: defValues
        override fun getInt(key: String, defValue: Int): Int = values[key] as Int? ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as Long? ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as Float? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as Boolean? ?: defValue
        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = Editor()
        inner class Editor : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean {
                if (clear) values.clear()
                pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                return true
            }
            override fun apply() { commit() }
        }
    }

    @Test fun orientationsAndDefaults() {
        val memory = MemoryPrefs()
        val prefs = FloatingPrefs(memory)
        assertEquals(FloatState(false, 0.5f, 1f), prefs.load(false))
        val portrait = FloatState(true, 0.2f, 0.3f)
        val landscape = FloatState(false, 0.8f, 0.9f)
        prefs.save(false, portrait)
        prefs.save(true, landscape)
        prefs.save(false, portrait)
        assertEquals(portrait, prefs.load(false))
        assertEquals(landscape, prefs.load(true))
    }

    @Test fun invalidValuesAndTypesUseDefaultsWithoutWriting() {
        val memory = MemoryPrefs()
        val prefs = FloatingPrefs(memory)
        prefs.save(false, FloatState(true, Float.NaN, 1.7f))
        assertEquals(FloatState(true, 0.5f, 1f), prefs.load(false))
        memory.values["float_fx_p"] = Float.NEGATIVE_INFINITY
        memory.values["float_fy_p"] = -0.1f
        memory.values["float_mode_p"] = "wrong"
        val before = memory.values.toMap()
        assertEquals(FloatState(false, 0.5f, 1f), prefs.load(false))
        assertEquals(before, memory.values)
        memory.values["float_fx_p"] = "wrong"
        memory.values["float_fy_p"] = 2
        assertEquals(FloatState(false, 0.5f, 1f), prefs.load(false))
    }
}
