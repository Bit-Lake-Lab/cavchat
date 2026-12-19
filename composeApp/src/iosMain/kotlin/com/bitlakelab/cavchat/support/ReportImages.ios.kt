package com.bitlakelab.cavchat.support

import com.bitlakelab.cavchat.platform.toByteArray
import com.bitlakelab.cavchat.platform.toNSData
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.UIColor
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIRectFill

/** UIKit: drawn smaller on white with the orientation baked in, encoded as JPEG. */
actual fun platformJpegEncoder(): JpegEncoder = JpegEncoder { bytes, maxSide, quality ->
    val image = UIImage.imageWithData(bytes.toNSData()) ?: return@JpegEncoder null
    val (w, h) = image.size.useContents { width to height }
    if (w <= 0.0 || h <= 0.0) return@JpegEncoder null
    val ratio = minOf(maxSide / w, maxSide / h, 1.0)
    val width = maxOf(1.0, w * ratio)
    val height = maxOf(1.0, h * ratio)
    val format = UIGraphicsImageRendererFormat.defaultFormat().apply {
        scale = 1.0
        opaque = true
    }
    val scaled = UIGraphicsImageRenderer(size = CGSizeMake(width, height), format = format).imageWithActions {
        UIColor.whiteColor.setFill()
        UIRectFill(CGRectMake(0.0, 0.0, width, height))
        image.drawInRect(CGRectMake(0.0, 0.0, width, height))
    }
    UIImageJPEGRepresentation(scaled, quality / 100.0)?.toByteArray()
}
