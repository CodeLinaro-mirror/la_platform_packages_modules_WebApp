/*
 * Copyright (C) 2025 The Android Open Source Project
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

import androidx.annotation.Keep
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A class that is mapped to a PWA manifest. All fields should be kept optional since PWA manifest
 * format is not strictly applied in browser implementations.
 *
 * PWA specifications: https://developer.mozilla.org/en-US/docs/Web/Progressive_web_apps/Manifest
 */
@Keep // Prevent this class from being optimized out by R8.
@Serializable
data class PwaManifest(
    @SerialName("name") val name: String? = null,
    @SerialName("short_name") val shortName: String? = null,
    @SerialName("start_url") val startUrl: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("display") val display: String? = null,
    @SerialName("background_color") val backgroundColor: String? = null,
    @SerialName("theme_color") val themeColor: String? = null,
    @SerialName("theme_color_dark") val themeColorDark: String? = null,
    @SerialName("navigation_color") val navigationColor: String? = null,
    @SerialName("navigation_color_dark") val navigationColorDark: String? = null,
    @SerialName("orientation") val orientation: String? = null,
    @SerialName("icons") val icons: List<PwaManifestIcon>? = null,
    @SerialName("screenshots") val screenshots: List<PwaManifestScreenshot>? = null,
)

@Keep // Prevent this class from being optimized out by R8.
@Serializable
data class PwaManifestScreenshot(
    val src: String? = null,
    val sizes: String? = null,
    val label: String? = null,
    @SerialName("form_factor") val formFactor: String? = null,
    val platform: String? = null,
)

@Keep // Prevent this class from being optimized out by R8.
@Serializable
data class PwaManifestIcon(
    val src: String? = null,
    val type: String? = null,
    val sizes: String? = null,
    val purpose: String? = null,
)