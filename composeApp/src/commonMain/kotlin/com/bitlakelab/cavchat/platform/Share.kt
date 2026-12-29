package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable

/** Copies text to the clipboard. */
@Composable
expect fun rememberClipboard(): (String) -> Unit

/** Opens the platform's share sheet for text (desktop: copies it). Returns whether a sheet opened. */
@Composable
expect fun rememberTextSharer(): (String) -> Boolean

/**
 * Saves a copy of a file where the user says: (its path on this device, the name to propose).
 * Phones ask with the system's document picker; the desktop with its save dialog.
 */
@Composable
expect fun rememberFileSaver(): (String, String) -> Unit

/** Opens the share sheet with a file (its path, its name), or null where there is none (desktop). */
@Composable
expect fun rememberFileSharer(): ((String, String) -> Unit)?
