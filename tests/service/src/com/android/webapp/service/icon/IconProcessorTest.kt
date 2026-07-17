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

import com.android.webapp.service.getTestResourceBytes
import com.android.webapp.service.getTestResourceText
import com.android.webapp.service.minter.ManifestIcon
import com.android.webapp.service.model.PwaManifest
import com.android.webapp.service.model.PwaManifestIcon
import com.google.common.truth.Truth.assertThat
import com.google.mockwebserver.MockResponse
import com.google.mockwebserver.MockWebServer
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import java.io.File
import java.net.URI
import kotlin.test.assertIs
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout
import org.junit.runner.RunWith

@RunWith(TestParameterInjector::class)
class IconProcessorTest {

    @get:Rule val temporaryFolder = TemporaryFolder()
    @get:Rule val globalTimeout: Timeout = Timeout.seconds(5)

    private lateinit var workingDir: File
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        workingDir = temporaryFolder.newFolder("icon_processor_test")
        server = MockWebServer()
        server.play()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    enum class UriResolutionCase(
        val manifestSrc: String,
        val baseUri: String,
        val expectedResolvedUri: String,
    ) {
        RELATIVE("icon.png", "https://example.com/app/", "https://example.com/app/icon.png"),
        RELATIVE_PATH_TRAVERSAL(
            "../icon.png",
            "https://example.com/app/",
            "https://example.com/icon.png",
        ),
        ROOT_RELATIVE("/icon.png", "https://example.com/app/", "https://example.com/icon.png"),
        ABSOLUTE_HTTPS(
            "https://other.com/icon.png",
            "https://example.com/app/",
            "https://other.com/icon.png",
        ),
        ABSOLUTE_HTTP(
            "http://other.com/icon.png",
            "https://example.com/app/",
            "http://other.com/icon.png",
        ),
    }

    @Test
    fun resolveIcons_variousSources_resolvesUrisCorrectly(
        @TestParameter resolutionCase: UriResolutionCase
    ) {
        val manifest =
            createManifest(PwaManifestIcon(src = resolutionCase.manifestSrc, sizes = "192x192"))
        val uri = URI(resolutionCase.baseUri)
        val icons = resolveIcons(manifest, uri)

        assertThat(icons[0].src).isEqualTo(resolutionCase.expectedResolvedUri)
    }

    @Test
    fun downloadAndProcessIcons_variousFormats_successfullyDecodesAndConvertsToPng(
        @TestParameter("icon.png", "icon.jpeg", "icon.webp", "icon.ico") iconFileName: String
    ) {
        val (manifestUrl, icons) =
            setupTestRequest(
                getTestResourceBytes(iconFileName),
                sizes = "192x192",
                src = iconFileName,
            )

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher.png")
    }

    enum class SizeDensityMapping(val sizes: String, val expectedDensity: String) {
        SUB_MDPI("32x32", "mdpi"),
        MDPI("48x48", "mdpi"),
        HDPI("72x72", "hdpi"),
        XHDPI("96x96", "xhdpi"),
        XXHDPI("144x144", "xxhdpi"),
        XXXHDPI("192x192", "xxxhdpi"),
        XXXHDPI_LARGE("512x512", "xxxhdpi"),
    }

