package com.shanjie.ime

object KeyKind {
    const val CHAR = 1
    const val SPACE = 2
    const val ENTER = 3
    const val BACKSPACE = 4
    const val DELETE = 5
    const val ESC = 6
}

interface ImeEngine {
    fun key(kind: Int, ch: Int): EngineOutput?
    fun pick(idx: Int): EngineOutput?
    fun setLeftContext(text: String)
    fun reset()
    fun close()
}

class NativeImeEngine private constructor(private var handle: Long) : ImeEngine {
    companion object {
        const val ALL_PACKS_MASK = 0xFF

        fun open(dataDir: String, liuCinPath: String, packsMask: Int = ALL_PACKS_MASK): NativeImeEngine? {
            val h = ShanjieBridge.init(dataDir, liuCinPath, packsMask)
            return if (h == 0L) null else NativeImeEngine(h)
        }
    }

    @Synchronized
    override fun key(kind: Int, ch: Int): EngineOutput? =
        if (handle == 0L) null else ShanjieBridge.key(handle, kind, ch)

    @Synchronized
    override fun pick(idx: Int): EngineOutput? =
        if (handle == 0L) null else ShanjieBridge.pick(handle, idx)

    @Synchronized
    override fun setLeftContext(text: String) {
        if (handle != 0L) ShanjieBridge.setLeftContext(handle, text)
    }

    @Synchronized
    override fun reset() {
        if (handle != 0L) ShanjieBridge.reset(handle)
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            ShanjieBridge.free(handle)
            handle = 0L
        }
    }
}
