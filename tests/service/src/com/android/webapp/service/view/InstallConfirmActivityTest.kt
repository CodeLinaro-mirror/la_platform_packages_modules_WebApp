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
import android.graphics.Bitmap
import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.android.webapp.IWebAppInstallCallback
import com.android.webapp.service.InstallContinuationManager
import com.android.webapp.service.model.InstallRequest
import com.google.common.truth.Truth.assertThat
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(TestParameterInjector::class)
class InstallConfirmActivityTest {

    private lateinit var context: Context
    private val testIcon = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        InstallContinuationManager.userContinuations.clear()
    }

    @After
    fun tearDown() {
        InstallContinuationManager.userContinuations.clear()
    }

    @Test
    fun onCreate_validIntent_remainsActiveWithContinuationPending() {
        val request = createInstallRequest()
        InstallContinuationManager.userContinuations[request] = createContinuation()
        val intent = createValidIntent(request = request)

        ActivityScenario.launch<InstallConfirmActivity>(intent).use { scenario ->
            scenario.onActivity { activity -> assertThat(activity.isFinishing).isFalse() }
        }

        assertThat(InstallContinuationManager.userContinuations).containsKey(request)
    }

    @Test
    fun onCreate_missingInstallRequest_finishesWithoutResuming() {
        val intent = Intent(context, InstallConfirmActivity::class.java)

        ActivityScenario.launch<InstallConfirmActivity>(intent).use { scenario ->
            assertThat(scenario.state).isEqualTo(Lifecycle.State.DESTROYED)
        }
        assertThat(InstallContinuationManager.userContinuations).isEmpty()
    }

    @Test
    fun onCreate_invalidInstallRequestBundle_finishesWithoutResuming() {
        val intent =
            Intent(context, InstallConfirmActivity::class.java).apply {
                putExtra(InstallConfirmActivity.EXTRA_INSTALL_REQUEST, Bundle())
            }

        ActivityScenario.launch<InstallConfirmActivity>(intent).use { scenario ->
            assertThat(scenario.state).isEqualTo(Lifecycle.State.DESTROYED)
        }
        assertThat(InstallContinuationManager.userContinuations).isEmpty()
    }

    enum class MissingExtra {
        APP_NAME,
        APP_START_URL,
        APP_ICON,
    }

    @Test
    fun onCreate_missingRequiredExtra_resumesFalseAndFinishes(
        @TestParameter missingExtra: MissingExtra
    ) {
        val request = createInstallRequest()
        var resumedResult: Boolean? = null
        InstallContinuationManager.userContinuations[request] = createContinuation {
            resumedResult = it.getOrNull()
        }

        val intent =
            when (missingExtra) {
                MissingExtra.APP_NAME -> createValidIntent(request = request, appName = null)
                MissingExtra.APP_START_URL -> createValidIntent(request = request, startUrl = null)
                MissingExtra.APP_ICON -> createValidIntent(request = request, appIcon = null)
            }

        ActivityScenario.launch<InstallConfirmActivity>(intent).use { scenario ->
            assertThat(scenario.state).isEqualTo(Lifecycle.State.DESTROYED)
        }

        assertThat(InstallContinuationManager.userContinuations).doesNotContainKey(request)
        assertThat(resumedResult).isFalse()
    }

    @Test
    fun resumeInstall_resumesContinuationAndFinishes(@TestParameter expectedResult: Boolean) {
        val request = createInstallRequest()
        var resumedResult: Boolean? = null
        InstallContinuationManager.userContinuations[request] = createContinuation {
            resumedResult = it.getOrNull()
        }

        val intent = createValidIntent(request = request)

        ActivityScenario.launch<InstallConfirmActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.resumeInstall(request, expectedResult)
                assertThat(activity.isFinishing).isTrue()
            }
        }

        assertThat(InstallContinuationManager.userContinuations).doesNotContainKey(request)
        assertThat(resumedResult).isEqualTo(expectedResult)
    }

    @Test
    fun resumeInstall_untrackedRequest_doesNotThrowAndFinishes() {
        val untrackedRequest = createInstallRequest(callingUid = 9999)
        val intent = createValidIntent()

        ActivityScenario.launch<InstallConfirmActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.resumeInstall(untrackedRequest, true)
                assertThat(activity.isFinishing).isTrue()
            }
        }

        assertThat(InstallContinuationManager.userContinuations).isEmpty()
    }

    private fun createContinuation(
        onResume: (Result<Boolean>) -> Unit = {}
    ): Continuation<Boolean> = Continuation(EmptyCoroutineContext, onResume)

    private fun createInstallRequest(
        callingUid: Int = 1001,
        manifestUrl: String = "https://example.com/manifest.json",
    ): InstallRequest {
        val callback =
            object : IWebAppInstallCallback.Stub() {
                override fun onInstallResult(result: Int, packageName: String?) {}
            }
        return InstallRequest(
            callingUid = callingUid,
            callingPackage = "com.browser.app",
            callingAppName = "Browser",
            manifestUrl = manifestUrl,
            appName = "Test App",
            callback = callback,
        )
    }

    private fun createValidIntent(
        request: InstallRequest = createInstallRequest(),
        appName: String? = "Test App",
        startUrl: String? = "https://example.com/",
        appIcon: Bitmap? = testIcon,
        description: String? = "Test Description",
    ): Intent =
        Intent(context, InstallConfirmActivity::class.java).apply {
            putExtra(InstallConfirmActivity.EXTRA_INSTALL_REQUEST, request.toBundle())
            appName?.let { putExtra(InstallConfirmActivity.EXTRA_APP_NAME, it) }
            startUrl?.let { putExtra(InstallConfirmActivity.EXTRA_APP_START_URL, it) }
            appIcon?.let { putExtra(InstallConfirmActivity.EXTRA_APP_ICON, it) }
            description?.let { putExtra(InstallConfirmActivity.EXTRA_APP_DESCRIPTION, it) }
        }
}
