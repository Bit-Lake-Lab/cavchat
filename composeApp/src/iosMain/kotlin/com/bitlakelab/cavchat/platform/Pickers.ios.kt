package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.UniformTypeIdentifiers.UTTypeImage
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypeZIP
import platform.UniformTypeIdentifiers.UTTypeMovie
import platform.UniformTypeIdentifiers.UTTypePDF
import platform.UniformTypeIdentifiers.UTTypeText
import platform.darwin.NSObject

private const val MAX_EDGE = 2048.0

/** UIKit holds picker delegates weakly: keep them here until their picker finishes. */
private val liveDelegates = mutableSetOf<NSObject>()

private class DocumentDelegate(private val onUrl: (NSURL) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        liveDelegates.remove(this)
        didPickDocumentsAtURLs.filterIsInstance<NSURL>().firstOrNull()?.let(onUrl)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        liveDelegates.remove(this)
    }
}

private fun readUrl(url: NSURL): PickedFile? {
    val scoped = url.startAccessingSecurityScopedResource()
    try {
        val data = NSData.dataWithContentsOfURL(url) ?: return null
        val name = url.lastPathComponent ?: "file"
        val mime = url.pathExtension?.let { UTType.typeWithFilenameExtension(it)?.preferredMIMEType } ?: "application/octet-stream"
        return PickedFile(name, mime, data.toByteArray())
    } finally {
        if (scoped) url.stopAccessingSecurityScopedResource()
    }
}

/** Re-encodes to JPEG (HEIC is not for models), bakes in the orientation, caps the size. */
internal fun normalizedJpeg(image: UIImage): ByteArray? {
    val (w, h) = image.size.useContents { width to height }
    if (w <= 0.0 || h <= 0.0) return null
    val ratio = minOf(MAX_EDGE / w, MAX_EDGE / h, 1.0)
    val format = UIGraphicsImageRendererFormat.defaultFormat().apply { scale = 1.0 }
    val renderer = UIGraphicsImageRenderer(size = CGSizeMake(w * ratio, h * ratio), format = format)
    val scaled = renderer.imageWithActions { image.drawInRect(CGRectMake(0.0, 0.0, w * ratio, h * ratio)) }
    return UIImageJPEGRepresentation(scaled, 0.9)?.toByteArray()
}

private class PhotoDelegate(private val onImage: (PickedFile) -> Unit) : NSObject(), PHPickerViewControllerDelegateProtocol {
    override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
        picker.dismissViewControllerAnimated(true, completion = null)
        liveDelegates.remove(this)
        val provider = didFinishPicking.filterIsInstance<PHPickerResult>().firstOrNull()?.itemProvider ?: return
        provider.loadDataRepresentationForTypeIdentifier(UTTypeImage.identifier) { data: NSData?, _ ->
            val image = data?.let { UIImage.imageWithData(it) } ?: return@loadDataRepresentationForTypeIdentifier
            normalizedJpeg(image)?.let { bytes -> onMain { onImage(PickedFile("photo.jpg", "image/jpeg", bytes)) } }
        }
    }
}

private class CameraDelegate(private val onImage: (PickedFile) -> Unit) :
    NSObject(), UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {
    override fun imagePickerController(picker: UIImagePickerController, didFinishPickingMediaWithInfo: Map<Any?, *>) {
        picker.dismissViewControllerAnimated(true, completion = null)
        liveDelegates.remove(this)
        val image = didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage ?: return
        normalizedJpeg(image)?.let { onImage(PickedFile("photo.jpg", "image/jpeg", it)) }
    }

    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
        picker.dismissViewControllerAnimated(true, completion = null)
        liveDelegates.remove(this)
    }
}

@Composable
actual fun rememberFilePicker(kind: PickKind, onPicked: (PickedFile) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onPicked)
    return remember(kind) {
        {
            if (kind == PickKind.Image) {
                val picker = PHPickerViewController(configuration = PHPickerConfiguration().apply {
                    filter = PHPickerFilter.imagesFilter
                    selectionLimit = 1
                })
                val delegate = PhotoDelegate { callback(it) }
                liveDelegates += delegate
                picker.delegate = delegate
                IosPresenter.present(picker)
            } else {
                val types = when (kind) {
                    PickKind.Audio -> listOf(UTTypeAudio)
                    PickKind.Video -> listOf(UTTypeMovie)
                    PickKind.Document -> listOf(UTTypeText, UTTypePDF, UTTypeJSON)
                    // plain text, source code and JSON all conform to public.text
                    PickKind.Text -> listOf(UTTypeText)
                    PickKind.Json -> listOf(UTTypeJSON, UTTypeText)
                    PickKind.Zip -> listOf(UTTypeZIP)
                    else -> listOf(UTTypeItem)
                }
                val picker = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
                val delegate = DocumentDelegate { url -> readUrl(url)?.let { f -> onMain { callback(f) } } }
                liveDelegates += delegate
                picker.delegate = delegate
                IosPresenter.present(picker)
            }
        }
    }
}

@Composable
actual fun rememberCameraCapture(onPicked: (PickedFile) -> Unit): (() -> Unit)? {
    val callback by rememberUpdatedState(onPicked)
    val source = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
    if (!UIImagePickerController.isSourceTypeAvailable(source)) return null
    return remember {
        {
            val picker = UIImagePickerController().apply { sourceType = source }
            val delegate = CameraDelegate { callback(it) }
            liveDelegates += delegate
            picker.delegate = delegate
            IosPresenter.present(picker)
        }
    }
}

/** A skill comes as a zip or a SKILL.md on iOS. */
@Composable
actual fun rememberFolderPicker(maxFiles: Int, maxBytes: Long, onPicked: (PickedFolder) -> Unit): (() -> Unit)? = null
