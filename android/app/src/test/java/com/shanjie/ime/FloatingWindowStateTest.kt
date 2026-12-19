package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FloatingWindowStateTest {
    @Test fun insetsPlans() {
        val box = IRect(150, 1600, 850, 2300)
        assertEquals(FloatInsetsPlan(2400, 2400, box), FloatingWindowState.plan(true, 2400, box, 1700))
        val fixed = FloatInsetsPlan(1700, 1700, null)
        assertEquals(fixed, FloatingWindowState.plan(false, 2400, box, 1700))
        assertEquals(fixed, FloatingWindowState.plan(true, 2400, null, 1700))
    }

    // ponytail: JVM tests lack an Android runtime, so these checks guard the service's platform call sites.
    private fun serviceSource(): String {
        val relative = "src/main/java/com/shanjie/ime/ShanjieImeService.kt"
        val cwd = File(requireNotNull(System.getProperty("user.dir")))
        return listOf(File(cwd, relative), File(cwd, "app/$relative"), File(cwd, "android/app/$relative"))
            .first { it.isFile }.readText().replace("\r\n", "\n")
    }

    @Test fun fixedLayoutRestoresOnlyCapturedWindowSize() {
        val source = serviceSource()
        val layout = source.substringAfter("private fun applyFloatingLayout() {").substringBefore("private fun restoreWindowSize()")
        val fixed = layout.substringAfter("} else {\n                restoreWindowSize()")
        assertTrue(layout.contains("if (savedWindowSize == null)"))
        assertTrue(layout.contains("it.width to it.height"))
        assertFalse(fixed.contains("setLayout("))
        val restore = source.substringAfter("private fun restoreWindowSize() {").substringBefore("private fun restoreInputParentHeight()")
        assertTrue(restore.contains("savedWindowSize ?: return"))
        assertTrue(restore.contains("imeWindow.setLayout(size.first, size.second)"))
    }

    @Test fun rotationRestoresBeforeFrameworkReconfigurationAndRecapturesAfterward() {
        val source = serviceSource()
        val config = source.substringAfter("override fun onConfigurationChanged(newConfig: Configuration) {")
            .substringBefore("private fun isLandscape()")
        val guard = config.indexOf("changingConfiguration = true")
        val restore = config.indexOf("runCatching { restoreWindowSize() }")
        val framework = config.indexOf("super.onConfigurationChanged(newConfig)")
        val unguard = config.indexOf("changingConfiguration = false")
        val reapply = config.indexOf("updateKeyboardVisibility()")
        assertTrue(guard >= 0 && guard < restore && restore < framework && framework < unguard && unguard < reapply)
        assertTrue(config.contains("savedWindowSize = null"))
        val layout = source.substringAfter("private fun applyFloatingLayout() {").substringBefore("private fun restoreWindowSize()")
        assertTrue(layout.indexOf("if (changingConfiguration) return") in 0 until layout.indexOf("if (savedWindowSize == null)"))
        val restoreMethod = source.substringAfter("private fun restoreWindowSize() {").substringBefore("private fun restoreInputParentHeight()")
        assertTrue(restoreMethod.contains("savedWindowSize = null"))
    }

    @Test fun fixedAndFallbackInsetsCallsAreProtected() {
        val method = serviceSource().substringAfter("override fun onComputeInsets(outInsets: Insets) {")
            .substringBefore("private fun refreshTouchCalibration()")
        val fixed = method.substringAfter("if (!floating) {").substringBefore("return")
        assertTrue(fixed.contains("runCatching { super.onComputeInsets(outInsets) }"))
        assertFalse(fixed.contains("outInsets."))
        val fallback = method.substringAfterLast("}.onFailure {\n            Log.w(TAG")
        assertTrue(fallback.contains("floating = false"))
        assertTrue(fallback.contains("runCatching { applyFloatingLayout() }"))
        assertTrue(fallback.contains("runCatching { super.onComputeInsets(outInsets) }"))
    }

    @Test fun hardwareAndToggle() {
        assertFalse(FloatingWindowState.effectiveFloating(true, true))
        assertTrue(FloatingWindowState.effectiveFloating(true, false))
        assertFalse(FloatingWindowState.effectiveFloating(false, false))
        val original = FloatState(false, 0.2f, 0.3f)
        val toggled = FloatingWindowState.toggled(original)
        assertEquals(FloatState(true, 0.2f, 0.3f), toggled)
        assertEquals(original, FloatingWindowState.toggled(toggled))
    }
}
