package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardTest {
    @Test
    fun onlyIncognitoAsksTheKeyboardNotToLearn() {
        val go = 2 // EditorInfo.IME_ACTION_GO
        assertEquals(go or 0x1000000, Keyboard.options(go, incognito = true))
        assertEquals(go, Keyboard.options(go or 0x1000000, incognito = false))
    }
}
