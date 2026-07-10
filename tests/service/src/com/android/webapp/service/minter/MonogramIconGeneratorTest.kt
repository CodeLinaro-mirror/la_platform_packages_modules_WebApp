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

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MonogramIconGeneratorTest {

    @Test
    fun testResolveDomainName_eTLDPlusOne_and_IPs() {
        assertThat(MonogramIconGenerator.resolveDomainName("https://www.cars.com/manifest.json"))
            .isEqualTo("cars.com")
        assertThat(MonogramIconGenerator.resolveDomainName("https://m.vk.com/path"))
            .isEqualTo("vk.com")
        assertThat(MonogramIconGenerator.resolveDomainName("https://mobile.twitter.co.uk/"))
            .isEqualTo("twitter.co.uk")
        assertThat(MonogramIconGenerator.resolveDomainName("http://localhost:8080/"))
            .isEqualTo("localhost")
        assertThat(MonogramIconGenerator.resolveDomainName("http://127.0.0.1:3000/"))
            .isEqualTo("127.0.0.1")
        assertThat(MonogramIconGenerator.resolveDomainName("http://[::1]:8080/")).isEqualTo("[::1]")
        assertThat(MonogramIconGenerator.resolveDomainName("https://🚀.ws/"))
            .isEqualTo("https://🚀.ws/")
        assertThat(MonogramIconGenerator.resolveDomainName("not_a_valid_url"))
            .isEqualTo("not_a_valid_url")
    }

    @Test
    fun testGetInitialLetter_InternationalAndPunctuation() {
        assertThat(MonogramIconGenerator.getInitialLetter("cars.com")).isEqualTo("C")
        assertThat(MonogramIconGenerator.getInitialLetter("-cars.com")).isEqualTo("-")
        assertThat(MonogramIconGenerator.getInitialLetter("123App")).isEqualTo("1")
        assertThat(MonogramIconGenerator.getInitialLetter("https://🚀.ws/")).isEqualTo("H")
        assertThat(MonogramIconGenerator.getInitialLetter("Дzen")).isEqualTo("Д")
        assertThat(MonogramIconGenerator.getInitialLetter("æther")).isEqualTo("Æ")
    }

    @Test
    fun testGenerateFallbackIcons_LauncherForeground() {
        val foregroundSize = 512
        val icons =
            MonogramIconGenerator.generateFallbackIcons(
                "https://example.com",
                foregroundSize,
                dialogSize = 256,
            )

        // Verify Foreground Launcher Icon (512x512, transparent background)
        val fg = icons.launcherForeground
        assertThat(fg.width).isEqualTo(foregroundSize)
        assertThat(fg.height).isEqualTo(foregroundSize)

        // Top-left is transparent
        assertThat(fg.getPixel(0, 0)).isEqualTo(0)
        val center = foregroundSize / 2
        // Middle-left is transparent
        assertThat(fg.getPixel(10, center)).isEqualTo(0)
        // Since the letter is 'E', the center is the monogram text color (0xFF5F6368)
        assertThat(fg.getPixel(center, center)).isEqualTo(0xFF5F6368.toInt())
    }

    @Test
    fun testGenerateFallbackIcons_DialogIcon() {
        val dialogSize = 256
        val icons =
            MonogramIconGenerator.generateFallbackIcons(
                "https://example.com",
                foregroundSize = 512,
                dialogSize,
            )

        // Verify Dialog Icon (256x256, white circle background)
        val dialog = icons.dialogIcon
        assertThat(dialog.width).isEqualTo(dialogSize)
        assertThat(dialog.height).isEqualTo(dialogSize)

        // Top-left is transparent (outside circle bounds)
        assertThat(dialog.getPixel(0, 0)).isEqualTo(0)
        val center = dialogSize / 2
        // Middle-left is white (inside circle, outside monogram text)
        assertThat(dialog.getPixel(10, center)).isEqualTo(0xFFFFFFFF.toInt())
        // Since the letter is 'E', the center is the monogram text color (0xFF5F6368)
        assertThat(dialog.getPixel(center, center)).isEqualTo(0xFF5F6368.toInt())
    }
}
