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
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.RemoteException
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.android.webapp.IWebAppQueryCallback
import com.android.webapp.IWebAppService
import com.android.webapp.flags.Flags
import com.google.common.truth.Truth.assertThat
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@RunWith(TestParameterInjector::class)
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
    @EnableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    fun isAvailable_flagEnabled_returnsTrue() {
        assertThat(webAppManager.isAvailable).isTrue()
    }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    fun isAvailable_flagDisabled_developerOptionEnabled_returnsTrue() {
        Settings.Global.putInt(context.contentResolver, SETTING_ENABLE_WEBAPP_MINTER, 1)

        assertThat(webAppManager.isAvailable).isTrue()
    }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_WEB_APP_SERVICE_BY_DEFAULT)
    fun isAvailable_flagDisabled_developerOptionDisabled_returnsFalse() {
        Settings.Global.putInt(context.contentResolver, SETTING_ENABLE_WEBAPP_MINTER, 0)

        assertThat(webAppManager.isAvailable).isFalse()
    }

    enum class QueryResultCode(val code: Int) {
        INSTALLED(WebAppQueryRequest.RESULT_INSTALLED),
        NOT_INSTALLED(WebAppQueryRequest.RESULT_NOT_INSTALLED),
    }

    @Test
    fun query_returnsResultCode(@TestParameter queryResult: QueryResultCode) {
        val manager = createManagerWithMockServiceReturning(queryResult.code)
        val result = queryAndAwait(manager, WebAppQueryRequest("com.example.webapp"))
        assertThat(result).isEqualTo(queryResult.code)
    }

    @Test
    fun query_remoteException_returnsInternalError() {
        val mockService = mock<IWebAppService>()
        whenever(mockService.queryPackage(any<String>(), any<IWebAppQueryCallback>()))
            .doThrow(RemoteException("IPC failure"))
        val manager = createManagerWithMockService(mockService)

        val result = queryAndAwait(manager, WebAppQueryRequest("com.example.webapp"))
        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
    }

    @Test
    fun query_bindServiceThrowsSecurityException_returnsPermissionDenied() {
        val manager = createManagerWithMockContextBinding { throw SecurityException("Denied") }
        val result = queryAndAwait(manager, WebAppQueryRequest("com.example.webapp"))
        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_PERMISSION_DENIED)
    }

    @Test
    fun query_bindServiceReturnsFalse_returnsInternalError() {
        val manager = createManagerWithMockContextBinding { false }
        val result = queryAndAwait(manager, WebAppQueryRequest("com.example.webapp"))
        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
    }

    @Test
    fun query_requestsQueuedWhileBinding_processedOnServiceConnected() {
        var connectionCaptor: ServiceConnection? = null
        val manager = createManagerWithMockContextBinding { connection ->
            connectionCaptor = connection
            true
        }

        val mockService = mock<IWebAppService>()
        whenever(mockService.queryPackage(any<String>(), any<IWebAppQueryCallback>())).doAnswer {
            invocation ->
            invocation
                .getArgument<IWebAppQueryCallback>(1)
                .onQueryResult(WebAppQueryRequest.RESULT_INSTALLED)
            null
        }

        val latch = CountDownLatch(2)
        manager.query(WebAppQueryRequest("com.example.app1"), context.mainExecutor) {
            latch.countDown()
        }
        manager.query(WebAppQueryRequest("com.example.app2"), context.mainExecutor) {
            latch.countDown()
        }

        // Connect service and drain queue
        connectionCaptor?.onServiceConnected(
            ComponentName("com.android.webapp", "WebAppService"),
            mockService.asBinder(),
        )

        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue()
    }

    @Test
    fun query_noSystemAppFound_returnsInternalError() {
        val mockContext = mock<Context>()
        val mockPm = mock<PackageManager>()

        // Return empty list so getBindIntent() returns null
        whenever(mockContext.packageManager).thenReturn(mockPm)
        whenever(mockPm.queryIntentServices(any<Intent>(), eq(PackageManager.MATCH_SYSTEM_ONLY)))
            .thenReturn(emptyList())

        val constructor = WebAppManager::class.java.getDeclaredConstructor(Context::class.java)
        constructor.isAccessible = true
        val manager = constructor.newInstance(mockContext)

        val result = queryAndAwait(manager, WebAppQueryRequest("com.example.webapp"))
        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
    }

    private fun queryAndAwait(manager: WebAppManager, request: WebAppQueryRequest): Int {
        val latch = CountDownLatch(1)
        var result = -1
        manager.query(request, context.mainExecutor) { resultCode ->
            result = resultCode
            latch.countDown()
        }
        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue()
        return result
    }

    private fun createManagerWithMockService(service: IWebAppService): WebAppManager {
        val constructor = WebAppManager::class.java.getDeclaredConstructor(Context::class.java)
        constructor.isAccessible = true
        val manager = constructor.newInstance(mock<Context>())
        val field = WebAppManager::class.java.getDeclaredField("mWebAppService")
        field.isAccessible = true
        field.set(manager, service)
        return manager
    }

    private fun createManagerWithMockServiceReturning(resultCode: Int): WebAppManager {
        val mockService = mock<IWebAppService>()
        whenever(mockService.queryPackage(any<String>(), any<IWebAppQueryCallback>())).doAnswer {
            invocation ->
            invocation.getArgument<IWebAppQueryCallback>(1).onQueryResult(resultCode)
            null
        }
        return createManagerWithMockService(mockService)
    }

    private fun createManagerWithMockContextBinding(
        bindBehavior: (ServiceConnection) -> Boolean
    ): WebAppManager {
        val mockContext = mock<Context>()
        val mockPm = mock<PackageManager>()

        val resolveInfo =
            ResolveInfo().apply {
                serviceInfo =
                    ServiceInfo().apply {
                        packageName = "com.android.webapp"
                        name = "WebAppService"
                        applicationInfo =
                            ApplicationInfo().apply { flags = ApplicationInfo.FLAG_SYSTEM }
                    }
            }

        whenever(mockContext.packageManager).thenReturn(mockPm)
        whenever(mockPm.queryIntentServices(any<Intent>(), eq(PackageManager.MATCH_SYSTEM_ONLY)))
            .thenReturn(listOf(resolveInfo))

        whenever(mockContext.bindService(any<Intent>(), any<ServiceConnection>(), any<Int>()))
            .doAnswer { invocation -> bindBehavior(invocation.getArgument(1)) }

        val constructor = WebAppManager::class.java.getDeclaredConstructor(Context::class.java)
        constructor.isAccessible = true
        return constructor.newInstance(mockContext)
    }

    companion object {
        private const val SETTING_ENABLE_WEBAPP_MINTER = "enable_webapp_minter"
    }
}
