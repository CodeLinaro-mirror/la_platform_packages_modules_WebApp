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

package com.android.webapp.service.minter

import androidx.annotation.Keep

/**
 * Data model for WebApp APK metadata used by Mustache template rendering. Annotated with @Keep to
 * prevent R8 from shrinking or stripping properties accessed reflectively by Mustache.
 */
@Keep
data class ApkInfo(
    val appName: String,
    val packageName: String,
    val manifestUrl: String,
    val startUrl: String,
    val hostName: String,
    val sdkVersion: String,
    val displayModeFullscreen: Boolean,
    val displayModeFullscreenSticky: Boolean,
    val displayModeMinimalUi: Boolean,
    val displayModeBrowser: Boolean,
    val backgroundColor: String,
    val themeColor: String,
    val themeColorDark: String,
    val navigationColor: String,
    val navigationColorDark: String,
    val orientation: String,
    val icons: List<ManifestIcon>,
    val launchingBrowser: String,
    val launchingBrowserName: String,
)

@Keep
data class ManifestIcon(
    val src: String?,
    val type: String?,
    val sizes: List<Pair<Int, Int>>,
    val purpose: Set<String>,
)
