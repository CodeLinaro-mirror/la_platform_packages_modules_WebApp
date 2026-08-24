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

package com.android.webapp.service.view

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.android.webapp.service.R
import com.android.webapp.service.model.Screenshot
import com.google.common.truth.Truth.assertThat
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

class InstallConfirmTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@RunWith(TestParameterInjector::class)
class InstallConfirmDialogTest {

    @get:Rule val composeTestRule = createAndroidComposeRule<InstallConfirmTestActivity>()

    private lateinit var dummyIcon: Bitmap

    @Before
    fun setUp() {
        dummyIcon =
            Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
    }

    @After
    fun tearDown() {
        if (!dummyIcon.isRecycled) {
            dummyIcon.recycle()
        }
    }

    @Test
    fun testInstallConfirmDialog_displaysMetadata() {
        val appName = "Awesome Web App"
        val startUrl = "https://subdomain.example.com/app/start?query=1"
        val expectedDeveloperContact = "https://subdomain.example.com/"
        val invokingAppName = "Google Chrome"
        val description = "A sample web app for testing"

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val expectedTitle = context.getString(R.string.install_confirm_dialog_title, invokingAppName)
        val installFromLabel = context.getString(R.string.install_confirm_install_from_label)
        val descriptionLabel = context.getString(R.string.install_confirm_description_label)
        val downloadSizeLabel = context.getString(R.string.install_confirm_download_size_label)
        val downloadSizeValue = context.getString(R.string.install_confirm_download_size_value)
        val versionLabel = context.getString(R.string.install_confirm_version_label)
        val versionValue = context.getString(R.string.install_confirm_version_value)
        val developerContactLabel =
            context.getString(R.string.install_confirm_developer_contact_label)

        setInstallConfirmDialog(
            appName = appName,
            startUrl = startUrl,
            invokingAppName = invokingAppName,
            description = description,
        )

        // Title and App Header
        composeTestRule.onNodeWithText(expectedTitle).assertExists()
        composeTestRule.onNodeWithText(appName).assertExists()

        // Details card rows
        composeTestRule.onNodeWithText("$installFromLabel $startUrl").assertExists()
        composeTestRule
            .onNodeWithText("$descriptionLabel $description", substring = true)
            .assertExists()
        composeTestRule.onNodeWithText("$downloadSizeLabel $downloadSizeValue").assertExists()
        composeTestRule.onNodeWithText("$versionLabel $versionValue").assertExists()
        composeTestRule
            .onNodeWithText("$developerContactLabel $expectedDeveloperContact")
            .assertExists()
    }

    @Test
    fun testInstallConfirmDialog_nullDescription_rowNotRendered() {
        setInstallConfirmDialog(description = null)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val descriptionLabel = context.getString(R.string.install_confirm_description_label)

        composeTestRule.onNodeWithText(descriptionLabel, substring = true).assertDoesNotExist()
    }

