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

import android.content.Context
import android.content.Intent
import android.view.WindowManager
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.webapp.service.R
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstallErrorActivityTest {

    @get:Rule val composeTestRule = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun launchActivity(intent: Intent): ActivityScenario<InstallErrorActivity> {
        return ActivityScenario.launch<InstallErrorActivity>(intent).apply {
            onActivity { activity ->
                activity.setShowWhenLocked(true)
                activity.setTurnScreenOn(true)
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    @Test
    fun createIntent_setsTargetComponentAndExtras() {
        val errorMessage = "Installation failed due to invalid manifest"
        val intent = InstallErrorActivity.createIntent(context, errorMessage)

        assertThat(intent.component?.className).isEqualTo(InstallErrorActivity::class.java.name)
        assertThat(intent.getStringExtra(InstallErrorActivity.EXTRA_ERROR_MESSAGE))
            .isEqualTo(errorMessage)
        assertThat(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
            .isEqualTo(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test
    fun onCreate_withErrorMessage_displaysTitleAndErrorMessage() {
        val errorMessage = "Failed to mint package"
        val intent = InstallErrorActivity.createIntent(context, errorMessage)

        launchActivity(intent).use {
            val title = context.getString(R.string.error_dialog_title)
            composeTestRule.onNodeWithText(title).assertExists()
            composeTestRule.onNodeWithText(errorMessage).assertExists()
        }
    }

    @Test
    fun onCreate_missingErrorMessage_displaysDefaultErrorMessage() {
        val intent = Intent(context, InstallErrorActivity::class.java)

        launchActivity(intent).use {
            val expectedDefaultError = context.getString(R.string.error_unknown)
            composeTestRule.onNodeWithText(expectedDefaultError).assertExists()
        }
    }

    @Test
    fun onDismiss_clickOk_finishesActivity() {
        val intent = InstallErrorActivity.createIntent(context, "An error occurred")

        launchActivity(intent).use { scenario ->
            val okString = context.getString(android.R.string.ok)
            composeTestRule.onNodeWithText(okString, ignoreCase = true).performClick()

            scenario.onActivity { activity -> assertThat(activity.isFinishing).isTrue() }
        }
    }
}
