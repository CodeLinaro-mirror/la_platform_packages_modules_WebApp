/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.webapp.service.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.core.graphics.scale
import java.net.HttpURLConnection
import java.net.URL

/** Shared utility for downloading, decoding, and downsampling web images and icons into memory. */
object ImageLoader {
    private const val TAG = "ImageLoader"
    const val DEFAULT_HTTP_TIMEOUT_MS: Int = 10000
    const val DEFAULT_MAX_DOWNLOAD_BYTES: Long = 10 * 1024 * 1024 // 10MB
    const val DEFAULT_MAX_DIMENSION: Int = 1024

    /** Downloads an image from [urlStr] and decodes it to a [Bitmap] capped at [maxDim]. */
    fun downloadAndDecode(
        urlStr: String,
        maxDim: Int = DEFAULT_MAX_DIMENSION,
        maxBytes: Long = DEFAULT_MAX_DOWNLOAD_BYTES,
        timeoutMs: Int = DEFAULT_HTTP_TIMEOUT_MS,
    ): Bitmap? {
        require(maxDim > 0) { "maxDim must be positive: $maxDim" }
        val bytes = downloadImage(urlStr, timeoutMs, maxBytes) ?: return null
        val inSampleSize = calculateInSampleSize(bytes, maxDim) ?: return null

        val options = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val scaled = scaleBitmap(bitmap, maxDim)
        if (scaled != bitmap) {
            bitmap.recycle()
        }
        return scaled
    }

    /** Scales [bitmap] so that its maximum dimension does not exceed [maxDim]. */
    fun scaleBitmap(bitmap: Bitmap, maxDim: Int): Bitmap {
        require(maxDim > 0) { "maxDim must be positive: $maxDim" }
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= maxDim) {
            return bitmap
        }
        val scale = maxDim.toFloat() / maxSide
        val scaledWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val scaledHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return bitmap.scale(scaledWidth, scaledHeight)
    }

    private fun calculateInSampleSize(bytes: ByteArray, maxDim: Int): Int? {
        // Read dimensions only without allocating memory for pixels.
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null

        var maxSide = maxOf(options.outWidth, options.outHeight)
        var inSampleSize = 1
        // Keep halving maxSide until smaller than maxDim.
        while (maxSide / 2 >= maxDim) {
            maxSide /= 2
            inSampleSize *= 2
        }
        return inSampleSize
    }

    /**
     * Downloads an image from [urlStr] and returns it as a byte array, enforcing size limits and
     * timeouts.
     */
    private fun downloadImage(
        urlStr: String,
        timeoutMs: Int = DEFAULT_HTTP_TIMEOUT_MS,
        maxBytes: Long = DEFAULT_MAX_DOWNLOAD_BYTES,
    ): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection =
                (URL(urlStr).openConnection() as? HttpURLConnection)?.apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                }
                    ?: run {
                        Log.w(TAG, "URL is not an HTTP URL: $urlStr")
                        return null
                    }

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "Image download failed ($urlStr): HTTP ${connection.responseCode}")
                return null
            }

            val contentLength = connection.contentLengthLong
            if (contentLength > maxBytes) {
                Log.w(
                    TAG,
                    "Image $urlStr content length ($contentLength) exceeds maxBytes ($maxBytes)",
                )
                return null
            }

            val bytes =
                connection.inputStream.use { input -> input.readNBytes((maxBytes + 1).toInt()) }
            if (bytes.size > maxBytes) {
                Log.w(TAG, "Image $urlStr exceeded maxBytes ($maxBytes) during download")
                return null
            }
            if (bytes.isEmpty()) {
                return null
            }
            bytes
        } catch (e: Exception) {
            Log.w(TAG, "Error downloading image $urlStr", e)
            null
        } finally {
            connection?.disconnect()
        }
    }
}
