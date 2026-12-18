package com.bitlakelab.iagallery.platform

import androidx.compose.runtime.Composable

/** A file the user picked or captured, read into memory. Images are JPEG or PNG, at most ~2K a side. */
class PickedFile(val name: String, val mime: String, val bytes: ByteArray)

enum class PickKind { Image, Video, Audio, Document, Json, Any }

/** Returns a function that opens the platform's picker for [kind]; [onPicked] runs on the main thread. */
@Composable
expect fun rememberFilePicker(kind: PickKind, onPicked: (PickedFile) -> Unit): () -> Unit

/** Returns a function that opens the camera for a photo, or null where there is no camera (desktop, simulator). */
@Composable
expect fun rememberCameraCapture(onPicked: (PickedFile) -> Unit): (() -> Unit)?