    @Test
    fun downloadAndProcessIcons_differentSizes_mapsToCorrectDensity(
        @TestParameter mapping: SizeDensityMapping
    ) {
        val (manifestUrl, icons) =
            setupTestRequest(getTestResourceBytes("icon.png"), sizes = mapping.sizes)

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)
        workingDir.assertExists("icons/res/mipmap-${mapping.expectedDensity}/ic_launcher.png")
    }

    @Test
    fun downloadAndProcessIcons_manifestWithMaskableAndMonochromeIcons_createsAllTargetFiles() {
        val manifestUrl = setupServerWithIcon(getTestResourceBytes("icon.png"), 200)
        val manifest =
            createManifest(
                PwaManifestIcon(src = "standard.png", sizes = "192x192", purpose = "any"),
                PwaManifestIcon(src = "maskable.png", sizes = "192x192", purpose = "maskable"),
                PwaManifestIcon(src = "monochrome.png", sizes = "192x192", purpose = "monochrome"),
            )
        val icons = resolveIcons(manifest, URI(manifestUrl))

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)

        // Verify all target files are created in mipmap folder
        val destDir = File(workingDir, "icons/res/mipmap-xxxhdpi")
        destDir.assertExists("ic_launcher.png")
        destDir.assertExists("ic_launcher_foreground.png")
        destDir.assertExists("ic_launcher_monochrome.png")
    }

    @Test
    fun downloadAndProcessIcons_manifestWithMaskableIconOnly_usesForegroundAsAppIcon() {
        val manifestUrl = setupServerWithIcon(getTestResourceBytes("icon.png"), 200)
        val manifest =
            createManifest(
                PwaManifestIcon(src = "maskable.png", sizes = "192x192", purpose = "maskable")
            )
        val icons = resolveIcons(manifest, URI(manifestUrl))

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)
        // Should fall back to the maskable foreground as app icon
        assertThat(result.appIcon).isNotNull()

        val destDir = File(workingDir, "icons/res/mipmap-xxxhdpi")
        destDir.assertExists("ic_launcher_foreground.png")
        destDir.assertDoesNotExist("ic_launcher.png")
    }

    @Test
    fun downloadAndProcessIcons_multipleSizesInString_processesAllSizes() {
        val (manifestUrl, icons) =
            setupTestRequest(getTestResourceBytes("icon.png"), sizes = "48x48 192x192")

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)
        workingDir.assertExists("icons/res/mipmap-mdpi/ic_launcher.png")
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher.png")
    }

    @Test
    fun downloadAndProcessIcons_emptyIcons_synthesizesFallback() {
        val result =
            IconProcessor.downloadAndProcessIcons(
                "https://example.com/manifest.json",
                emptyList(),
                workingDir,
            )

        assertIs<IconProcessingResult.Success>(result)
        assertThat(result.appIcon).isNotNull()
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_monochrome.png")
    }

    @Test
    fun downloadAndProcessIcons_http404_synthesizesFallbackMonogramIcon() {
        val (manifestUrl, icons) = setupTestRequest(ByteArray(0), status = 404)

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_monochrome.png")
    }

    @Test
    fun downloadAndProcessIcons_corruptedBytes_triggersFallback() {
        val (manifestUrl, icons) =
            setupTestRequest("corrupted_image_bytes_12345".toByteArray(), status = 200)

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_monochrome.png")
    }

    @Test
    fun downloadAndProcessIcons_svg_triggersFallbackMonogram() {
        val (manifestUrl, icons) =
            setupTestRequest(
                getTestResourceBytes("icon.svg"),
                status = 200,
                sizes = "100x100",
                src = "icon.svg",
            )

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_monochrome.png")
    }

    @Test
    fun downloadAndProcessIcons_fallbackFails_returnsFailure() {
        val (manifestUrl, icons) = setupTestRequest(ByteArray(0), status = 404)

        // Obstruction: plant a regular file at the target fallback mipmap dir location so mkdirs()
        // fails
        val obstructDir = File(workingDir, "icons/res/mipmap-xxxhdpi")
        obstructDir.parentFile?.mkdirs()
        obstructDir.createNewFile()

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Failure>(result)
    }

    @Test
    fun downloadAndProcessIcons_partialIconSuccess_processesSuccessfulIconAndSkipsFailure() {
        // Enqueue a 500 for the first icon, and a 200 for the second icon
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(
            MockResponse().setBody(getTestResourceBytes("icon.png")).setResponseCode(200)
        )
        val manifestUrl = server.getUrl("/manifest.json").toString()

        val manifest =
            createManifest(
                // Uses the 500 response
                PwaManifestIcon(src = "broken.png", sizes = "192x192", purpose = "any"),
                // Uses the 200 response
                PwaManifestIcon(src = "working.png", sizes = "192x192", purpose = "any"),
            )
        val icons = resolveIcons(manifest, URI(manifestUrl))

        val result = IconProcessor.downloadAndProcessIcons(manifestUrl, icons, workingDir)

        assertIs<IconProcessingResult.Success>(result)
        assertThat(result.appIcon).isNotNull()
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher.png")
    }

    @Test
    fun downloadAndProcessIcons_unknownHost_synthesizesFallbackMonogramIcon() {
        val manifest =
            createManifest(
                PwaManifestIcon(
                    src = "http://non-existent-domain.internal/icon.png",
                    sizes = "192x192",
                )
            )
        val icons = resolveIcons(manifest, URI("http://non-existent-domain.internal"))

        val result =
            IconProcessor.downloadAndProcessIcons(
                "http://non-existent-domain.internal/manifest.json",
                icons,
                workingDir,
            )

        assertIs<IconProcessingResult.Success>(result)
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        workingDir.assertExists("icons/res/mipmap-xxxhdpi/ic_launcher_monochrome.png")
    }

    @Test
    fun copyIconsToTemplate_withBothAnyAndMaskableIcons_copiesAllAndAdaptiveXml() {
        val unpackedTemplate =
            mockProcessedIconsAndTemplate("ic_launcher.png", "ic_launcher_foreground.png")

        val success = IconProcessor.copyIconsToTemplate(workingDir, unpackedTemplate)

        assertThat(success).isTrue()
        unpackedTemplate.assertExists("res/mipmap-xxxhdpi/ic_launcher.png")
        unpackedTemplate.assertExists("res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        unpackedTemplate.assertExists("res/mipmap-anydpi/ic_launcher.xml")
    }

    @Test
    fun copyIconsToTemplate_withMaskableIconOnly_copiesForegroundAndAdaptiveXml() {
        val unpackedTemplate = mockProcessedIconsAndTemplate("ic_launcher_foreground.png")

        val success = IconProcessor.copyIconsToTemplate(workingDir, unpackedTemplate)

        assertThat(success).isTrue()
        unpackedTemplate.assertExists("res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        unpackedTemplate.assertDoesNotExist("res/mipmap-xxxhdpi/ic_launcher.png")
        unpackedTemplate.assertExists("res/mipmap-anydpi/ic_launcher.xml")
    }

    @Test
    fun copyIconsToTemplate_withAnyIconOnly_copiesAnyAndOmitsAdaptiveXml() {
        val unpackedTemplate = mockProcessedIconsAndTemplate("ic_launcher.png")

        val success = IconProcessor.copyIconsToTemplate(workingDir, unpackedTemplate)

        assertThat(success).isTrue()
        unpackedTemplate.assertExists("res/mipmap-xxxhdpi/ic_launcher.png")
        unpackedTemplate.assertDoesNotExist("res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        unpackedTemplate.assertDoesNotExist("res/mipmap-anydpi/ic_launcher.xml")
    }

    @Test
    fun copyIconsToTemplate_withoutIconsDirectory_returnsTrueAndDoesNotCopy() {
        val unpackedTemplate = File(workingDir, "unpacked_template").apply { mkdirs() }

        val success = IconProcessor.copyIconsToTemplate(workingDir, unpackedTemplate)

        assertThat(success).isTrue()
        assertThat(unpackedTemplate.listFiles()?.filter { it.name == "res" }?.isEmpty() ?: true)
            .isTrue()
    }

    @Test
    fun copyIconsToTemplate_withMonochromeIcon_rendersAdaptiveXmlWithMonochromeTag() {
        val unpackedTemplate =
            mockProcessedIconsAndTemplate(
                "ic_launcher_foreground.png",
                "ic_launcher_monochrome.png",
            )

        val success = IconProcessor.copyIconsToTemplate(workingDir, unpackedTemplate)

        assertThat(success).isTrue()
        unpackedTemplate.assertExists("res/mipmap-anydpi/ic_launcher.xml")
        val xmlContent = File(unpackedTemplate, "res/mipmap-anydpi/ic_launcher.xml").readText()
        assertThat(xmlContent).contains("<monochrome")
    }

    @Test
    fun copyIconsToTemplate_withoutMonochromeIcon_rendersAdaptiveXmlWithoutMonochromeTag() {
        val unpackedTemplate = mockProcessedIconsAndTemplate("ic_launcher_foreground.png")

        val success = IconProcessor.copyIconsToTemplate(workingDir, unpackedTemplate)

        assertThat(success).isTrue()
        unpackedTemplate.assertExists("res/mipmap-anydpi/ic_launcher.xml")
        val xmlContent = File(unpackedTemplate, "res/mipmap-anydpi/ic_launcher.xml").readText()
        assertThat(xmlContent).doesNotContain("<monochrome")
    }

    private fun File.assertExists(relativePath: String) {
        assertThat(File(this, relativePath).exists()).isTrue()
    }

    private fun File.assertDoesNotExist(relativePath: String) {
        assertThat(File(this, relativePath).exists()).isFalse()
    }

    private fun mockProcessedIconsAndTemplate(vararg iconFileNames: String): File {
        val iconsDir = File(workingDir, "icons/res/mipmap-xxxhdpi").apply { mkdirs() }
        for (name in iconFileNames) {
            File(iconsDir, name).writeBytes(getTestResourceBytes("icon.png"))
        }
        val unpackedTemplate = File(workingDir, "unpacked_template").apply { mkdirs() }
        val templateText = getTestResourceText("ic_launcher.xml.mustache")
        File(unpackedTemplate, "ic_launcher.xml.mustache").writeText(templateText)
        return unpackedTemplate
    }

    private fun setupTestRequest(
        iconBytes: ByteArray,
        status: Int = 200,
        sizes: String = "512x512",
        purpose: String? = null,
        src: String = "icon.png",
    ): Pair<String, List<ManifestIcon>> {
        val manifestUrl = setupServerWithIcon(iconBytes, status)
        val manifest = createManifest(PwaManifestIcon(src = src, sizes = sizes, purpose = purpose))
        val icons = resolveIcons(manifest, URI(manifestUrl))
        return Pair(manifestUrl, icons)
    }

    private fun setupServerWithIcon(iconBytes: ByteArray, status: Int): String {
        for (i in 1..5) {
            server.enqueue(MockResponse().setBody(iconBytes).setResponseCode(status))
        }
        return server.getUrl("/manifest.json").toString()
    }

    private fun createManifest(vararg icons: PwaManifestIcon): PwaManifest {
        return PwaManifest(icons = icons.toList())
    }
}
