package com.shanjie.ime

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShanjieBridgeTest {
    @Test fun appCompilesAgainstSharedBridgeWithoutLoadingNativeLibrary() {
        val key = ShanjieBridge::class.java.getDeclaredMethod(
            "key", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        )
        assertTrue(Modifier.isNative(key.modifiers))
        assertEquals(EngineOutput::class.java, key.returnType)
    }
}