    @Test
    fun testInstallConfirmDialog_longDescription_clickTogglesExpandAndCollapse() {
        val longDescription =
            "A very long description that spans multiple lines of text in the dialog. ".repeat(10)
        setInstallConfirmDialog(description = longDescription)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val moreString = context.getString(R.string.install_confirm_more)

        // 1. Initially truncated: "...More" is visible and clickable.
        composeTestRule.onNodeWithText(moreString, substring = true).assertExists()

        // 2. Click to expand: full text is shown, "...More" is removed.
        composeTestRule.onNodeWithText(moreString, substring = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(moreString, substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText(longDescription, substring = true).assertExists()

        // 3. Click again to collapse: "...More" reappears.
        composeTestRule.onNodeWithText(longDescription, substring = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(moreString, substring = true).assertExists()
    }

    @Test
    fun testInstallConfirmDialog_clickAllow_callsOnInstall() {
        var installed = false

        setInstallConfirmDialog(onInstall = { installed = true })

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val allowString = context.getString(R.string.install_confirm_button_allow)

        composeTestRule.onNodeWithText(allowString).performClick()

        assertThat(installed).isTrue()
    }

    @Test
    fun testInstallConfirmDialog_clickCancel_callsOnCancel() {
        var cancelled = false

        setInstallConfirmDialog(onCancel = { cancelled = true })

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cancelString = context.getString(R.string.install_confirm_button_cancel)

        composeTestRule.onNodeWithText(cancelString).performClick()

        assertThat(cancelled).isTrue()
    }

    @Test
    fun testInstallConfirmDialog_onDismissRequest_callsOnCancel() {
        var cancelled = false

        setInstallConfirmDialog(onCancel = { cancelled = true })

        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

        assertThat(cancelled).isTrue()
    }

    @Test
    fun testInstallConfirmDialog_emptyScreenshots_pagerNotRendered() {
        setInstallConfirmDialog(screenshots = emptyList())

        composeTestRule.onNodeWithTag(SCREENSHOT_PAGER_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun testInstallConfirmDialog_screenshotsInitiallyVisible_hidesWhenAllScreenshotsFail() {
        // Use a CompletableDeferred gate to deterministically control when the image load
        // completes.
        val loadGate = CompletableDeferred<Bitmap?>()
        val screenshot = Screenshot(url = "https://example.com/screenshot.png")

        setInstallConfirmDialog(
            screenshots = listOf(screenshot),
            screenshotLoader = { loadGate.await() },
        )

        // 1. Before failure (while download is in flight / shimmering), the placeholder is visible.
        composeTestRule.onNodeWithTag(SCREENSHOT_PAGER_TEST_TAG).assertExists()
        composeTestRule.onNodeWithTag(SCREENSHOT_SHIMMER_TEST_TAG).assertExists()
        composeTestRule.onNodeWithTag(SCREENSHOT_IMAGE_TEST_TAG).assertDoesNotExist()

        // 2. Complete the gate with failure (null) to simulate download failure.
        loadGate.complete(null)
        composeTestRule.waitForIdle()

        // 3. Once all screenshots have failed, the pager container is completely removed from the
        // dialog.
        composeTestRule.onNodeWithTag(SCREENSHOT_PAGER_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun testInstallConfirmDialog_screenshotsPartialFailure_remainingScreenshotsStayVisible() {
        val screenshot1 = Screenshot(url = "https://example.com/screenshot1.png")
        val screenshot2 = Screenshot(url = "https://example.com/screenshot2.png")
        val validBitmap =
            Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }

        try {
            setInstallConfirmDialog(
                screenshots = listOf(screenshot1, screenshot2),
                screenshotLoader = { url -> if (url == screenshot1.url) null else validBitmap },
            )
            composeTestRule.waitForIdle()

            // When only 1 of 2 screenshots fails, the pager container remains visible for the valid
            // one.
            composeTestRule.onNodeWithTag(SCREENSHOT_PAGER_TEST_TAG).assertExists()
            composeTestRule.onNodeWithTag(SCREENSHOT_IMAGE_TEST_TAG).assertExists()
            composeTestRule.onNodeWithTag(SCREENSHOT_SHIMMER_TEST_TAG).assertDoesNotExist()
        } finally {
            if (!validBitmap.isRecycled) {
                validBitmap.recycle()
            }
        }
    }

    enum class AspectRatioTestCase(
        val formFactor: Screenshot.FormFactor?,
        val explicitRatio: Float?,
        val expectedRatio: Float,
    ) {
        EXPLICIT(Screenshot.FormFactor.WIDE, 2.0f, 2.0f),
        FALLBACK_WIDE(Screenshot.FormFactor.WIDE, null, 16f / 9f),
        FALLBACK_NARROW(Screenshot.FormFactor.NARROW, null, 9f / 20f),
        FALLBACK_NULL_FORM_FACTOR(null, null, 9f / 20f),
    }

    @Test
    fun testInstallConfirmDialog_screenshot_aspectRatio(
        @TestParameter testCase: AspectRatioTestCase
    ) {
        val loadGate = CompletableDeferred<Bitmap?>()
        val screenshot =
            Screenshot(
                url = "https://example.com/screenshot.png",
                formFactor = testCase.formFactor,
                aspectRatio = testCase.explicitRatio,
            )

        setInstallConfirmDialog(
            screenshots = listOf(screenshot),
            screenshotLoader = { loadGate.await() },
        )

        val size =
            composeTestRule.onNodeWithTag(SCREENSHOT_SHIMMER_TEST_TAG).fetchSemanticsNode().size
        val measuredRatio = size.width.toFloat() / size.height.toFloat()
        assertThat(measuredRatio).isWithin(0.02f).of(testCase.expectedRatio)
    }

    @Test
    fun testInstallConfirmDialog_carouselArrows_clickingScrollsAndTogglesArrowVisibility() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val nextContentDescription = context.getString(R.string.install_confirm_next_screenshot)
        val prevContentDescription = context.getString(R.string.install_confirm_previous_screenshot)

        // Provide 3 wide screenshots so the carousel comfortably overflows and can reach the far
        // end.
        val screenshots =
            (1..3).map {
                Screenshot(
                    url = "https://example.com/screenshot_$it.png",
                    formFactor = Screenshot.FormFactor.WIDE,
                )
            }
        val loadGate = CompletableDeferred<Bitmap?>()

        setInstallConfirmDialog(screenshots = screenshots, screenshotLoader = { loadGate.await() })

        // 1. Initially at the start: Previous arrow is hidden, Next arrow is visible.
        composeTestRule.onNodeWithContentDescription(prevContentDescription).assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription(nextContentDescription).assertExists()

        // 2. Click the Next arrow until reaching the far end (bounded by maxClicks).
        val maxClicks = 10
        var clicks = 0
        while (
            composeTestRule
                .onAllNodesWithContentDescription(nextContentDescription)
                .fetchSemanticsNodes()
                .isNotEmpty()
        ) {
            assertThat(clicks++).isLessThan(maxClicks)
            composeTestRule.onNodeWithContentDescription(nextContentDescription).performClick()
            composeTestRule.waitForIdle()
        }

        // 3. At the far end: Next arrow has disappeared, and Previous arrow is visible.
        composeTestRule.onNodeWithContentDescription(nextContentDescription).assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription(prevContentDescription).assertExists()

        // 4. Click the Previous arrow until scrolling all the way back to the start (bounded by maxClicks).
        clicks = 0
        while (
            composeTestRule
                .onAllNodesWithContentDescription(prevContentDescription)
                .fetchSemanticsNodes()
                .isNotEmpty()
        ) {
            assertThat(clicks++).isLessThan(maxClicks)
            composeTestRule.onNodeWithContentDescription(prevContentDescription).performClick()
            composeTestRule.waitForIdle()
        }

        // 5. Back at the start: Previous arrow has disappeared, and Next arrow is visible again.
        composeTestRule.onNodeWithContentDescription(prevContentDescription).assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription(nextContentDescription).assertExists()
    }

    @Test
    fun testInstallConfirmDialog_duplicateScreenshotUrls_doesNotCrashAndRendersWithoutDuplicateKeys() {
        val sharedUrl = "https://example.com/duplicate_screenshot.png"
        val screenshot1 = Screenshot(url = sharedUrl)
        val screenshot2 = Screenshot(url = sharedUrl)

        setInstallConfirmDialog(screenshots = listOf(screenshot1, screenshot2))

        // Verifies no IllegalArgumentException is thrown for duplicate keys and the pager renders.
        composeTestRule.onNodeWithTag(SCREENSHOT_PAGER_TEST_TAG).assertExists()
    }

    private fun setInstallConfirmDialog(
        appName: String = "Test App",
        startUrl: String = "https://example.com",
        appIcon: Bitmap = dummyIcon,
        invokingAppName: String = "Browser",
        description: String? = null,
        screenshots: List<Screenshot> = emptyList(),
        screenshotLoader: (suspend (String) -> Bitmap?)? = null,
        onInstall: () -> Unit = {},
        onCancel: () -> Unit = {},
    ) {
        composeTestRule.setContent {
            val dialogContent: @Composable () -> Unit = {
                InstallConfirmDialog(
                    appName = appName,
                    startUrl = startUrl,
                    appIcon = appIcon,
                    invokingAppName = invokingAppName,
                    description = description,
                    screenshots = screenshots,
                    onInstall = onInstall,
                    onCancel = onCancel,
                )
            }

            if (screenshotLoader != null) {
                CompositionLocalProvider(LocalScreenshotLoader provides screenshotLoader) {
                    dialogContent()
                }
            } else {
                dialogContent()
            }
        }
    }
}
