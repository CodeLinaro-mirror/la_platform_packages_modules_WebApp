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
import com.google.common.truth.Truth.assertThat
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(TestParameterInjector::class)
class ScreenshotParserTest {

    private val manifestUrl = "https://example.com/app/manifest.json"

    @Test
    fun parseScreenshots_validPlatform_isIncluded(
        @TestParameter("null", "", "   ", "android", "Android", "ANDROID", " android ")
        platform: String?
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", platform = platform))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result).hasSize(1)
    }

    @Test
    fun parseScreenshots_nonAndroidPlatform_isFilteredOut(
        @TestParameter("windows", "ios", "chromeos", "kaios", "macos", "web") platform: String
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", platform = platform))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result).isEmpty()
    }

    @Test
    fun parseScreenshots_nullOrEmptyList_returnsEmptyList() {
        assertThat(ScreenshotParser.parseScreenshots(null, manifestUrl)).isEmpty()
        assertThat(ScreenshotParser.parseScreenshots(emptyList(), manifestUrl)).isEmpty()
    }

    enum class UriResolutionCase(
        val baseManifestUrl: String,
        val manifestSrc: String,
        val expectedResolvedUri: String,
    ) {
        RELATIVE(
            "https://example.com/app/manifest.json",
            "screenshot.png",
            "https://example.com/app/screenshot.png",
        ),
        ROOT_RELATIVE(
            "https://example.com/app/manifest.json",
            "/screenshot.png",
            "https://example.com/screenshot.png",
        ),
        RELATIVE_PATH_TRAVERSAL(
            "https://example.com/app/manifest.json",
            "../screenshot.png",
            "https://example.com/screenshot.png",
        ),
        ABSOLUTE_HTTPS(
            "https://example.com/app/manifest.json",
            "https://cdn.example.com/shot.png",
            "https://cdn.example.com/shot.png",
        ),
        ABSOLUTE_HTTP(
            "https://example.com/app/manifest.json",
            "http://cdn.example.com/shot.png",
            "http://cdn.example.com/shot.png",
        ),
    }

    @Test
    fun parseScreenshots_variousSrc_resolvesUrlCorrectly(
        @TestParameter testCase: UriResolutionCase
    ) {
        val manifestScreenshots = listOf(PwaManifestScreenshot(src = testCase.manifestSrc))
        val result =
            ScreenshotParser.parseScreenshots(manifestScreenshots, testCase.baseManifestUrl)

        assertThat(result[0].url).isEqualTo(testCase.expectedResolvedUri)
    }

