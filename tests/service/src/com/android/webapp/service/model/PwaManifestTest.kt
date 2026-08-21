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

import com.google.common.truth.Truth.assertThat
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(TestParameterInjector::class)
class PwaManifestTest {

    enum class SingleFieldTestCase(val json: String, val expectedManifest: PwaManifest) {
        NAME(json = """{"name": "Test App"}""", expectedManifest = PwaManifest(name = "Test App")),
        SHORT_NAME(
            json = """{"short_name": "Test"}""",
            expectedManifest = PwaManifest(shortName = "Test"),
        ),
        START_URL(
            json = """{"start_url": "/index.html"}""",
            expectedManifest = PwaManifest(startUrl = "/index.html"),
        ),
        DESCRIPTION(
            json = """{"description": "A test progressive web app"}""",
            expectedManifest = PwaManifest(description = "A test progressive web app"),
        ),
        DISPLAY(
            json = """{"display": "standalone"}""",
            expectedManifest = PwaManifest(display = "standalone"),
        ),
        BACKGROUND_COLOR(
            json = """{"background_color": "#ffffff"}""",
            expectedManifest = PwaManifest(backgroundColor = "#ffffff"),
        ),
        THEME_COLOR(
            json = """{"theme_color": "#000000"}""",
            expectedManifest = PwaManifest(themeColor = "#000000"),
        ),
        THEME_COLOR_DARK(
            json = """{"theme_color_dark": "#121212"}""",
            expectedManifest = PwaManifest(themeColorDark = "#121212"),
        ),
        NAVIGATION_COLOR(
            json = """{"navigation_color": "#333333"}""",
            expectedManifest = PwaManifest(navigationColor = "#333333"),
        ),
        NAVIGATION_COLOR_DARK(
            json = """{"navigation_color_dark": "#444444"}""",
            expectedManifest = PwaManifest(navigationColorDark = "#444444"),
        ),
        ORIENTATION(
            json = """{"orientation": "portrait"}""",
            expectedManifest = PwaManifest(orientation = "portrait"),
        ),
        ICON_SRC(
            json = """{"icons": [{"src": "/icon.png"}]}""",
            expectedManifest = PwaManifest(icons = listOf(PwaManifestIcon(src = "/icon.png"))),
        ),
        ICON_TYPE(
            json = """{"icons": [{"type": "image/png"}]}""",
            expectedManifest = PwaManifest(icons = listOf(PwaManifestIcon(type = "image/png"))),
        ),
        ICON_SIZES(
            json = """{"icons": [{"sizes": "192x192"}]}""",
            expectedManifest = PwaManifest(icons = listOf(PwaManifestIcon(sizes = "192x192"))),
        ),
        ICON_PURPOSE(
            json = """{"icons": [{"purpose": "maskable"}]}""",
            expectedManifest = PwaManifest(icons = listOf(PwaManifestIcon(purpose = "maskable"))),
        ),
        SCREENSHOT_SRC(
            json = """{"screenshots": [{"src": "/screenshot.png"}]}""",
            expectedManifest =
                PwaManifest(screenshots = listOf(PwaManifestScreenshot(src = "/screenshot.png"))),
        ),
        SCREENSHOT_SIZES(
            json = """{"screenshots": [{"sizes": "1080x1920"}]}""",
            expectedManifest =
                PwaManifest(screenshots = listOf(PwaManifestScreenshot(sizes = "1080x1920"))),
        ),
        SCREENSHOT_FORM_FACTOR(
            json = """{"screenshots": [{"form_factor": "wide"}]}""",
            expectedManifest =
                PwaManifest(screenshots = listOf(PwaManifestScreenshot(formFactor = "wide"))),
        ),
        SCREENSHOT_LABEL(
            json = """{"screenshots": [{"label": "Screenshot 1"}]}""",
            expectedManifest =
                PwaManifest(screenshots = listOf(PwaManifestScreenshot(label = "Screenshot 1"))),
        ),
        SCREENSHOT_PLATFORM(
            json = """{"screenshots": [{"platform": "android"}]}""",
            expectedManifest =
                PwaManifest(screenshots = listOf(PwaManifestScreenshot(platform = "android"))),
        ),
    }

    @Test
    fun decodeFromString_singleField_deserializesCorrectly(
        @TestParameter testCase: SingleFieldTestCase
    ) {
        val manifest = Json.decodeFromString<PwaManifest>(testCase.json)
        assertThat(manifest).isEqualTo(testCase.expectedManifest)
    }

    @Test
    fun serialization_allFieldsPresent_roundTripsSuccessfully() {
        val original =
            PwaManifest(
                name = "Test App",
                shortName = "Test",
                startUrl = "/index.html",
                description = "A test progressive web app",
                display = "standalone",
                backgroundColor = "#ffffff",
                themeColor = "#000000",
                themeColorDark = "#121212",
                navigationColor = "#333333",
                navigationColorDark = "#444444",
                orientation = "portrait",
                icons =
                    listOf(
                        PwaManifestIcon(
                            src = "/icon-192.png",
                            type = "image/png",
                            sizes = "192x192",
                            purpose = "any maskable",
                        ),
                        PwaManifestIcon(
                            src = "/icon-512.png",
                            type = "image/png",
                            sizes = "512x512",
                            purpose = "monochrome",
                        ),
                    ),
                screenshots =
                    listOf(
                        PwaManifestScreenshot(
                            src = "/screenshot1.png",
                            sizes = "1080x1920",
                            label = "Screenshot 1",
                            formFactor = "wide",
                            platform = "android",
                        )
                    ),
            )

        val encoded = Json.encodeToString(original)
        val decoded = Json.decodeFromString<PwaManifest>(encoded)

        assertThat(decoded).isEqualTo(original)
    }
}
