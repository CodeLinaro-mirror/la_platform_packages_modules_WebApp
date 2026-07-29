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

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.webapp.WebAppInstallRequest
import android.content.pm.webapp.WebAppQueryRequest
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.Settings
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.webapp.IWebAppInstallCallback
import com.android.webapp.IWebAppQueryCallback
import com.android.webapp.IWebAppService
import com.android.webapp.flags.Flags
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.check
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class WebAppServiceTest {

    private fun invokeAttachBaseContext(service: WebAppService, base: Context) {
        val method =
            android.content.ContextWrapper::class
                .java
                .getDeclaredMethod("attachBaseContext", android.content.Context::class.java)
        method.isAccessible = true
        method.invoke(service, base)
    }

    private lateinit var service: WebAppService

    private lateinit var binder: IWebAppService
    private lateinit var mockPackageManager: PackageManager
    private lateinit var mockInstaller: WebAppInstaller
    private var testUid: Int = 0

    private val realContext = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext =
        object : ContextWrapper(realContext) {
            override fun getPackageManager(): PackageManager = mockPackageManager

            override fun getContentResolver(): ContentResolver = realContext.contentResolver

            override fun getApplicationContext(): Context = this
        }

    private var originalMinterSetting: String? = null

    @get:Rule val setFlagsRule = SetFlagsRule()

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        InstrumentationRegistry.getInstrumentation()
            .getUiAutomation()
            .adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        originalMinterSetting =
            Settings.Global.getString(realContext.contentResolver, "enable_webapp_minter")

        testUid = android.os.Process.myUid()
        mockPackageManager = mock()
        mockInstaller = mock()

        service = WebAppService()
        invokeAttachBaseContext(service, testContext)

        service.setInstallerForTesting(mockInstaller)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            service.onCreate()
            // Evaluate lifecycleScope on main thread to avoid IllegalStateException on Binder
            // thread
            service.lifecycleScope
            val intent = Intent()
            val ibinder = service.onBind(intent)
            binder = IWebAppService.Stub.asInterface(ibinder)
        }
    }

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { service.onDestroy() }
        Dispatchers.resetMain()

        Settings.Global.putString(
            realContext.contentResolver,
            "enable_webapp_minter",
            originalMinterSetting,
        )
        InstrumentationRegistry.getInstrumentation().getUiAutomation().dropShellPermissionIdentity()
    }

    @DisableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_minterDisabled_returnsUnavailable() =
        runTest(testDispatcher) {
            Settings.Global.putInt(testContext.contentResolver, "enable_webapp_minter", 0)
            assertInstallResult(WebAppInstallRequest.RESULT_UNAVAILABLE)
        }

    @DisableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_minterSettingFallback_enqueuesSuccessfully() =
        runTest(testDispatcher) {
            Settings.Global.putInt(testContext.contentResolver, "enable_webapp_minter", 1)

            setupCallingPackage()
            mockInstaller.stub { onBlocking { enqueueRequest(any()) } doReturn true }

            assertInstallEnqueuesRequest()
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_flagEnabled_settingDisabled_enqueuesSuccessfully() =
        runTest(testDispatcher) {
            Settings.Global.putInt(testContext.contentResolver, "enable_webapp_minter", 0)

            setupCallingPackage()
            mockInstaller.stub { onBlocking { enqueueRequest(any()) } doReturn true }

            assertInstallEnqueuesRequest()
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_timeout_returnsInternalError() =
        runTest(testDispatcher) {
            setupCallingPackage()
            val fakeInstaller =
                object : WebAppInstaller(service, CoroutineScope(testDispatcher)) {
                    override suspend fun enqueueRequest(
                        request: com.android.webapp.service.model.InstallRequest
                    ): Boolean {
                        delay(15_000)
                        return true
                    }
                }
            service.setInstallerForTesting(fakeInstaller)
            assertInstallResult(WebAppInstallRequest.RESULT_INTERNAL_ERROR)
        }

    @DisableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun queryPackage_minterDisabled_returnsUnavailable() =
        runTest(testDispatcher) {
            Settings.Global.putInt(testContext.contentResolver, "enable_webapp_minter", 0)
            assertQueryResult(WebAppQueryRequest.RESULT_UNAVAILABLE)
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_withUnmappedUid_returnsInvalidArguments() =
        runTest(testDispatcher) {
            mockPackageManager.stub { on { getPackagesForUid(testUid) } doReturn null }
            assertInstallResult(WebAppInstallRequest.RESULT_INVALID_ARGUMENTS)
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_multiplePackagesForUid_returnsInvalidArguments() =
        runTest(testDispatcher) {
            mockPackageManager.stub {
                on { getPackagesForUid(testUid) } doReturn arrayOf("pkg1", "pkg2")
            }
            assertInstallResult(WebAppInstallRequest.RESULT_INVALID_ARGUMENTS)
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_withNameNotFound_returnsInvalidArguments() =
        runTest(testDispatcher) {
            mockPackageManager.stub {
                on { getPackagesForUid(testUid) } doReturn arrayOf("pkg")
                on {
                    getApplicationInfo(eq("pkg"), any<PackageManager.ApplicationInfoFlags>())
                } doThrow PackageManager.NameNotFoundException()
            }
            assertInstallResult(WebAppInstallRequest.RESULT_INVALID_ARGUMENTS)
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_pmThrowsException_returnsInternalError() =
        runTest(testDispatcher) {
            mockPackageManager.stub {
                on { getPackagesForUid(testUid) } doReturn arrayOf("pkg")
                on {
                    getApplicationInfo(eq("pkg"), any<PackageManager.ApplicationInfoFlags>())
                } doThrow RuntimeException()
            }
            assertInstallResult(WebAppInstallRequest.RESULT_INTERNAL_ERROR)
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_whenCallerNotEligibleBrowser_returnsPermissionDenied() =
        runTest(testDispatcher) {
            setupCallingPackage(isEligibleBrowser = false)
            assertInstallResult(WebAppInstallRequest.RESULT_PERMISSION_DENIED)
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_eligibleCaller_enqueuesSuccessfully() =
        runTest(testDispatcher) {
            setupCallingPackage(packageName = "browser.pkg", appName = "Browser Name")
            mockInstaller.stub { onBlocking { enqueueRequest(any()) } doReturn true }

            assertInstallEnqueuesRequest { request ->
                assertThat(request.callingPackage).isEqualTo("browser.pkg")
                assertThat(request.callingAppName).isEqualTo("Browser Name")
                assertThat(request.appName).isEqualTo("")
                assertThat(request.manifestUrl).isEqualTo("")
            }
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_installerCompletesSuccess_invokesCallback() =
        runTest(testDispatcher) {
            setupCallingPackage(packageName = "browser.pkg", appName = "Browser Name")
            val callback = mock<IWebAppInstallCallback>()

            mockInstaller.stub {
                onBlocking { enqueueRequest(any()) } doAnswer
                    { invocation ->
                        val request =
                            invocation.getArgument<com.android.webapp.service.model.InstallRequest>(
                                0
                            )
                        request.callback.onInstallResult(
                            WebAppInstallRequest.RESULT_SUCCESS,
                            "com.new.app",
                        )
                        true
                    }
            }

            binder.install("App Title", "url", callback)
            testDispatcher.scheduler.advanceUntilIdle()

            verify(callback)
                .onInstallResult(eq(WebAppInstallRequest.RESULT_SUCCESS), eq("com.new.app"))
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun install_duplicateRequest_returnsDuplicatedRequest() =
        runTest(testDispatcher) {
            setupCallingPackage()
            mockInstaller.stub { onBlocking { enqueueRequest(any()) } doReturn false }

            assertInstallResult(WebAppInstallRequest.RESULT_DUPLICATED_REQUEST)
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun queryPackage_pmThrowsException_returnsInternalError() =
        runTest(testDispatcher) {
            mockInstaller.stub {
                onBlocking { queryPackage(any(), eq(testUid)) } doThrow RuntimeException()
            }
            assertQueryResult(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun queryPackage_validRequest_returnsQueryResults() =
        runTest(testDispatcher) {
            val expectedResult = 0
            mockInstaller.stub {
                onBlocking { queryPackage(eq("pkg"), eq(testUid)) } doReturn expectedResult
            }

            val callback = mock<IWebAppQueryCallback>()
            binder.queryPackage("pkg", callback)

            verify(callback).onQueryResult(eq(expectedResult))
        }

    @DisableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun queryPackage_minterSettingFallback_returnsQueryResults() =
        runTest(testDispatcher) {
            Settings.Global.putInt(testContext.contentResolver, "enable_webapp_minter", 1)

            val expectedResult = 0
            mockInstaller.stub {
                onBlocking { queryPackage(eq("pkg"), eq(testUid)) } doReturn expectedResult
            }

            val callback = mock<IWebAppQueryCallback>()
            binder.queryPackage("pkg", callback)

            verify(callback).onQueryResult(eq(expectedResult))
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun queryPackage_flagEnabled_settingDisabled_returnsQueryResults() =
        runTest(testDispatcher) {
            // Flag is natively enabled in setUp
            Settings.Global.putInt(testContext.contentResolver, "enable_webapp_minter", 0)

            val expectedResult = 0
            mockInstaller.stub {
                onBlocking { queryPackage(eq("pkg"), eq(testUid)) } doReturn expectedResult
            }

            val callback = mock<IWebAppQueryCallback>()
            binder.queryPackage("pkg", callback)

            verify(callback).onQueryResult(eq(expectedResult))
        }

    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    @Test
    fun queryPackage_timeout_returnsInternalError() =
        runTest(testDispatcher) {
            val fakeInstaller =
                object : WebAppInstaller(service, CoroutineScope(testDispatcher)) {
                    override suspend fun queryPackage(packageName: String, callingUid: Int): Int {
                        delay(15_000)
                        return 0
                    }
                }
            service.setInstallerForTesting(fakeInstaller)
            assertQueryResult(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
        }

    private fun assertInstallResult(expectedResult: Int) {
        val callback = mock<IWebAppInstallCallback>()
        binder.install("", "", callback)
        testDispatcher.scheduler.advanceUntilIdle()
        verify(callback).onInstallResult(eq(expectedResult), isNull())
    }

    private suspend fun assertInstallEnqueuesRequest(
        assertions: ((com.android.webapp.service.model.InstallRequest) -> Unit)? = null
    ) {
        val callback = mock<IWebAppInstallCallback>()
        binder.install("", "", callback)
        testDispatcher.scheduler.advanceUntilIdle()
        verify(mockInstaller)
            .enqueueRequest(
                check { request ->
                    assertThat(request.callback).isSameInstanceAs(callback)
                    assertions?.invoke(request)
                }
            )
    }

    private fun assertQueryResult(expectedResult: Int) {
        val callback = mock<IWebAppQueryCallback>()
        binder.queryPackage("", callback)
        testDispatcher.scheduler.advanceUntilIdle()
        verify(callback).onQueryResult(eq(expectedResult))
    }

    private fun setupCallingPackage(
        packageName: String = "pkg",
        appName: String = "name",
        isEligibleBrowser: Boolean = true,
    ) {
        val appInfo = ApplicationInfo().apply { this.packageName = packageName }
        val resolveInfos =
            if (isEligibleBrowser) {
                listOf(
                    ResolveInfo().apply {
                        activityInfo = ActivityInfo().apply { this.packageName = packageName }
                    }
                )
            } else emptyList()

        mockPackageManager.stub {
            on { getPackagesForUid(testUid) } doReturn arrayOf(packageName)
            on {
                getApplicationInfo(eq(packageName), any<PackageManager.ApplicationInfoFlags>())
            } doReturn appInfo
            on { getApplicationLabel(appInfo) } doReturn appName
            on { queryIntentActivities(any(), any<PackageManager.ResolveInfoFlags>()) } doReturn
                resolveInfos
        }
    }
}
