package io.github.raashid07.knotlocate

import android.content.Context
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.WebView

/** The page view of an incognito tab: fields on web pages ask the keyboard not to remember what is typed. */
class PrivateWebView(context: Context) : WebView(context) {
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs)
        Keyboard.apply(outAttrs, true)
        return connection
    }
}
