package io.github.cwripley1.chadhello.signin

import androidx.compose.runtime.staticCompositionLocalOf

/** Where the screens reach ChadHello's server. Screen tests point it at a fake server on the computer. */
val LocalServerAddress = staticCompositionLocalOf { SERVER_URL }

/** How many accounts ChadHello's server takes. It's set on the server, as MAX_USERS. */
const val SERVER_ACCOUNTS = 5

/**
 * Why Botany can't use ChadHello's server right now, in words to show, or null when it can.
 * It keeps the user's keys only there. [name] is null for someone who skipped signing in.
 */
fun serverNeed(name: String?, expired: Boolean, hasSession: Boolean, full: Boolean): String? = when {
    hasSession -> null
    name == null -> "Sign in with Google on the Homes tab to use this. Your keys are kept encrypted on ChadHello's server, never on this phone."
    expired -> "Your sign-in to ChadHello's server ran out. Sign in again on the Homes tab."
    full -> "ChadHello's server is full. It takes $SERVER_ACCOUNTS accounts, and there's no room for yours yet."
    else -> "ChadHello's server couldn't sign you in. On the Homes tab, sign out, then sign in with Google again."
}

const val SIGN_IN_AGAIN = "Your server needs you to sign in again. On the Homes tab, sign out if you're signed in, then sign in with Google."
