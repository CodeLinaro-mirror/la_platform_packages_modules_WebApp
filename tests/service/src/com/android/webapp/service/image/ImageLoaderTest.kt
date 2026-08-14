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
import android.graphics.Color
import com.google.common.truth.Truth.assertThat
import com.google.mockwebserver.MockResponse
import com.google.mockwebserver.MockWebServer
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import java.io.ByteArrayOutputStream
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(TestParameterInjector::class)
class ImageLoaderTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.play()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun createPngBytes(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        bitmap.recycle()
        return stream.toByteArray()
    }

    enum class ScalingTestCase(
        val width: Int,
        val height: Int,
        val maxDim: Int,
        val expectedWidth: Int,
        val expectedHeight: Int,
    ) {
        LANDSCAPE_LARGE(2048, 1024, 512, 512, 256),
        PORTRAIT_LARGE(1024, 2048, 512, 256, 512),
        SQUARE_LARGE(1024, 1024, 512, 512, 512),
        SMALL_NO_SCALE(120, 80, 512, 120, 80),
        EXACT_DIMENSION(512, 512, 512, 512, 512),
    }

    @Test
    fun scaleBitmap_variousAspectRatios_scalesCorrectly(@TestParameter testCase: ScalingTestCase) {
        val original = Bitmap.createBitmap(testCase.width, testCase.height, Bitmap.Config.ARGB_8888)
        val scaled = ImageLoader.scaleBitmap(original, testCase.maxDim)

        assertThat(scaled.width).isEqualTo(testCase.expectedWidth)
        assertThat(scaled.height).isEqualTo(testCase.expectedHeight)
        original.recycle()
        if (scaled != original) {
            scaled.recycle()
        }
    }

    @Test
    fun downloadAndDecode_success_returnsDecodedBitmap() {
        val pngBytes = createPngBytes(200, 150)
        server.enqueue(MockResponse().setResponseCode(200).setBody(pngBytes))

        val url = server.getUrl("/shot.png").toString()
        val bitmap = ImageLoader.downloadAndDecode(url, maxDim = 1024)

        assertThat(bitmap).isNotNull()
        assertThat(bitmap!!.width).isEqualTo(200)
        assertThat(bitmap.height).isEqualTo(150)
        bitmap.recycle()
    }

    enum class DownloadAspectTestCase(
        val width: Int,
        val height: Int,
        val maxDim: Int,
        val expectedWidth: Int,
        val expectedHeight: Int,
    ) {
        LANDSCAPE(2048, 1024, 512, 512, 256),
        EXTREME_WIDE(3000, 300, 500, 500, 50),
        EXTREME_TALL(300, 3000, 500, 50, 500),
    }

    @Test
    fun downloadAndDecode_variousAspectRatios_downscalesToMaxDimension(
        @TestParameter testCase: DownloadAspectTestCase
    ) {
        val pngBytes = createPngBytes(testCase.width, testCase.height)
        server.enqueue(MockResponse().setResponseCode(200).setBody(pngBytes))

        val url = server.getUrl("/large.png").toString()
        val bitmap = ImageLoader.downloadAndDecode(url, maxDim = testCase.maxDim)

        assertThat(bitmap).isNotNull()
        assertThat(bitmap!!.width).isEqualTo(testCase.expectedWidth)
        assertThat(bitmap.height).isEqualTo(testCase.expectedHeight)
        bitmap.recycle()
    }

    @Test
    fun downloadAndDecode_http404_returnsNull() {
        server.enqueue(MockResponse().setResponseCode(404))

        val url = server.getUrl("/not_found.png").toString()
        val bitmap = ImageLoader.downloadAndDecode(url)

        assertThat(bitmap).isNull()
    }

    @Test
    fun downloadAndDecode_exceedsMaxBytes_returnsNull() {
        val pngBytes = createPngBytes(200, 200)
        server.enqueue(MockResponse().setResponseCode(200).setBody(pngBytes))

        val url = server.getUrl("/large.png").toString()
        val bitmap = ImageLoader.downloadAndDecode(url, maxBytes = 10)

        assertThat(bitmap).isNull()
    }

    @Test
    fun downloadAndDecode_corruptData_returnsNull() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("not-an-image"))

        val url = server.getUrl("/corrupt.png").toString()
        val bitmap = ImageLoader.downloadAndDecode(url)

        assertThat(bitmap).isNull()
    }

    @Test
    fun downloadAndDecode_emptyData_returnsNull() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(ByteArray(0)))

        val url = server.getUrl("/empty.png").toString()
        val bitmap = ImageLoader.downloadAndDecode(url)

        assertThat(bitmap).isNull()
    }

    @Test
    fun scaleBitmap_nonPositiveMaxDim_throwsIllegalArgumentException(
        @TestParameter("0", "-1", "-100") maxDim: Int
    ) {
        val original = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        assertThrows(IllegalArgumentException::class.java) {
            ImageLoader.scaleBitmap(original, maxDim)
        }
        original.recycle()
    }

    @Test
    fun downloadAndDecode_nonPositiveMaxDim_throwsIllegalArgumentException(
        @TestParameter("0", "-1", "-100") maxDim: Int
    ) {
        val url = server.getUrl("/test.png").toString()
        assertThrows(IllegalArgumentException::class.java) {
            ImageLoader.downloadAndDecode(url, maxDim = maxDim)
        }
    }
}
