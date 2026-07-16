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
package com.android.webapp.service.icon

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.webkit.URLUtil
import androidx.core.graphics.scale
import com.android.webapp.service.minter.ManifestIcon
import com.android.webapp.service.minter.MonogramIconGenerator
import com.android.webapp.service.model.PwaManifest
import com.samskivert.mustache.Mustache
import com.samskivert.mustache.MustacheException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.max

/** Result of [IconProcessor.downloadAndProcessIcons]. */
sealed class IconProcessingResult {
    data class Success(val appIcon: Bitmap) : IconProcessingResult()

    data class Failure(val errorMessage: String, val cause: Exception? = null) :
        IconProcessingResult()
}

/** Parses icons and resolves their URLs against the manifest URI. */
fun resolveIcons(manifest: PwaManifest, manifestUri: URI): List<ManifestIcon> {
    return manifest.icons?.mapNotNull { icon ->
        val src = icon.src
        val resolvedSrc =
            if (URLUtil.isNetworkUrl(src)) {
                src
            } else {
                manifestUri.resolve(src).toString()
            }

        val sizes =
            icon.sizes?.split(" ")?.mapNotNull { size ->
                val parts = size.split("x")
                if (parts.size == 2) {
                    try {
                        parts[0].toInt() to parts[1].toInt()
                    } catch (e: NumberFormatException) {
                        null
                    }
                } else {
                    null
                }
            } ?: emptyList()

        val purpose = icon.purpose?.split(" ")?.toSet() ?: emptySet()

        ManifestIcon(src = resolvedSrc, type = icon.type, sizes = sizes, purpose = purpose)
    } ?: emptyList()
}

/*
 * Processes icons for a PWA, downloading and converting them to PNG format, and synthesizing
 * fallback icons if needed.
 */
object IconProcessor {
    private const val TAG = "IconProcessor"
    private const val MAX_DISPLAY_APP_ICON_SIZE = 256
    private const val MAX_ICON_DIMENSION = 512
    private const val HTTP_TIMEOUT_MS = 10000
    private const val MONOCHROME_ICON_FILENAME = "ic_launcher_monochrome.png"

