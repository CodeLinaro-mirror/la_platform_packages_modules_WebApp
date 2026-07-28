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

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

class InstallErrorTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Bypass the lock screen and wake the device
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        // Prevent the screen from falling asleep mid-test
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@RunWith(AndroidJUnit4::class)
class InstallErrorDialogTest {

    @get:Rule val composeTestRule = createAndroidComposeRule<InstallErrorTestActivity>()

    @Test
    fun testInstallErrorDialog_displaysErrorMessage() {
        val errorMessage = "Something went terribly wrong"

        composeTestRule.setContent {
            InstallErrorDialog(errorMessage = errorMessage, onDismiss = {})
        }

        // Verify the error message is displayed
        composeTestRule.onNodeWithText(errorMessage).assertExists()
    }

    @Test
    fun testInstallErrorDialog_clickOk_callsOnDismiss() {
        var dismissed = false

        composeTestRule.setContent {
            InstallErrorDialog(errorMessage = "Test Error", onDismiss = { dismissed = true })
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val okString = context.getString(android.R.string.ok)

        // Find the 'OK' button and click it to trigger onDismiss
        composeTestRule.onNodeWithText(okString, ignoreCase = true).performClick()

        assertThat(dismissed).isTrue()
    }
}
