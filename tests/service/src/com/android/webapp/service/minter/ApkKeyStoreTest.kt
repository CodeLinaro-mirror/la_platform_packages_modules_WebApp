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

package com.android.webapp.service.minter

import android.content.pm.InstallSourceInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.content.pm.webapp.WebAppQueryRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.apksig.ApkVerifier
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.KeyStore
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub

@RunWith(AndroidJUnit4::class)
class ApkKeyStoreTest {

    private lateinit var packageManager: PackageManager
    private lateinit var apkKeyStore: TestableApkKeyStore

    class TestableApkKeyStore : ApkKeyStore() {
        var forceKeyStoreFailure = false

        override suspend fun getKeyEntry(): KeyStore.PrivateKeyEntry? {
            if (forceKeyStoreFailure) return null
            return super.getKeyEntry()
        }

        suspend fun getRealCert(): ByteArray {
            return super.getKeyEntry()!!.certificate.encoded
        }
    }

    @Before
    fun setUp() {
        clearKeyStore()

        packageManager =
            mock<PackageManager> {
                on { getPackagesForUid(CALLING_UID) } doReturn arrayOf(CALLER_PACKAGE)
                on { getPackageUid(eqString(CALLER_PACKAGE), eq(0)) } doReturn CALLING_UID
                on { checkPermission(any(), any()) } doReturn PackageManager.PERMISSION_DENIED
            }

        apkKeyStore = TestableApkKeyStore()
    }

    @After
    fun tearDown() {
        clearKeyStore()
    }

