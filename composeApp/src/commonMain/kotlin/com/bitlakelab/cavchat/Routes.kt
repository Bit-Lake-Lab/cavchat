package com.bitlakelab.cavchat

/** The screens. A back stack of these drives navigation (Navigation 3). */
sealed interface Route {
    /** The chat: the app's home screen. */
    data object Home : Route
    /** Every tool, as cards. */
    data object Explore : Route
    data object Settings : Route
    /** The model manager, for one task or for all of them. */
    data class Models(val taskId: String? = null) : Route
    data class ModelInfo(val modelId: String) : Route
    /** A feature screen: AI Chat, Prompt Lab, ... */
    data class Task(val taskId: String, val modelId: String? = null) : Route
    data class Benchmark(val modelId: String? = null) : Route
    /** CavCode remote sessions: the account's computers. */
    data object CavCode : Route
    /** One computer: its projects and their sessions. */
    data class CavCodeHost(val hostId: String) : Route
    /** One CavCode session on a computer. */
    data class CavCodeSession(val hostId: String, val sessionId: String) : Route
}
