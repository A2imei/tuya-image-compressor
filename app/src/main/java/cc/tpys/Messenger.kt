package cc.tpys

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Shows a short, untimed user facing message.
 *
 * A toast is limited to two lines on Android 12 and later, which clips longer
 * translations, so messages are shown in a snackbar that wraps freely.
 */
class Messenger(private val sink: (String) -> Unit) {

    fun post(text: String) {
        if (text.isNotBlank()) sink(text)
    }
}

/** Messenger of the current composition; a no-op outside a host that provides one. */
val LocalMessenger = staticCompositionLocalOf { Messenger { } }
