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

package com.android.webapp.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PackageManagerReceiverTest {

    private lateinit var context: Context
    private lateinit var receiver: PackageManagerReceiver

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        receiver = PackageManagerReceiver()
    }

    @After
    fun tearDown() {
        InstallContinuationManager.pmContinuations.clear()
    }

    @Test
    fun onReceive_validSessionId_resumesContinuationWithSuccess() {
        val sessionId = 1234
        var resumedResult: Pair<Int, String?>? = null
        val continuation = createPmContinuation { resumedResult = it.getOrNull() }
        InstallContinuationManager.pmContinuations[sessionId] = continuation
        val intent =
            createInstallResultIntent(
                sessionId = sessionId,
                status = PackageInstaller.STATUS_SUCCESS,
                message = "Success",
            )

        receiver.onReceive(context, intent)

        assertThat(InstallContinuationManager.pmContinuations).doesNotContainKey(sessionId)
        assertThat(resumedResult).isEqualTo(Pair(PackageInstaller.STATUS_SUCCESS, "Success"))
    }

    @Test
    fun onReceive_validSessionId_resumesContinuationWithFailure() {
        val sessionId = 5678
        var resumedResult: Pair<Int, String?>? = null
        val continuation = createPmContinuation { resumedResult = it.getOrNull() }
        InstallContinuationManager.pmContinuations[sessionId] = continuation
        val intent =
            createInstallResultIntent(
                sessionId = sessionId,
                status = PackageInstaller.STATUS_FAILURE,
                message = "Installation Failed",
            )

        receiver.onReceive(context, intent)

        assertThat(InstallContinuationManager.pmContinuations).doesNotContainKey(sessionId)
        assertThat(resumedResult)
            .isEqualTo(Pair(PackageInstaller.STATUS_FAILURE, "Installation Failed"))
    }

    @Test
    fun onReceive_missingSessionId_doesNotResume() {
        val sessionId = 9999
        var resumed = false
        val continuation = createPmContinuation { resumed = true }
        InstallContinuationManager.pmContinuations[sessionId] = continuation
        val intent = createInstallResultIntent(sessionId = null)

        receiver.onReceive(context, intent)

        assertThat(InstallContinuationManager.pmContinuations).containsKey(sessionId)
        assertThat(resumed).isFalse()
    }

    @Test
    fun onReceive_invalidSessionId_doesNotResume() {
        val sessionId = 8888
        var resumed = false
        val continuation = createPmContinuation { resumed = true }
        InstallContinuationManager.pmContinuations[sessionId] = continuation
        val intent = createInstallResultIntent(sessionId = -1)

        receiver.onReceive(context, intent)

        assertThat(InstallContinuationManager.pmContinuations).containsKey(sessionId)
        assertThat(resumed).isFalse()
    }

    @Test
    fun onReceive_untrackedSessionId_doesNotModifyContinuations() {
        val untrackedSessionId = 6666
        val intent = createInstallResultIntent(sessionId = untrackedSessionId)

        receiver.onReceive(context, intent)

        assertThat(InstallContinuationManager.pmContinuations).isEmpty()
    }

    @Test
    fun onReceive_nullStatusMessage_resumesWithNullMessage() {
        val sessionId = 5555
        var resumedResult: Pair<Int, String?>? = null
        val continuation = createPmContinuation { resumedResult = it.getOrNull() }
        InstallContinuationManager.pmContinuations[sessionId] = continuation
        val intent =
            createInstallResultIntent(
                sessionId = sessionId,
                status = PackageInstaller.STATUS_SUCCESS,
                message = null,
            )

        receiver.onReceive(context, intent)

        assertThat(InstallContinuationManager.pmContinuations).doesNotContainKey(sessionId)
        assertThat(resumedResult).isEqualTo(Pair(PackageInstaller.STATUS_SUCCESS, null))
    }

    private fun createPmContinuation(
        onResume: (Result<Pair<Int, String?>>) -> Unit = {}
    ): Continuation<Pair<Int, String?>> = Continuation(EmptyCoroutineContext, onResume)

    private fun createInstallResultIntent(
        sessionId: Int? = 1234,
        status: Int = PackageInstaller.STATUS_SUCCESS,
        message: String? = "Success",
    ): Intent =
        Intent("com.android.webapp.service.ACTION_INSTALL_RESULT").apply {
            sessionId?.let { putExtra(PackageInstaller.EXTRA_SESSION_ID, it) }
            putExtra(PackageInstaller.EXTRA_STATUS, status)
            message?.let { putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, it) }
        }
}
