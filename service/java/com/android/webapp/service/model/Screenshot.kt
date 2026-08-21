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

package com.android.webapp.service.model

import android.os.Parcel
import android.os.Parcelable
import android.util.Log
import java.net.URI

// Prefer manual Parcelable over @Parcelize to avoid adding kotlin-parcelize-runtime as a
// dependency. The dependency is also not available without adding visibility.
data class Screenshot(
    val url: String,
    val formFactor: FormFactor? = null,
    val aspectRatio: Float? = null,
    val label: String? = null,
) : Parcelable {
    enum class FormFactor {
        WIDE,
        NARROW,
    }

    constructor(
        parcel: Parcel
    ) : this(
        parcel.readString()!!,
        FormFactor.entries.getOrNull(parcel.readInt()),
        parcel.readFloat().let { if (it.isNaN()) null else it },
        parcel.readString(),
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(url)
        parcel.writeInt(formFactor?.ordinal ?: -1)
        parcel.writeFloat(aspectRatio ?: Float.NaN)
        parcel.writeString(label)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<Screenshot> {
        override fun createFromParcel(parcel: Parcel): Screenshot = Screenshot(parcel)

        override fun newArray(size: Int): Array<Screenshot?> = arrayOfNulls(size)
    }
}

object ScreenshotParser {
    private const val TAG = "ScreenshotParser"

    fun parseScreenshots(
        manifestScreenshots: List<PwaManifestScreenshot>?,
        manifestUrl: String,
    ): List<Screenshot> {
        if (manifestScreenshots.isNullOrEmpty()) return emptyList()

        val manifestUri =
            try {
                URI(manifestUrl)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse manifest URL: $manifestUrl", e)
                return emptyList()
            }

        return manifestScreenshots.mapNotNull { manifestScreenshot ->
            val platform = manifestScreenshot.platform?.trim()?.lowercase()
            if (!platform.isNullOrEmpty() && platform != "android") {
                return@mapNotNull null
            }

            val src = manifestScreenshot.src ?: return@mapNotNull null
            if (src.isBlank()) return@mapNotNull null

            val url =
                try {
                    manifestUri.resolve(src).toString()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to resolve screenshot URL: $src", e)
                    return@mapNotNull null
                }

            Screenshot(
                url = url,
                formFactor = parseFormFactor(manifestScreenshot.formFactor),
                aspectRatio = parseAspectRatio(manifestScreenshot.sizes),
                label = parseLabel(manifestScreenshot.label),
            )
        }
    }

    private fun parseFormFactor(formFactorStr: String?): Screenshot.FormFactor? {
        return when (formFactorStr?.trim()?.lowercase()) {
            "wide" -> Screenshot.FormFactor.WIDE
            "narrow" -> Screenshot.FormFactor.NARROW
            else -> null
        }
    }

    private fun parseAspectRatio(sizesStr: String?): Float? {
        if (sizesStr.isNullOrEmpty()) return null

        val primarySize = sizesStr.trim().substringBefore(" ")
        val dimensions = primarySize.split("x", ignoreCase = true)

        if (dimensions.size == 2) {
            val w = dimensions[0].toFloatOrNull()
            val h = dimensions[1].toFloatOrNull()

            if (w != null && h != null && w > 0 && h > 0) {
                return w / h
            } else {
                Log.w(TAG, "Failed to parse screenshot sizes into valid numbers: $sizesStr")
            }
        } else {
            Log.w(TAG, "Invalid screenshot sizes format: $sizesStr")
        }
        return null
    }

    private fun parseLabel(labelStr: String?): String? {
        return labelStr?.trim()?.ifEmpty { null }
    }
}
