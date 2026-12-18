package com.bitlakelab.iagallery.platform

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.UIKit.UIUserInterfaceIdiomPad
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy

/** Presents UIKit controllers (pickers, share sheets) over the Compose view. */
internal object IosPresenter {
    private fun keyWindow(): UIWindow? =
        UIApplication.sharedApplication.connectedScenes
            .filterIsInstance<UIWindowScene>()
            .flatMap { scene -> scene.windows.filterIsInstance<UIWindow>() }
            .let { windows -> windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull() }

    fun topViewController(): UIViewController? {
        var top = keyWindow()?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        return top
    }

    fun present(controller: UIViewController) {
        dispatch_async(dispatch_get_main_queue()) {
            val top = topViewController() ?: return@dispatch_async
            if (UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad) {
                controller.popoverPresentationController?.let { popover ->
                    popover.sourceView = top.view
                    popover.sourceRect = top.view.bounds
                    popover.permittedArrowDirections = 0u
                }
            }
            top.presentViewController(controller, animated = true, completion = null)
        }
    }
}

internal fun onMain(block: () -> Unit) = dispatch_async(dispatch_get_main_queue(), block)

internal fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
