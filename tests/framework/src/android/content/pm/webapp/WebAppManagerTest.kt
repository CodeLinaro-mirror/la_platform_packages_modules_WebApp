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

package android.content.pm.webapp

import android.Manifest
import android.content.Context
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.annotations.Presubmit
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.webapp.flags.Flags
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebAppManagerTest {

    @get:Rule val setFlagsRule = SetFlagsRule()

    private lateinit var context: Context
    private lateinit var webAppManager: WebAppManager
    private var originalMinterState: String? = null

    @Before
    fun setUp() {
        InstrumentationRegistry.getInstrumentation()
            .uiAutomation
            .adoptShellPermissionIdentity(Manifest.permission.WRITE_SECURE_SETTINGS)
        context = ApplicationProvider.getApplicationContext()
        webAppManager = context.getSystemService(WebAppManager::class.java)!!
        originalMinterState =
            Settings.Global.getString(context.contentResolver, SETTING_ENABLE_WEBAPP_MINTER)
    }

    @After
    fun tearDown() {
        Settings.Global.putString(
            context.contentResolver,
            SETTING_ENABLE_WEBAPP_MINTER,
            originalMinterState,
        )
        InstrumentationRegistry.getInstrumentation().uiAutomation.dropShellPermissionIdentity()
    }

    @Test
    @Presubmit
    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    fun isAvailable_flagEnabled_returnsTrue() {
        assertThat(webAppManager.isAvailable).isTrue()
    }

    @Test
    @Presubmit
    @DisableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    fun isAvailable_flagDisabled_developerOptionEnabled_returnsTrue() {
        Settings.Global.putInt(context.contentResolver, SETTING_ENABLE_WEBAPP_MINTER, 1)

        assertThat(webAppManager.isAvailable).isTrue()
    }

    @Test
    @Presubmit
    @DisableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    fun isAvailable_flagDisabled_developerOptionDisabled_returnsFalse() {
        Settings.Global.putInt(context.contentResolver, SETTING_ENABLE_WEBAPP_MINTER, 0)

        assertThat(webAppManager.isAvailable).isFalse()
    }

    companion object {
        private const val SETTING_ENABLE_WEBAPP_MINTER = "enable_webapp_minter"
    }
}
