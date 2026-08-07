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

package com.android.webapp.service.model

import android.os.Bundle
import com.android.webapp.IWebAppInstallCallback
import com.google.common.truth.Truth.assertThat
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(TestParameterInjector::class)
class InstallRequestTest {

    @Test
    fun equalsAndHashCode_sameUidAndManifestUrl_areEqualAndShareHashCode() {
        val request1 =
            createInstallRequest(
                callingUid = 1001,
                callingPackage = "com.browser.one",
                callingAppName = "Browser App One",
                manifestUrl = "https://example.com/manifest.json",
                appName = "Test App One",
                callback = CALLBACK_1,
            )
        val request2 =
            createInstallRequest(
                callingUid = 1001,
                callingPackage = "com.browser.two",
                callingAppName = "Browser App Two",
                manifestUrl = "https://example.com/manifest.json",
                appName = "Test App Two",
                callback = CALLBACK_2,
            )

        assertThat(request1).isEqualTo(request2)
        assertThat(request1.hashCode()).isEqualTo(request2.hashCode())
    }

    @Test
    fun equals_differentCallingUid_notEqual() {
        val request1 = createInstallRequest(callingUid = 1001)
        val request2 = createInstallRequest(callingUid = 1002)

        assertThat(request1).isNotEqualTo(request2)
    }

    @Test
    fun equals_differentManifestUrl_notEqual() {
        val request1 = createInstallRequest(manifestUrl = "https://example.com/app1.json")
        val request2 = createInstallRequest(manifestUrl = "https://example.com/app2.json")

        assertThat(request1).isNotEqualTo(request2)
    }

    @Test
    fun equals_sameInstance_isEqual() {
        val request = createInstallRequest()
        assertThat(request).isEqualTo(request)
    }

    @Test
    fun equals_differentTypeOrNull_notEqual() {
        val request = createInstallRequest()
        assertThat(request).isNotEqualTo(null)
        assertThat(request).isNotEqualTo("other_type")
    }

    @Test
    fun toBundleAndFromBundle_validRequest_roundTripsSuccessfully() {
        val original = createInstallRequest()

        val bundle = original.toBundle()
        val deserialized = InstallRequest.fromBundle(bundle)

        assertThat(deserialized).isNotNull()
        assertThat(deserialized!!.callingUid).isEqualTo(original.callingUid)
        assertThat(deserialized.callingPackage).isEqualTo(original.callingPackage)
        assertThat(deserialized.callingAppName.toString())
            .isEqualTo(original.callingAppName.toString())
        assertThat(deserialized.manifestUrl).isEqualTo(original.manifestUrl)
        assertThat(deserialized.appName).isEqualTo(original.appName)
        assertThat(deserialized.callback.asBinder()).isEqualTo(original.callback.asBinder())
    }

    @Test
    fun fromBundle_missingRequiredKey_returnsNull(
        @TestParameter(
            "calling_uid",
            "calling_package",
            "calling_app_name",
            "manifest_url",
            "app_name",
            "callback",
        )
        missingKey: String
    ) {
        val bundle = createInstallRequest().toBundle().apply { remove(missingKey) }
        assertThat(InstallRequest.fromBundle(bundle)).isNull()
    }

    @Test
    fun fromBundle_invalidUid_returnsNull() {
        val bundle = createInstallRequest().toBundle().apply { putInt("calling_uid", -1) }
        assertThat(InstallRequest.fromBundle(bundle)).isNull()
    }

    @Test
    fun fromBundle_emptyBundle_returnsNull() {
        assertThat(InstallRequest.fromBundle(Bundle.EMPTY)).isNull()
    }

    private fun createInstallRequest(
        callingUid: Int = 1001,
        callingPackage: String = "com.browser.app",
        callingAppName: CharSequence = "Browser App",
        manifestUrl: String = "https://example.com/manifest.json",
        appName: String = "Test App",
        callback: IWebAppInstallCallback = CALLBACK_1,
    ): InstallRequest =
        InstallRequest(
            callingUid = callingUid,
            callingPackage = callingPackage,
            callingAppName = callingAppName,
            manifestUrl = manifestUrl,
            appName = appName,
            callback = callback,
        )

    companion object {
        private val CALLBACK_1 =
            object : IWebAppInstallCallback.Stub() {
                override fun onInstallResult(result: Int, packageName: String?) {}
            }
        private val CALLBACK_2 =
            object : IWebAppInstallCallback.Stub() {
                override fun onInstallResult(result: Int, packageName: String?) {}
            }
    }
}
