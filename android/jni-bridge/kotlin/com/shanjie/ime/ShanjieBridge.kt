package com.shanjie.ime

data class EngineOutput(
    val commit: String,
    val preedit: String,
    val candidates: Array<String>,
    val handled: Boolean,
)

object ShanjieBridge {
    init {
        System.loadLibrary("shanjie_android")
    }

    external fun init(dataDir: String, liuCinPath: String, packsMask: Int): Long
    external fun key(handle: Long, kind: Int, ch: Int): EngineOutput?
    external fun keyWithTouch(handle: Long, kind: Int, ch: Int, altCh: Int, altRatio: Float): EngineOutput?
    external fun nextKeyWeights(handle: Long): FloatArray?
    external fun pick(handle: Long, idx: Int): EngineOutput?
    external fun setLeftContext(handle: Long, text: String)
    external fun reset(handle: Long)
    external fun free(handle: Long)
}
