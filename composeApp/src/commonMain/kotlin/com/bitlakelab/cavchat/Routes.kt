package com.bitlakelab.cavchat

/** The screens. A back stack of these drives navigation (Navigation 3). */
sealed interface Route {
    /** The chat: the app's home screen. */
    data object Home : Route
    data object Settings : Route
    /** Settings › Skills: the built-in and added skills. */
    data object Skills : Route
    /** CavCode remote sessions: the account's computers. */
    data object CavCode : Route
    /** One computer: its projects and their sessions. */
    data class CavCodeHost(val hostId: String) : Route
    /** One CavCode session on a computer. */
    data class CavCodeSession(val hostId: String, val sessionId: String) : Route
}