    /**
     * Downloads and converts manifest icons to [workingDir]/icons/mipmap-$density/... If network
     * icons fail or are empty, synthesizes adaptive monogram fallbacks.
     */
    fun downloadAndProcessIcons(
        manifestUrl: String,
        icons: List<ManifestIcon>,
        workingDir: File,
    ): IconProcessingResult {
        val iconsDir = File(workingDir, "icons")
        if (!iconsDir.exists() && !iconsDir.mkdirs()) {
            return IconProcessingResult.Failure("Failed to create icons directory")
        }

        var appIcon: Bitmap? = null
        var fallbackMaskableFile: File? = null
        var anySuccess = false

        for (icon in icons) {
            if (icon.src.isNullOrEmpty()) {
                continue
            }

            for (sizePair in icon.sizes.sortedByDescending { it.first * it.second }) {
                val density = getDensityForSize(sizePair.first)
                val destDir = File(iconsDir, "res/mipmap-$density")
                if (destDir.exists()) {
                    if (!destDir.isDirectory) {
                        Log.w(TAG, "Path exists but is not a directory: ${destDir.path}")
                        continue
                    }
                } else {
                    if (!destDir.mkdirs()) {
                        Log.e(TAG, "Failed to create directory: ${destDir.path}")
                        continue
                    }
                }

                if (icon.purpose.any { it.equals("monochrome", ignoreCase = true) }) {
                    if (downloadAndConvertIcon(icon.src, File(destDir, MONOCHROME_ICON_FILENAME))) {
                        anySuccess = true
                    }
                }

                if (icon.purpose.any { it.equals("maskable", ignoreCase = true) }) {
                    val destFile = File(destDir, "ic_launcher_foreground.png")
                    if (downloadAndConvertIcon(icon.src, destFile)) {
                        anySuccess = true
                        if (fallbackMaskableFile == null) {
                            fallbackMaskableFile = destFile
                        }
                    }
                }
                if (
                    icon.purpose.isEmpty() ||
                        icon.purpose.any { it.equals("any", ignoreCase = true) }
                ) {
                    val destFile = File(destDir, "ic_launcher.png")
                    if (downloadAndConvertIcon(icon.src, destFile)) {
                        anySuccess = true
                        if (appIcon == null) {
                            appIcon =
                                decodeSampledBitmapFromFile(destFile, MAX_DISPLAY_APP_ICON_SIZE)
                        }
                    }
                }
            }
        }

        if (appIcon == null && fallbackMaskableFile != null) {
            appIcon = decodeSampledBitmapFromFile(fallbackMaskableFile, MAX_DISPLAY_APP_ICON_SIZE)
        }

        if (anySuccess && appIcon != null) {
            return IconProcessingResult.Success(appIcon)
        }

        return try {
            // TODO(b/532515634): add a new atom for logging icon generation here
            Log.i(
                TAG,
                "Manifest icons missing or failed to download; synthesizing fallback monogram icon",
            )
            val fallbackIcons =
                MonogramIconGenerator.generateFallbackIcons(
                    manifestUrl,
                    foregroundSize = MAX_ICON_DIMENSION,
                    dialogSize = MAX_DISPLAY_APP_ICON_SIZE,
                )
            val density = getDensityForSize(MAX_ICON_DIMENSION)
            val destDir = File(iconsDir, "res/mipmap-$density")
            if (!destDir.exists() && !destDir.mkdirs()) {
                return IconProcessingResult.Failure("Failed to create fallback directory")
            }
            val foregroundFile = File(destDir, "ic_launcher_foreground.png")
            foregroundFile.outputStream().use { output ->
                fallbackIcons.launcherForeground.compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            // The foreground icon is monochromatic, so we can reuse it as the monochrome icon.
            val monochromeFile = File(destDir, MONOCHROME_ICON_FILENAME)
            Files.copy(
                foregroundFile.toPath(),
                monochromeFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
            IconProcessingResult.Success(fallbackIcons.dialogIcon)
        } catch (e: Exception) {
            IconProcessingResult.Failure("Failed to generate fallback icon", e)
        }
    }

    /**
     * Walks [workingDir]/icons and atomically copies them into [unpackedTemplateDir]/res/...
     * Conditionally copies ic_launcher.xml when maskable icon exists.
     */
    fun copyIconsToTemplate(workingDir: File, unpackedTemplateDir: File): Boolean {
        val iconsDir = File(workingDir, "icons")
        var hasMaskableIcon = false
        var hasMonochromeIcon = false
        if (iconsDir.exists()) {
            iconsDir
                .walkTopDown()
                .filter { it.isFile }
                .forEach { source ->
                    if (source.name == "ic_launcher_foreground.png") {
                        hasMaskableIcon = true
                    } else if (source.name == MONOCHROME_ICON_FILENAME) {
                        hasMonochromeIcon = true
                    }
                    val relativePath = source.relativeTo(iconsDir)
                    val dest = File(unpackedTemplateDir, relativePath.path)
                    val parentFile =
                        dest.parentFile
                            ?: run {
                                Log.e(TAG, "Failed to get parent file for $dest")
                                return false
                            }
                    if (!parentFile.exists()) {
                        parentFile.mkdirs()
                    }
                    try {
                        Files.copy(
                            source.toPath(),
                            dest.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    } catch (e: IOException) {
                        Log.e(TAG, "Failed to copy icon resource $source", e)
                        return false
                    }
                }
        }

        // Maskable icons are used for the adaptive app icon.
        if (hasMaskableIcon) {
            val adaptiveIconXmlTemplate = File(unpackedTemplateDir, "ic_launcher.xml.mustache")
            if (!adaptiveIconXmlTemplate.exists()) {
                // Should never happen.
                Log.wtf(TAG, "Adaptive icon XML template not found")
                return false
            }

            val destIconXml = File(unpackedTemplateDir, "res/mipmap-anydpi/ic_launcher.xml")
            val parentFile =
                destIconXml.parentFile
                    ?: run {
                        Log.e(TAG, "Failed to get parent file for $destIconXml")
                        return false
                    }
            if (!parentFile.exists()) {
                parentFile.mkdirs()
            }
            try {
                val iconTemplate =
                    adaptiveIconXmlTemplate.reader().use { reader ->
                        Mustache.compiler().compile(reader)
                    }
                destIconXml.writeText(
                    iconTemplate.execute(mapOf("hasMonochromeIcon" to hasMonochromeIcon))
                )
            } catch (e: IOException) {
                Log.e(TAG, "Failed to generate ic_launcher.xml", e)
                return false
            } catch (e: MustacheException) {
                Log.e(TAG, "Failed to execute template for ic_launcher.xml", e)
                return false
            }
        }
        return true
    }

    private fun downloadAndConvertIcon(urlStr: String, destFile: File): Boolean {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(urlStr)
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = HTTP_TIMEOUT_MS
            connection.readTimeout = HTTP_TIMEOUT_MS
            connection.connect()

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "Icon download failed ($urlStr): HTTP ${connection.responseCode}")
                return false
            }

            // Download to a temp file first to convert the source image format into a PNG before
            // writing to destFile.
            val tempFile = File.createTempFile("icon", null, destFile.parentFile)
            try {
                connection.inputStream.use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                }
                val bitmap =
                    decodeSampledBitmapFromFile(tempFile, MAX_ICON_DIMENSION) ?: return false
                destFile.outputStream().use { output ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
                bitmap.recycle()
                return true
            } finally {
                tempFile.delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error downloading icon", e)
            return false
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Loads an image from a [File] while capping its maximum size at [maxDim]. It's used to prevent
     * excessive memory usage while loading image files downloaded from the Internet.
     */
    private fun decodeSampledBitmapFromFile(file: File, maxDim: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)

        var w = options.outWidth
        var h = options.outHeight
        var inSampleSize = 1
        // Keep dimensions >= maxDim to avoid upscaling later, but reduce memory usage.
        // We stop when dividing by 2 would make it smaller than maxDim.
        while (w / 2 >= maxDim && h / 2 >= maxDim) {
            w /= 2
            h /= 2
            inSampleSize *= 2
        }

        options.inJustDecodeBounds = false
        options.inSampleSize = inSampleSize

        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null

        // If the bitmap is still larger than maxDim (due to power of 2 steps), scale it down
        // exactly.
        if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val scale = maxDim.toFloat() / max(bitmap.width, bitmap.height)
            val scaledWidth = (bitmap.width * scale).toInt()
            val scaledHeight = (bitmap.height * scale).toInt()
            val scaled = bitmap.scale(scaledWidth, scaledHeight)
            if (scaled != bitmap) {
                bitmap.recycle()
            }
            return scaled
        }
        return bitmap
    }

    private fun getDensityForSize(size: Int): String =
        when {
            size >= 192 -> "xxxhdpi"
            size >= 144 -> "xxhdpi"
            size >= 96 -> "xhdpi"
            size >= 72 -> "hdpi"
            else -> "mdpi"
        }
}
