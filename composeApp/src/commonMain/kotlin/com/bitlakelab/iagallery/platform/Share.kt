package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable

/** Copies text to the clipboard. */
@Composable
expect fun rememberClipboard(): (String) -> Unit

/** Opens the platform's share sheet for text (desktop: copies it). Returns whether a sheet opened. */
@Composable
expect fun rememberTextSharer(): (String) -> Boolean
