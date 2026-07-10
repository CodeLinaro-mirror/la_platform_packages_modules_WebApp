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
package com.android.webapp.service.minter

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.createBitmap
import com.google.common.net.InternetDomainName
import java.net.URI
import kotlin.math.max
import kotlin.math.roundToInt

data class FallbackIcons(
    val launcherForeground: Bitmap, // Just the letter on transparent canvas
    val dialogIcon: Bitmap, // The letter on a white circle background
)

/**
 * Synthesizes a monogram fallback icon foreground and a dialog icon with a white circle background.
 * Triggered when manifest declares icons: [] or when all network icon retrievals fail.
 */
object MonogramIconGenerator {
    private const val TAG = "MonogramIconGenerator"

    private const val GENERATED_ICON_FONT_SIZE_RATIO = 0.5f

    // Grey-700 for contrast against light/white adaptive backgrounds
    private const val DEFAULT_TEXT_COLOR = 0xFF5F6368.toInt()

    fun generateFallbackIcons(
        manifestUrl: String,
        foregroundSize: Int,
        dialogSize: Int,
    ): FallbackIcons {
        val rawText = resolveDomainName(manifestUrl)
        val letter = getInitialLetter(rawText)

        // 1. Create transparent foreground icon (foregroundSize x foregroundSize)
        val foreground = createMonogramBitmap(letter, foregroundSize, drawBackground = false)

        // 2. Create dialog icon with white circle background (dialogSize x dialogSize)
        val dialogIcon = createMonogramBitmap(letter, dialogSize, drawBackground = true)

        return FallbackIcons(foreground, dialogIcon)
    }

    private fun createMonogramBitmap(letter: String, size: Int, drawBackground: Boolean): Bitmap {
        val fontSizePx = (size * GENERATED_ICON_FONT_SIZE_RATIO).roundToInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)

        if (drawBackground) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, bgPaint)
        }

        val textPaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = DEFAULT_TEXT_COLOR
                isFakeBoldText = true
                textSize = fontSizePx.toFloat()
                textAlign = Paint.Align.CENTER
            }

        val metrics = textPaint.fontMetrics
        val fontMaxHeight = metrics.bottom - metrics.top
        val textTop = max((size - fontMaxHeight) / 2f, 0f)
        val baselineY = textTop - metrics.top

        canvas.drawText(letter, size / 2f, baselineY, textPaint)
        return bitmap
    }

    @VisibleForTesting
    fun resolveDomainName(urlStr: String): String {
        val host =
            try {
                URI(urlStr).host
            } catch (e: Exception) {
                null
            }
        if (host.isNullOrEmpty()) return urlStr
        return try {
            InternetDomainName.from(host).topPrivateDomain().toString()
        } catch (e: Exception) {
            host
        }
    }

    @VisibleForTesting
    fun getInitialLetter(text: String): String {
        return if (text.isEmpty()) "" else text.first().uppercase()
    }
}