    private fun clearKeyStore() {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias("webapp-key")) {
            keyStore.deleteEntry("webapp-key")
        }
    }

    @Test
    fun queryPackage_notFound_withoutQueryAllPackages_returnsPermissionDenied() = runBlocking {
        stubPackageNotFound(hasQueryPermission = false)

        val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_PERMISSION_DENIED)
    }

    @Test
    fun queryPackage_notFound_withQueryAllPackages_returnsNotInstalled() = runBlocking {
        stubPackageNotFound(hasQueryPermission = true)

        val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_NOT_INSTALLED)
    }

    @Test
    fun queryPackage_installed_noQueryPermission_wrongSignature_returnsPermissionDenied() =
        runBlocking {
            stubPackageInstalled(CALLER_PACKAGE, certEncoded = INCORRECT_CERTIFICATE)

            val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

            assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_PERMISSION_DENIED)
        }

    @Test
    fun queryPackage_installed_hasQueryPermission_wrongSignature_returnsNotInstalled() =
        runBlocking {
            stubPackageInstalled(
                installerPackage = CALLER_PACKAGE,
                certEncoded = INCORRECT_CERTIFICATE,
                hasQueryPermission = true,
            )

            val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

            assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_NOT_INSTALLED)
        }

    @Test
    fun queryPackage_installed_correctSignature_sameInstaller_returnsInstalled() = runBlocking {
        stubPackageInstalled(CALLER_PACKAGE, certEncoded = apkKeyStore.getRealCert())

        val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INSTALLED)
    }

    @Test
    fun queryPackage_installed_hasQueryPermission_differentInstaller_returnsInstalled() =
        runBlocking {
            stubPackageInstalled(
                installerPackage = "com.other.installer",
                certEncoded = apkKeyStore.getRealCert(),
                hasQueryPermission = true,
            )

            val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

            assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INSTALLED)
        }

    @Test
    fun queryPackage_installed_noQueryPermission_differentInstaller_returnsPermissionDenied() =
        runBlocking {
            stubPackageInstalled(
                installerPackage = "com.other.installer",
                certEncoded = apkKeyStore.getRealCert(),
                hasQueryPermission = false,
            )

            val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

            assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_PERMISSION_DENIED)
        }

    @Test
    fun queryPackage_internalError_keyStoreFailure_returnsInternalError() = runBlocking {
        apkKeyStore.forceKeyStoreFailure = true

        val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
    }


    @Test
    fun queryPackage_internalError_getPackagesForUidThrows_returnsInternalError() = runBlocking {
        stubPackageManagerException()

        val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
    }

    @Test
    fun queryPackage_internalError_nullSigningInfo_returnsInternalError() = runBlocking {
        stubPackageWithMalformedSigningInfo(hasNullSigningInfo = true)

        val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
    }

    @Test
    fun queryPackage_internalError_nullSigners_returnsInternalError() = runBlocking {
        stubPackageWithMalformedSigningInfo(hasNullSigners = true)

        val result = apkKeyStore.queryPackage(packageManager, TARGET_PACKAGE, CALLING_UID)

        assertThat(result).isEqualTo(WebAppQueryRequest.RESULT_INTERNAL_ERROR)
    }

    @Test
    fun signApk_keyStoreFailure_returnsNull() = runBlocking {
        apkKeyStore.forceKeyStoreFailure = true
        val workingDir = File("/tmp/working")
        val unsignedApk = File("/tmp/unsigned.apk")

        val result = apkKeyStore.signApk(workingDir, unsignedApk)

        assertThat(result).isNull()
    }

    @Test
    fun signApk_invalidApk_catchesExceptionAndReturnsNull() = runBlocking<Unit> {
        // Use real Context cache dir for writing dummy files
        val cacheDir = InstrumentationRegistry.getInstrumentation().context.cacheDir
        val workingDir = File(cacheDir, "test_working_dir").apply { mkdirs() }
        val unsignedApk =
            File(workingDir, "dummy_unsigned.apk").apply { writeText("not a real zip or apk") }

        // ApkSigner will throw an Exception because the file isn't a valid APK.
        // ApkKeyStore should catch it and return null.
        val result = apkKeyStore.signApk(workingDir, unsignedApk)

        assertThat(result).isNull()

        // Cleanup
        workingDir.deleteRecursively()
    }

    @Test
    fun signApk_success_returnsSignedApk() = runBlocking<Unit> {
        val cacheDir = InstrumentationRegistry.getInstrumentation().context.cacheDir
        val workingDir = File(cacheDir, "test_working_dir_success").apply { mkdirs() }

        // Load the dummy unsigned APK generated by the android_test_helper_app
        val unsignedApk = File(workingDir, "unsigned.apk")
        this::class.java.classLoader!!.getResourceAsStream("WebAppServiceTestHelperApp.apk")!!.use { input ->
            unsignedApk.outputStream().use { output ->
                input.copyTo(output)
            }
        }

        val result = apkKeyStore.signApk(workingDir, unsignedApk)

        // It should successfully generate and return signed.apk
        assertThat(result).isNotNull()
        assertThat(result!!.name).isEqualTo("signed.apk")
        assertThat(result.exists()).isTrue()

        // Verify the exact signing schemes applied
        val verifierResult = ApkVerifier.Builder(result).build().verify()

        // It should be verified using v2 and v3, but explicitly NOT v1 or v4
        assertThat(verifierResult.isVerifiedUsingV1Scheme).isFalse()
        assertThat(verifierResult.isVerifiedUsingV2Scheme).isTrue()
        assertThat(verifierResult.isVerifiedUsingV3Scheme).isTrue()
        assertThat(verifierResult.isVerifiedUsingV4Scheme).isFalse()

        // Cleanup
        workingDir.deleteRecursively()
    }

    private fun stubPackageInstalled(
        installerPackage: String,
        certEncoded: ByteArray,
        hasQueryPermission: Boolean = false,
    ) {
        packageManager.stub {
            on { getInstallSourceInfo(eqString(TARGET_PACKAGE)) } doReturn
                createInstallSourceInfo(installerPackage)
            on {
                getPackageInfo(
                    eqString(TARGET_PACKAGE),
                    eq(PackageManager.GET_SIGNING_CERTIFICATES),
                )
            } doReturn createPackageInfo(TARGET_PACKAGE, certEncoded)
            if (hasQueryPermission) {
                on {
                    checkPermission(
                        eqString(android.Manifest.permission.QUERY_ALL_PACKAGES),
                        eqString(CALLER_PACKAGE),
                    )
                } doReturn PackageManager.PERMISSION_GRANTED
            }
        }
    }

    private fun stubPackageManagerException() {
        packageManager.stub {
            on { getPackagesForUid(CALLING_UID) } doThrow RuntimeException("Simulated exception")
        }
    }

    private fun stubPackageWithMalformedSigningInfo(
        hasNullSigningInfo: Boolean = false,
        hasNullSigners: Boolean = false,
    ) {
        packageManager.stub {
            on { getInstallSourceInfo(eqString(TARGET_PACKAGE)) } doReturn
                createInstallSourceInfo(CALLER_PACKAGE)
            on {
                getPackageInfo(
                    eqString(TARGET_PACKAGE),
                    eq(PackageManager.GET_SIGNING_CERTIFICATES),
                )
            } doReturn
                PackageInfo().apply {
                    packageName = TARGET_PACKAGE
                    if (hasNullSigningInfo) {
                        signingInfo = null
                    } else if (hasNullSigners) {
                        signingInfo = SigningInfo(1, null, null, null)
                    }
                }
            // We must grant QUERY_ALL_PACKAGES so it reaches the signing info checks
            on {
                checkPermission(
                    eqString(android.Manifest.permission.QUERY_ALL_PACKAGES),
                    eqString(CALLER_PACKAGE),
                )
            } doReturn PackageManager.PERMISSION_GRANTED
        }
    }

    private fun stubPackageNotFound(hasQueryPermission: Boolean = false) {
        packageManager.stub {
            on { getInstallSourceInfo(eqString(TARGET_PACKAGE)) } doThrow
                PackageManager.NameNotFoundException()
            on { getPackageInfo(eqString(TARGET_PACKAGE), any<Int>()) } doThrow
                PackageManager.NameNotFoundException()
            if (hasQueryPermission) {
                on {
                    checkPermission(
                        eqString(android.Manifest.permission.QUERY_ALL_PACKAGES),
                        eqString(CALLER_PACKAGE),
                    )
                } doReturn PackageManager.PERMISSION_GRANTED
            }
        }
    }

    private fun createPackageInfo(packageName: String, certEncoded: ByteArray): PackageInfo {
        val signature = Signature(certEncoded)
        return PackageInfo().apply {
            this.packageName = packageName
            this.signingInfo =
                SigningInfo(
                    1, // VERSION_JAR
                    listOf(signature),
                    null,
                    listOf(signature),
                )
        }
    }

    private fun createInstallSourceInfo(installerPackage: String): InstallSourceInfo {
        val constructor = InstallSourceInfo::class.java.declaredConstructors.first { it.parameterCount >= 4 }
        constructor.isAccessible = true
        return if (constructor.parameterCount == 4) {
            constructor.newInstance(null, null, installerPackage, null) as InstallSourceInfo
        } else {
            constructor.newInstance(null, null, installerPackage, null, null, 0) as InstallSourceInfo
        }
    }

    private fun eqString(expected: String): String {
        return argThat { removeSuffix("\u0000") == expected }
    }

    companion object {
        private const val TARGET_PACKAGE = "com.target.app"
        private const val CALLING_UID = 1000
        private const val CALLER_PACKAGE = "com.caller.app"
        private val INCORRECT_CERTIFICATE = byteArrayOf(9, 9, 9)
    }
}