    @Test
    fun parseScreenshots_blankOrNullSrc_isFilteredOut(
        @TestParameter("null", "", "   ", "\t", "\n") invalidSrc: String?
    ) {
        val manifestScreenshots = listOf(PwaManifestScreenshot(src = invalidSrc))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result).isEmpty()
    }

    @Test
    fun parseScreenshots_malformedManifestUrl_returnsEmptyList() {
        val manifestScreenshots = listOf(PwaManifestScreenshot(src = "screenshot.png"))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, "://invalid-manifest-url")

        assertThat(result).isEmpty()
    }

    @Test
    fun parseScreenshots_malformedSrc_isFilteredOut() {
        val manifestScreenshots = listOf(PwaManifestScreenshot(src = "://invalid-src"))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result).isEmpty()
    }

    @Test
    fun parseScreenshots_wideFormFactor_parsesAsWide(
        @TestParameter("wide", "WIDE", " wide ") formFactor: String
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", formFactor = formFactor))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result[0].formFactor).isEqualTo(Screenshot.FormFactor.WIDE)
    }

    @Test
    fun parseScreenshots_narrowFormFactor_parsesAsNarrow(
        @TestParameter("narrow", "NARROW", " narrow ") formFactor: String
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", formFactor = formFactor))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result[0].formFactor).isEqualTo(Screenshot.FormFactor.NARROW)
    }

    @Test
    fun parseScreenshots_invalidOrNullFormFactor_parsesAsNull(
        @TestParameter("desktop", "fullscreen", "any", "unknown", "", "null")
        invalidFormFactor: String?
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", formFactor = invalidFormFactor))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result[0].formFactor).isNull()
    }

    enum class ValidAspectRatioCase(val sizes: String, val expectedRatio: Float) {
        LANDSCAPE("1920x1080", 1920f / 1080f),
        SQUARE("500x500", 1.0f),
        PORTRAIT("1080x1920", 1080f / 1920f),
        MULTIPLE_SIZES("1280x720 1920x1080", 1280f / 720f),
    }

    @Test
    fun parseScreenshots_validSizes_parsesAspectRatio(
        @TestParameter testCase: ValidAspectRatioCase
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", sizes = testCase.sizes))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result[0].aspectRatio).isEqualTo(testCase.expectedRatio)
    }

    @Test
    fun parseScreenshots_invalidOrNullSizes_parsesAsNull(
        @TestParameter("invalid", "axb", "0x1080", "1920x0", "-1920x1080", "", "   ", "null")
        invalidSizes: String?
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", sizes = invalidSizes))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result[0].aspectRatio).isNull()
    }

    @Test
    fun parseScreenshots_validLabel_parsesLabel(
        @TestParameter("Screenshot 1", "  Screenshot 1  ") label: String
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", label = label))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result[0].label).isEqualTo("Screenshot 1")
    }

    @Test
    fun parseScreenshots_blankOrNullLabel_parsesAsNull(
        @TestParameter("null", "", "   ", "\t", "\n") invalidLabel: String?
    ) {
        val manifestScreenshots =
            listOf(PwaManifestScreenshot(src = "screenshot.png", label = invalidLabel))
        val result = ScreenshotParser.parseScreenshots(manifestScreenshots, manifestUrl)

        assertThat(result[0].label).isNull()
    }

    @Test
    fun screenshot_parcelableRoundTrip_allFields() {
        val original =
            Screenshot(
                url = "https://example.com/app/shot.png",
                formFactor = Screenshot.FormFactor.WIDE,
                aspectRatio = 1.777f,
                label = "Test label",
            )

        val parcel = Parcel.obtain()
        original.writeToParcel(parcel, 0)
        parcel.setDataPosition(0)

        val created = Screenshot.CREATOR.createFromParcel(parcel)
        parcel.recycle()

        assertThat(created.url).isEqualTo(original.url)
        assertThat(created.formFactor).isEqualTo(original.formFactor)
        assertThat(created.aspectRatio).isEqualTo(original.aspectRatio)
        assertThat(created.label).isEqualTo(original.label)
    }

    @Test
    fun screenshot_parcelableRoundTrip_nullOptionalFields() {
        val original =
            Screenshot(
                url = "https://example.com/app/shot.png",
                formFactor = null,
                aspectRatio = null,
                label = null,
            )

        val parcel = Parcel.obtain()
        original.writeToParcel(parcel, 0)
        parcel.setDataPosition(0)

        val created = Screenshot.CREATOR.createFromParcel(parcel)
        parcel.recycle()

        assertThat(created.url).isEqualTo(original.url)
        assertThat(created.formFactor).isNull()
        assertThat(created.aspectRatio).isNull()
        assertThat(created.label).isNull()
    }

    @Test
    fun screenshot_parcelable_invalidEnumOrdinal_fallsBackToNull(
        @TestParameter("-2", "-1", "2", "99") invalidOrdinal: Int
    ) {
        val parcel = Parcel.obtain()
        parcel.writeString("https://example.com/app/shot.png")
        parcel.writeInt(invalidOrdinal)
        parcel.writeFloat(Float.NaN)
        parcel.writeString(null)
        parcel.setDataPosition(0)

        val created = Screenshot.CREATOR.createFromParcel(parcel)
        parcel.recycle()

        assertThat(created.formFactor).isNull()
        assertThat(created.label).isNull()
    }

    @Test
    fun screenshot_creatorNewArray(@TestParameter("0", "1", "5", "10") size: Int) {
        val array = Screenshot.CREATOR.newArray(size)
        assertThat(array).hasLength(size)
    }
}
