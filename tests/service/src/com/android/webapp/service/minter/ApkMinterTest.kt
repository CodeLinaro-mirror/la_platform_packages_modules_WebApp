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

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.apksig.ApkVerifier
import com.android.webapp.service.getTestResourceBytes
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.KeyStore
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ApkMinterTest {

    private lateinit var context: Context
    private lateinit var workingDir: File
    private lateinit var apkKeyStore: TestableApkKeyStore

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().context
        workingDir =
            File(context.cacheDir, "minter_test_dir").apply {
                deleteRecursively()
                mkdirs()
            }
        TestableApkKeyStore.clearKeyStore()
        apkKeyStore = TestableApkKeyStore()
    }

    @After
    fun tearDown() {
        TestableApkKeyStore.clearKeyStore()
        workingDir.deleteRecursively()
    }

    @Test
    fun withMaskableIcon_generatesSignedApkAndCopiesAdaptiveXml() =
        runBlocking<Unit> {
            val apkInfo = createDummyApkInfo(packageName = "com.example.maskable")
            setupIconsDirectory(hasMaskableIcon = true, hasStandardIcon = true)

            val result = ApkMinter(apkKeyStore, workingDir, apkInfo).mintApk()

            assertApkSignedAndValid(result)
            assertApkContainsEntries(
                result!!,
                expectedAdaptiveIcon = true,
                "classes.dex",
                "AndroidManifest.xml",
                "resources.arsc",
            )
            assertTemplateSubstitutionsCorrect(apkInfo, expectedAdaptiveIconCopied = true)
        }

    @Test
    fun withMaskableIconOnly_generatesSignedApkAndCopiesAdaptiveXml() =
        runBlocking<Unit> {
            val apkInfo = createDummyApkInfo(packageName = "com.example.maskonly")
            setupIconsDirectory(hasMaskableIcon = true, hasStandardIcon = false)

            val result = ApkMinter(apkKeyStore, workingDir, apkInfo).mintApk()

            assertApkSignedAndValid(result)
            assertApkContainsEntries(
                result!!,
                expectedAdaptiveIcon = true,
                "classes.dex",
                "AndroidManifest.xml",
                "resources.arsc",
            )
            assertTemplateSubstitutionsCorrect(apkInfo, expectedAdaptiveIconCopied = true)
        }

    @Test
    fun withNonMaskableIconOnly_generatesSignedApkWithoutAdaptiveXml() =
        runBlocking<Unit> {
            val apkInfo = createDummyApkInfo(packageName = "com.example.standard")
            setupIconsDirectory(hasMaskableIcon = false, hasStandardIcon = true)

            val result = ApkMinter(apkKeyStore, workingDir, apkInfo).mintApk()

            assertApkSignedAndValid(result)
            assertApkContainsEntries(
                result!!,
                expectedAdaptiveIcon = false,
                "classes.dex",
                "AndroidManifest.xml",
                "resources.arsc",
            )
            assertTemplateSubstitutionsCorrect(apkInfo, expectedAdaptiveIconCopied = false)
        }

    @Test
    fun withoutIconsDirectory_returnsNull() =
        runBlocking<Unit> {
            val apkInfo = createDummyApkInfo(packageName = "com.example.noicons")

            val result = ApkMinter(apkKeyStore, workingDir, apkInfo).mintApk()

            assertThat(result).isNull()
        }

    @Test
    fun keyStoreFailure_returnsNull() =
        runBlocking<Unit> {
            apkKeyStore.forceKeyStoreFailure = true

            val result = ApkMinter(apkKeyStore, workingDir, createDummyApkInfo()).mintApk()

            assertThat(result).isNull()
        }

    @Test
    fun unpackTemplateFailure_returnsNull() =
        runBlocking<Unit> {
            // Obstruct unpack directory creation by making workingDir a file instead of a directory
            workingDir.deleteRecursively()
            workingDir.createNewFile()

            val result = ApkMinter(apkKeyStore, workingDir, createDummyApkInfo()).mintApk()

            assertThat(result).isNull()
        }

    @Test
    fun processIconsFailure_returnsNull() =
        runBlocking<Unit> {
            setupIconsDirectory(hasMaskableIcon = true)
            // Deterministic failure: Place a file in /icons where unpacked_template has an existing
            // directory.
            // When processIcons attempts Files.copy into unpacked_template/res/values, it throws an
            // IOException.
            File(workingDir, "icons/res/values").apply {
                parentFile?.mkdirs()
                createNewFile()
            }

            val result = ApkMinter(apkKeyStore, workingDir, createDummyApkInfo()).mintApk()

            assertThat(result).isNull()
        }

    @Test
    fun compileResourcesFailure_returnsNull() =
        runBlocking<Unit> {
            setupMalformedResourceFile()

            val result = ApkMinter(apkKeyStore, workingDir, createDummyApkInfo()).mintApk()

            assertThat(result).isNull()
        }

    @Test
    fun linkApkFailure_returnsNull() =
        runBlocking<Unit> {
            setupIconsDirectory(hasMaskableIcon = false, hasStandardIcon = true)
            val badApkInfo = createDummyApkInfo(packageName = "invalid package name spaces")

            val result = ApkMinter(apkKeyStore, workingDir, badApkInfo).mintApk()

            assertThat(result).isNull()
        }

    @Test
    fun modifyTemplateFailure_returnsNull() =
        runBlocking<Unit> {
            // Obstruct template modification by creating res/values as a regular file before minting.
            // When modifyTemplate attempts to create or access the res/values directory, it fails.
            File(workingDir, "unpacked_template/res/values").apply {
                parentFile?.mkdirs()
                createNewFile()
            }

            val result = ApkMinter(apkKeyStore, workingDir, createDummyApkInfo()).mintApk()

            assertThat(result).isNull()
        }

    private fun setupIconsDirectory(hasMaskableIcon: Boolean, hasStandardIcon: Boolean = true) {
        val iconsDir = File(workingDir, "icons/res/mipmap-hdpi").apply { mkdirs() }
        val pngBytes = getTestResourceBytes("icon.png")
        if (hasStandardIcon) {
            File(iconsDir, "ic_launcher.png").writeBytes(pngBytes)
        }
        if (hasMaskableIcon) {
            File(iconsDir, "ic_launcher_foreground.png").writeBytes(pngBytes)
        }
    }

    private fun setupMalformedResourceFile() {
        val badResDir = File(workingDir, "icons/res/values").apply { mkdirs() }
        File(badResDir, "bad_colors.xml")
            .writeText(
                """
                <resources>
                    <color name="primary">#FF0000</color>
                    <color name="secondary">#00FF00
                </resources>
                """
                    .trimIndent()
            )
    }

    private fun createDummyApkInfo(packageName: String = "com.test.webapp"): ApkInfo {
        return ApkInfo(
            appName = "Test App",
            packageName = packageName,
            manifestUrl = "https://example.com/manifest.json",
            startUrl = "https://example.com/",
            hostName = "example.com",
            sdkVersion = "36",
            displayModeFullscreen = false,
            displayModeFullscreenSticky = false,
            displayModeMinimalUi = false,
            displayModeBrowser = true,
            backgroundColor = "#FFFFFF",
            themeColor = "#000000",
            themeColorDark = "#000000",
            navigationColor = "#FFFFFF",
            navigationColorDark = "#FFFFFF",
            orientation = "portrait",
            icons = emptyList(),
            launchingBrowser = "com.android.chrome",
            launchingBrowserName = "Chrome",
        )
    }

    private fun assertApkSignedAndValid(apkFile: File?) {
        assertThat(apkFile).isNotNull()
        assertThat(apkFile!!.exists()).isTrue()
        assertThat(apkFile.length()).isGreaterThan(0L)

        val verifierResult = ApkVerifier.Builder(apkFile).build().verify()
        assertThat(verifierResult.isVerified).isTrue()
        assertThat(verifierResult.isVerifiedUsingV3Scheme).isTrue()
    }

    private fun assertApkContainsEntries(
        apkFile: File,
        expectedAdaptiveIcon: Boolean,
        vararg expectedEntries: String,
    ) {
        ZipFile(apkFile).use { zip: ZipFile ->
            val entryNames = zip.entries().asSequence().map { it.name }.toList()
            for (entryName in expectedEntries) {
                assertThat(entryNames).contains(entryName)
            }
            val hasAdaptiveIconEntry = entryNames.contains("res/mipmap-anydpi-v21/ic_launcher.xml")
            assertThat(hasAdaptiveIconEntry).isEqualTo(expectedAdaptiveIcon)
        }
    }

    private fun assertTemplateSubstitutionsCorrect(
        apkInfo: ApkInfo,
        expectedAdaptiveIconCopied: Boolean,
    ) {
        val unpackedDir = File(workingDir, "unpacked_template")
        assertThat(unpackedDir.exists()).isTrue()

        val manifestFile = File(unpackedDir, "AndroidManifest.xml")
        val manifestContent = manifestFile.readText()
        assertThat(manifestContent).contains(apkInfo.packageName)
        assertThat(manifestContent).contains(apkInfo.appName)
        assertThat(manifestContent).contains(apkInfo.hostName)
        assertThat(manifestContent).contains(apkInfo.startUrl)
        assertThat(manifestContent).contains(apkInfo.manifestUrl)
        assertThat(manifestContent).contains(apkInfo.launchingBrowser)

        val resIdsFile = File(unpackedDir, "res-ids.txt")
        assertThat(resIdsFile.exists()).isTrue()
        assertThat(resIdsFile.readText()).contains(apkInfo.packageName)
        assertThat(resIdsFile.readText()).doesNotContain("com.android.webapp.template")

        val colorsFile = File(unpackedDir, "res/values/colors.xml")
        assertThat(colorsFile.exists()).isTrue()
        assertThat(colorsFile.readText()).contains(apkInfo.backgroundColor)
        assertThat(colorsFile.readText()).contains(apkInfo.themeColor)

        val anyDpiIconXml = File(unpackedDir, "res/mipmap-anydpi/ic_launcher.xml")
        assertThat(anyDpiIconXml.exists()).isEqualTo(expectedAdaptiveIconCopied)
    }
}
