package com.shanjie.ime

data class FloatInsetsPlan(val contentTop: Int, val visibleTop: Int, val touchable: IRect?)

object FloatingWindowState {
    fun plan(floating: Boolean, windowH: Int, box: IRect?, keyboardTop: Int): FloatInsetsPlan =
        if (floating && box != null) FloatInsetsPlan(windowH, windowH, FloatingGeometry.touchRegionRect(box))
        else FloatInsetsPlan(keyboardTop, keyboardTop, null)

    fun effectiveFloating(saved: Boolean, compactHardware: Boolean): Boolean = saved && !compactHardware
    fun toggled(state: FloatState): FloatState = state.copy(mode = !state.mode)
}
