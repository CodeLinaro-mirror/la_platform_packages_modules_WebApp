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

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.webapp.WebAppInstallRequest
import android.content.pm.webapp.WebAppQueryRequest
import android.content.res.Resources
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.webapp.IWebAppInstallCallback
import com.android.webapp.service.model.InstallRequest
import com.google.common.truth.Truth.assertThat
import com.google.mockwebserver.MockResponse
import com.google.mockwebserver.MockWebServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.AdditionalAnswers.delegatesTo
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify
import org.mockito.stubbing.Answer

@RunWith(AndroidJUnit4::class)
class WebAppInstallerTest {

    private lateinit var service: WebAppService
    private lateinit var notificationManager: NotificationManager
    private lateinit var resources: Resources
    private lateinit var installer: WebAppInstaller
    private lateinit var testScope: CoroutineScope
    private lateinit var mockContext: Context
    private lateinit var packageManager: PackageManager
    private lateinit var packageInstaller: PackageInstaller
    private lateinit var session: PackageInstaller.Session

    @Before
    fun setUp() {
        InstallContinuationManager.userContinuations.clear()
        InstallContinuationManager.pmContinuations.clear()

        notificationManager = mock()
        resources = mock {
            on { getString(any()) } doReturn "TestString"
            on { getString(any(), any()) } doReturn "TestStringWithArg"
            on { getString(eq(R.string.notification_launch)) } doReturn "Launch"
            on { getString(eq(R.string.notification_action_details)) } doReturn "Details"
            on { getString(eq(R.string.notification_action_got_it)) } doReturn "Got it"
        }

        session = mock {
            on { openWrite(any(), any(), any()) } doReturn ByteArrayOutputStream()
        }
        packageInstaller = mock {
            on { createSession(any()) } doReturn TEST_SESSION_ID
            on { openSession(TEST_SESSION_ID) } doReturn session
        }
        packageManager = mock {
            on { packageInstaller } doReturn packageInstaller
            on { getLaunchIntentForPackage(any()) } doReturn Intent("android.intent.action.VIEW")
        }

        val cacheDirectory = InstrumentationRegistry.getInstrumentation().context.cacheDir
        val realContext = InstrumentationRegistry.getInstrumentation().targetContext
        mockContext = mock(defaultAnswer = delegatesTo(realContext)) {
            on { getSystemService(Context.NOTIFICATION_SERVICE) } doReturn notificationManager
            on { getResources() } doReturn resources
            on { getPackageManager() } doReturn packageManager
            on { cacheDir } doReturn cacheDirectory
        }

        service = mock {
            on { applicationContext } doReturn mockContext
            on { startActivity(any()) } doAnswer { invocation ->
                mockContext.startActivity(invocation.getArgument(0))
            }
            on { stopSelf() } doAnswer { }
        }

        testScope = CoroutineScope(Dispatchers.Unconfined)
        installer = WebAppInstaller(service, testScope)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        InstallContinuationManager.userContinuations.clear()
        InstallContinuationManager.pmContinuations.clear()
        mockContext.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    @Test
    fun enqueueRequest_validManifest_installsSuccessfullyAndNotifiesSuccess() = runWithMockServer { server ->
        val driver = InstallTestDriver(server)
        driver.startInstall()
        driver.acceptUserInstall()
        driver.assertMirroredFilesystemAndTemplateAttributes()
        driver.completePackageManagerInstall()
        driver.assertInstallSuccess()
        driver.assertNotificationActions("Launch")
    }

    @Test
    fun enqueueRequest_duplicateRequest_returnsFalse() = runWithMockServer { server ->
        val driver = InstallTestDriver(server)
        driver.startInstall(expectedEnqueueResult = true)
        driver.startInstall(expectedEnqueueResult = false)
        driver.rejectUserInstall()
    }

    @Test
    fun enqueueRequest_queueBecomesEmptyAfterInstall_stopsService() = runWithMockServer { server ->
        val driver = InstallTestDriver(server)
        driver.startInstall()
        verify(service, never()).stopSelf()

        driver.acceptUserInstall()
        driver.completePackageManagerInstall()

        verify(service).stopSelf()
    }

    @Test
    fun enqueueRequest_manifestWithComments_installsSuccessfully() = runWithMockServer { server ->
        val manifestWithComments = getTestResourceText("manifest_comments.json")
        val driver = InstallTestDriver(server, manifestContent = manifestWithComments)
        driver.runSuccessfulInstallFlow()
    }

    @Test
    fun enqueueRequest_manifestWithTrailingComma_installsSuccessfully() = runWithMockServer { server ->
        val manifestWithTrailingComma = getTestResourceText("manifest_trailing_comma.json")
        val driver = InstallTestDriver(server, manifestContent = manifestWithTrailingComma)
        driver.runSuccessfulInstallFlow()
    }

    @Test
    fun enqueueRequest_manifestWithBom_installsSuccessfully() = runWithMockServer { server ->
        val manifestWithBom = "\uFEFF" + getTestResourceText("manifest.json")
        val driver = InstallTestDriver(server, manifestContent = manifestWithBom)
        driver.runSuccessfulInstallFlow()
    }

    @Test
    fun enqueueRequest_manifestWithCssColor_usesParsedColorsAndFallbacks() = runWithMockServer { server ->
        val manifestColors = getTestResourceText("manifest_css_color.json")
        val driver = InstallTestDriver(server, manifestContent = manifestColors, appName = "Color App")
        driver.startInstall()
        driver.acceptUserInstall()
        driver.assertMirroredFilesystemAndTemplateAttributes(
            expectedAppName = "TestPWACssColor",
            expectedBackgroundColor = "#80ff8000",
            expectedThemeColor = "#ffcc1836",
        )
        driver.completePackageManagerInstall()
        driver.assertInstallSuccess()
    }

    @Test
    fun enqueueRequest_manifestWithInvalidColor_usesParsedColorsAndFallbacks() = runWithMockServer { server ->
        val manifestColors = getTestResourceText("manifest_invalid_color.json")
        val driver = InstallTestDriver(server, manifestContent = manifestColors, appName = "Color App")
        driver.startInstall()
        driver.acceptUserInstall()
        driver.assertMirroredFilesystemAndTemplateAttributes(
            expectedAppName = "TestPWAInvalidColor",
            expectedBackgroundColor = "#bababa",
            expectedThemeColor = "#ff303f9f",
        )
        driver.completePackageManagerInstall()
        driver.assertInstallSuccess()
    }

    @Test
    fun enqueueRequest_manifestWithMaskableAndMonochromeIcons_mirrorsProductionFilesystem() = runWithMockServer { server ->
        val multiIconManifest = getTestResourceText("manifest_with_multi_icons.json")
        val driver = InstallTestDriver(server, manifestContent = multiIconManifest, appName = "Multi Icon App")
        driver.startInstall()
        driver.acceptUserInstall()
        driver.assertMirroredFilesystemAndTemplateAttributes(
            expectedStandardIcon = true,
            expectedMonochromeIcon = true,
        )
        driver.completePackageManagerInstall()
        driver.assertInstallSuccess()
    }

    @Test
    fun enqueueRequest_manifestWithMaskableIconOnly_usesForegroundAsAppIcon() = runWithMockServer { server ->
        val maskableOnlyManifest = getTestResourceText("manifest_maskable_only.json")
        val driver = InstallTestDriver(server, manifestContent = maskableOnlyManifest, appName = "Maskable Only App")
        driver.startInstall()
        driver.acceptUserInstall()
        driver.assertMirroredFilesystemAndTemplateAttributes(
            expectedAppName = "TestPWAMaskable",
            expectedStandardIcon = false,
        )
        driver.completePackageManagerInstall()
        driver.assertInstallSuccess()
    }

    @Test
    fun enqueueRequest_manifestFetchFails_returnsNetworkErrorAndNotifiesFailure() = runWithMockServer { server ->
        val driver = InstallTestDriver(server, manifestStatus = 404)
        driver.startInstall()
        driver.assertInstallResult(WebAppInstallRequest.RESULT_NETWORK_ERROR)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun enqueueRequest_malformedManifestJson_returnsNetworkError() = runWithMockServer { server ->
        val driver = InstallTestDriver(server, manifestContent = getTestResourceText("manifest_malformed.json"))
        driver.startInstall()
        driver.assertInstallResult(WebAppInstallRequest.RESULT_NETWORK_ERROR)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun enqueueRequest_emptyIcons_returnsInvalidArguments() = runWithMockServer { server ->
        val manifestWithoutIcons = getTestResourceText("manifest_no_icon.json")
        val driver = InstallTestDriver(server, manifestContent = manifestWithoutIcons)
        driver.startInstall()
        driver.assertInstallResult(WebAppInstallRequest.RESULT_INVALID_ARGUMENTS)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun enqueueRequest_iconDownloadFails_returnsNetworkError() = runWithMockServer { server ->
        val driver = InstallTestDriver(server, iconStatus = 404)
        driver.startInstall()
        driver.assertInstallResult(WebAppInstallRequest.RESULT_NETWORK_ERROR)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun enqueueRequest_iconJpeg_installsSuccessfully() = runWithMockServer { server ->
        val manifest = getTestResourceText("manifest_jpeg.json")
        val icon = getTestResourceBytes("icon.jpeg")
        val driver = InstallTestDriver(server, manifestContent = manifest, iconBytes = icon)
        driver.runSuccessfulInstallFlow()
    }

    @Test
    fun enqueueRequest_iconWebp_installsSuccessfully() = runWithMockServer { server ->
        val manifest = getTestResourceText("manifest_webp.json")
        val icon = getTestResourceBytes("icon.webp")
        val driver = InstallTestDriver(server, manifestContent = manifest, iconBytes = icon)
        driver.runSuccessfulInstallFlow()
    }

    @Test
    fun enqueueRequest_iconIco_installsSuccessfully() = runWithMockServer { server ->
        val manifest = getTestResourceText("manifest_ico.json")
        val icon = getTestResourceBytes("icon.ico")
        val driver = InstallTestDriver(server, manifestContent = manifest, iconBytes = icon)
        driver.runSuccessfulInstallFlow()
    }

    @Test
    fun enqueueRequest_iconSvg_returnsNetworkError() = runWithMockServer { server ->
        val manifest = getTestResourceText("manifest_svg.json")
        val icon = getTestResourceBytes("icon.svg")
        val driver = InstallTestDriver(server, manifestContent = manifest, iconBytes = icon)
        driver.startInstall()
        driver.assertInstallResult(WebAppInstallRequest.RESULT_NETWORK_ERROR)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun enqueueRequest_lenientJson_installsSuccessfully() = runWithMockServer { server ->
        val manifest = getTestResourceText("manifest_lenient.json")
        val driver = InstallTestDriver(server, manifestContent = manifest)
        driver.runSuccessfulInstallFlow()
    }

    @Test
    fun enqueueRequest_userRejects_returnsCancelledByUserAndNotifiesFailure() = runWithMockServer { server ->
        val driver = InstallTestDriver(server)
        driver.startInstall()
        driver.rejectUserInstall()
        driver.assertInstallResult(WebAppInstallRequest.RESULT_CANCELLED_BY_USER)
        driver.assertNotificationActions("Got it")
    }

    @Test
    fun enqueueRequest_apkMintingFails_returnsInternalErrorAndNotifiesFailure() = runWithMockServer { server ->
        val driver = InstallTestDriver(server)
        driver.startInstall()
        File(driver.workingDir, "icons/res/values").apply {
            parentFile?.mkdirs()
            createNewFile()
        }
        driver.acceptUserInstall()
        driver.assertInstallResult(WebAppInstallRequest.RESULT_INTERNAL_ERROR)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun enqueueRequest_packageManagerSecurityError_returnsSecurityError() = runWithMockServer { server ->
        val driver = InstallTestDriver(server)
        driver.startInstall()
        driver.acceptUserInstall()
        driver.completePackageManagerInstall(PackageInstaller.STATUS_FAILURE_BLOCKED, "Blocked by policy")
        driver.assertInstallResult(WebAppInstallRequest.RESULT_SECURITY_ERROR)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun enqueueRequest_packageManagerInternalError_returnsInternalError() = runWithMockServer { server ->
        val driver = InstallTestDriver(server)
        driver.startInstall()
        driver.acceptUserInstall()
        driver.completePackageManagerInstall(PackageInstaller.STATUS_FAILURE, "Installation failed")
        driver.assertInstallResult(WebAppInstallRequest.RESULT_INTERNAL_ERROR)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun enqueueRequest_packageManagerException_returnsInternalError() = runWithMockServer { server ->
        packageInstaller.stub {
            on { createSession(any()) } doThrow IllegalStateException("Simulated PM exception")
        }
        val driver = InstallTestDriver(server)
        driver.startInstall()
        driver.acceptUserInstall()
        driver.assertInstallResult(WebAppInstallRequest.RESULT_INTERNAL_ERROR)
        driver.assertNotificationActions("Details", "Got it")
    }

    @Test
    fun queryPackage_packageNotFound_returnsPermissionDenied() = runBlocking {
        packageManager.stub {
            on { getInstallSourceInfo(any()) } doThrow PackageManager.NameNotFoundException()
            on { getPackageInfo(any<String>(), any<Int>()) } doThrow PackageManager.NameNotFoundException()
        }
        val result = installer.queryPackage("com.target.app", 1000)
        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_PERMISSION_DENIED)
    }

    @Test
    fun queryPackage_packageManagerThrowsException_returnsInternalError() = runBlocking {
        packageManager.stub {
            on { getInstallSourceInfo(any()) } doThrow RuntimeException("Simulated PM exception")
            on { getPackageInfo(any<String>(), any<Int>()) } doThrow RuntimeException("Simulated PM exception")
        }
        val result = installer.queryPackage("com.target.app", 1000)
        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
    }

    private inner class InstallTestDriver(
        val server: MockWebServer,
        manifestContent: String = getTestResourceText("manifest.json"),
        iconBytes: ByteArray = getTestResourceBytes("icon.png"),
        manifestStatus: Int = 200,
        iconStatus: Int = 200,
        val appName: String = "Test",
    ) {
        val manifestUrl: String = setupServerWithManifestAndIcon(
            server, manifestContent, iconBytes, manifestStatus, iconStatus
        )
        val hostName: String = URI(manifestUrl).host
        val callback: IWebAppInstallCallback = mock()
        val request: InstallRequest = createInstallRequest(manifestUrl, callback, appName = appName)
        val expectedPackageName: String = getExpectedPackageName(request.callingPackage, manifestUrl)
        val workingDir: File = File(mockContext.cacheDir, expectedPackageName)

        suspend fun startInstall(expectedEnqueueResult: Boolean = true) {
            val enqueued = installer.enqueueRequest(request)
            assertThat(enqueued).isEqualTo(expectedEnqueueResult)
        }

        fun acceptUserInstall() {
            val continuation = InstallContinuationManager.userContinuations[request]
            assertThat(continuation).isNotNull()
            continuation!!.resume(true)
        }

        fun rejectUserInstall() {
            val continuation = InstallContinuationManager.userContinuations[request]
            assertThat(continuation).isNotNull()
            continuation!!.resume(false)
        }

        fun completePackageManagerInstall(
            status: Int = PackageInstaller.STATUS_SUCCESS,
            message: String? = null,
        ) {
            val packageManagerContinuation = InstallContinuationManager.pmContinuations[TEST_SESSION_ID]
            assertThat(packageManagerContinuation).isNotNull()
            packageManagerContinuation!!.resume(Pair(status, message))
        }

        suspend fun runSuccessfulInstallFlow() {
            startInstall()
            acceptUserInstall()
            completePackageManagerInstall()
            assertInstallSuccess()
        }

        fun assertInstallSuccess(expectedPackageName: String? = this.expectedPackageName) {
            assertInstallResult(WebAppInstallRequest.RESULT_SUCCESS, expectedPackageName)
        }

        fun assertInstallResult(expectedResultCode: Int, expectedPackageName: String? = null) {
            verify(callback).onInstallResult(eq(expectedResultCode), eq(expectedPackageName))
        }

        fun assertNotificationActions(vararg expectedActionTitles: String) {
            this@WebAppInstallerTest.assertNotificationActions(request.hashCode(), expectedActionTitles.toList())
        }

        fun assertMirroredFilesystemAndTemplateAttributes(
            expectedAppName: String = appName,
            expectedStartUrl: String = "/index.html",
            expectedHostName: String = hostName,
            expectedBackgroundColor: String = "#bababa",
            expectedThemeColor: String = "#ff303f9f",
            expectedStandardIcon: Boolean = true,
            expectedMaskableIcon: Boolean = true,
            expectedMonochromeIcon: Boolean = false,
        ) {
            this@WebAppInstallerTest.assertMirroredFilesystemAndTemplateAttributes(
                workingDir = workingDir,
                expectedAppName = expectedAppName,
                expectedStartUrl = expectedStartUrl,
                expectedHostName = expectedHostName,
                expectedBackgroundColor = expectedBackgroundColor,
                expectedThemeColor = expectedThemeColor,
                expectedStandardIcon = expectedStandardIcon,
                expectedMaskableIcon = expectedMaskableIcon,
                expectedMonochromeIcon = expectedMonochromeIcon,
            )
        }
    }

    private fun runWithMockServer(block: suspend (MockWebServer) -> Unit) = runBlocking {
        val server = MockWebServer()
        try {
            block(server)
        } finally {
            server.shutdown()
        }
    }

    private fun setupServerWithManifestAndIcon(
        server: MockWebServer,
        manifestContent: String,
        iconBytes: ByteArray,
        manifestStatus: Int = 200,
        iconStatus: Int = 200,
    ): String {
        server.enqueue(MockResponse().setBody(manifestContent).setResponseCode(manifestStatus))
        if (manifestStatus == 200) {
            server.enqueue(MockResponse().setBody(iconBytes).setResponseCode(iconStatus))
            server.enqueue(MockResponse().setBody(iconBytes).setResponseCode(iconStatus))
            server.enqueue(MockResponse().setBody(iconBytes).setResponseCode(iconStatus))
        }
        server.play()
        return server.getUrl("/manifest.json").toString()
    }



    private fun createInstallRequest(
        manifestUrl: String,
        callback: IWebAppInstallCallback = mock(),
        callingPackage: String = "com.browser",
        callingAppName: String = "Browser",
        appName: String = "Test App",
    ): InstallRequest {
        return InstallRequest(
            callingUid = 1000,
            callingPackage = callingPackage,
            callingAppName = callingAppName,
            manifestUrl = manifestUrl,
            appName = appName,
            callback = callback,
        )
    }

    private fun getExpectedPackageName(callingPackage: String, manifestUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes =
            digest.digest((callingPackage + manifestUrl).toByteArray(StandardCharsets.UTF_8))
        val hexString = hashBytes.joinToString("") { "%02x".format(it) }
        val prefixedString = "com.android.webapp" + hexString
        return prefixedString.substring(0, min(prefixedString.length, 150))
    }

    private fun assertMirroredFilesystemAndTemplateAttributes(
        workingDir: File,
        expectedAppName: String,
        expectedStartUrl: String,
        expectedHostName: String,
        expectedBackgroundColor: String,
        expectedThemeColor: String,
        expectedStandardIcon: Boolean = true,
        expectedMaskableIcon: Boolean = true,
        expectedMonochromeIcon: Boolean = false,
    ) {
        val iconsDir = File(workingDir, "icons")
        assertThat(iconsDir.exists()).isTrue()

        val anyIconFile = File(iconsDir, "res/mipmap-xxxhdpi/ic_launcher.png")
        assertThat(anyIconFile.exists()).isEqualTo(expectedStandardIcon)

        val maskableIconFile = File(iconsDir, "res/mipmap-xxxhdpi/ic_launcher_foreground.png")
        assertThat(maskableIconFile.exists()).isEqualTo(expectedMaskableIcon)

        val monochromeIconFile = File(iconsDir, "res/mipmap-xxxhdpi/ic_notification.png")
        assertThat(monochromeIconFile.exists()).isEqualTo(expectedMonochromeIcon)

        val unpackedDir = File(workingDir, "unpacked_template")
        assertThat(unpackedDir.exists()).isTrue()

        val manifestFile = File(unpackedDir, "AndroidManifest.xml")
        assertThat(manifestFile.exists()).isTrue()
        val manifestContent = manifestFile.readText()
        assertThat(manifestContent).contains(expectedAppName)
        assertThat(manifestContent).contains(expectedHostName)
        assertThat(manifestContent).contains(expectedStartUrl)

        val colorsFile = File(unpackedDir, "res/values/colors.xml")
        assertThat(colorsFile.exists()).isTrue()
        val colorsContent = colorsFile.readText()
        assertThat(colorsContent).contains(expectedBackgroundColor)
        assertThat(colorsContent).contains(expectedThemeColor)
    }

    private fun assertNotificationActions(
        notificationId: Int,
        expectedActionTitles: List<String>,
    ) {
        val captor = argumentCaptor<Notification>()
        verify(notificationManager, atLeastOnce()).notify(eq(notificationId), captor.capture())
        val allNotifications = captor.allValues
        assertThat(allNotifications).isNotEmpty()
        val initialNotification = allNotifications.first()
        assertThat((initialNotification.flags and Notification.FLAG_ONGOING_EVENT) != 0).isTrue()
        val lastNotification = captor.lastValue
        assertThat(lastNotification).isNotNull()
        assertThat((lastNotification.flags and Notification.FLAG_ONGOING_EVENT) == 0).isTrue()
        val actions = lastNotification.actions ?: emptyArray()
        val actionTitles = actions.map { it.title.toString() }
        assertThat(actionTitles).containsExactlyElementsIn(expectedActionTitles)
    }

    companion object {
        private const val TEST_SESSION_ID = 123456
    }
}
