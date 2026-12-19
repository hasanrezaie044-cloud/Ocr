/**
    Copyright 2020 ZynkSoftware SRL

    Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
    associated documentation files (the "Software"), to deal in the Software without restriction,
    including without limitation the rights to use, copy, modify, merge, publish, distribute,
    sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all copies or
    substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED,
    INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
    NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
    DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.zynksoftware.documentscanner.common.extensions

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import java.util.*

internal fun Mat.toBitmap(): Bitmap {
    val mat = this
    require(!mat.empty()) { "Cannot convert an empty cropped Mat" }
    require(mat.depth() == CvType.CV_8U && mat.channels() in listOf(1, 3, 4)) {
        "Unsupported cropped Mat type: ${mat.type()}"
    }
    // Always allocate mutable software pixels, never a hardware-backed bitmap.
    val bitmap = Bitmap.createBitmap(mat.cols(), mat.rows(), Bitmap.Config.ARGB_8888)
    try {
        Utils.matToBitmap(mat, bitmap)
        return bitmap
    } catch (error: Exception) {
        bitmap.recycle()
        throw error
    }
}

internal fun MatOfPoint2f.scaleRectangle(scale: Double): MatOfPoint2f {
    val originalPoints = this.toList()
    val resultPoints: MutableList<Point> = ArrayList()
    for (point in originalPoints) {
        resultPoints.add(Point(point.x * scale, point.y * scale))
    }
    val result = MatOfPoint2f()
    result.fromList(resultPoints)
    return result
}