package io.github.raashid07.knotlocate

import android.view.inputmethod.EditorInfo

/** Asks the keyboard not to learn or suggest from what is typed in incognito. Keyboards are free to ignore it. */
object Keyboard {
    // EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, a constant that older Android versions simply ignore.
    private const val NO_LEARNING = 0x1000000

    fun options(base: Int, incognito: Boolean): Int = if (incognito) base or NO_LEARNING else base and NO_LEARNING.inv()

    fun apply(info: EditorInfo, incognito: Boolean) {
        info.imeOptions = options(info.imeOptions, incognito)
    }
}
