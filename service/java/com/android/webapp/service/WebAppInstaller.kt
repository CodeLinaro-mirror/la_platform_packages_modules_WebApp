/*
 * Copyright (C) 2025 The Android Open Source Project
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

import android.annotation.StringRes
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.webapp.WebAppInstallRequest
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Trace
import android.util.Log
import android.webkit.URLUtil
import com.android.webapp.service.icon.IconProcessingResult
import com.android.webapp.service.icon.IconProcessor
import com.android.webapp.service.icon.resolveIcons
import com.android.webapp.service.minter.ApkInfo
import com.android.webapp.service.minter.ApkKeyStore
import com.android.webapp.service.minter.ApkMinter
import com.android.webapp.service.model.InstallRequest
import com.android.webapp.service.model.PwaManifest
import com.android.webapp.service.model.Screenshot
import com.android.webapp.service.model.ScreenshotParser
import com.android.webapp.service.view.InstallConfirmActivity
import com.android.webapp.service.view.InstallErrorActivity
import com.google.common.io.ByteStreams
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/** Processes Web App installation requests in a queue. */
open class WebAppInstaller(val service: WebAppService, scope: CoroutineScope) {

    private val context = service.applicationContext

    private var installRequests = mutableSetOf<InstallRequest>()
    private val mutex = Mutex()

    private val processingChannel = Channel<InstallRequest>(MAX_QUEUE_LENGTH)

    private val keyStore: ApkKeyStore by lazy { ApkKeyStore() }

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        createNotificationChannel()
        scope.launch { processQueue() }
    }

    enum class NotificationType {
        IN_PROGRESS,
        SUCCESS,
        FAILURE,
    }

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        notificationManager.createNotificationChannel(channel)
    }

    /**
     * Inserts an [InstallRequest] into the installer's queue.
     *
     * @param[request] The request to insert.
     * @return True if the request is successfully enqueued. False if the same request is already in
     *   the queue.
     */
    open suspend fun enqueueRequest(request: InstallRequest): Boolean {
        mutex.withLock {
            if (installRequests.contains(request)) {
                Log.e(TAG, "The install request $request is already being processed")
                return false
            }
            installRequests.add(request)

            // This will suspend until a slot is available in the processing channel.
            processingChannel.send(request)
            return true
        }
    }

    private suspend fun processQueue() {
        for (request in processingChannel) {
            // Generate a random integer as cookie for performance trace.
            val cookie = Random.nextInt()
            Trace.beginAsyncSection(INSTALL_TRACE_NAME, cookie)
            try {
                performInstall(request)
            } finally {
                mutex.withLock {
                    Trace.endAsyncSection(INSTALL_TRACE_NAME, cookie)
                    installRequests.remove(request)
                    // If the requests queue is empty, shut down the service.
                    if (installRequests.isEmpty()) {
                        Log.i(TAG, "Shutting down the service due to empty install queue")
                        service.stopSelf()
                    }
                }
            }
        }
    }

    private fun logInstallResultWithReason(
        status: Int,
        failureReason: Int,
        startTime: Long,
        apkSizeKb: Long,
        request: InstallRequest,
    ) {
        val installationTimeMs = System.currentTimeMillis() - startTime
        WebappStatsLog.write(
            WebappStatsLog.WEBAPP_INSTALLER_APP_INSTALLED,
            status,
            failureReason,
            installationTimeMs,
            apkSizeKb,
            request.callingUid,
        )
    }

    private fun logInstallResult(
        status: Int,
        startTime: Long,
        apkSizeKb: Long,
        request: InstallRequest,
    ) {
        logInstallResultWithReason(
            status,
            WebappStatsLog.WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__UNKNOWN,
            startTime,
            apkSizeKb,
            request,
        )
    }

    private suspend fun performInstall(request: InstallRequest) {
        val startTime = System.currentTimeMillis()
        var apkSizeKb = 0L
        Log.i(TAG, "Start installing $request")
        val notificationId = request.hashCode()

        var currentAppName = request.appName
        var appIcon: Bitmap? = null

        fun fail(
            errorMessage: String,
            reason: Int,
            result: Int,
            logMessage: String,
            exception: Exception? = null,
        ) {
            if (exception != null) {
                Log.e(TAG, logMessage, exception)
            } else {
                Log.e(TAG, logMessage)
            }
            logInstallResultWithReason(
                WebappStatsLog.WEBAPP_INSTALLER_APP_INSTALLED__STATUS__INSTALL_STATUS_FAILURE,
                reason,
                startTime,
                apkSizeKb,
                request,
            )
            request.callback.onInstallResult(result, null)
            updateNotification(
                type = NotificationType.FAILURE,
                notificationId = notificationId,
                callingAppName = request.callingAppName,
                appName = currentAppName,
                messageId = R.string.notification_install_failed,
                errorMessage = errorMessage,
                largeIcon = appIcon,
            )
        }

        updateNotification(
            type = NotificationType.IN_PROGRESS,
            notificationId = notificationId,
            callingAppName = request.callingAppName,
            appName = currentAppName,
            messageId = R.string.notification_getting_info,
        )

        val manifest =
            fetchAndParseManifest(request.manifestUrl)
                ?: run {
                    fail(
                        errorMessage = context.getString(R.string.error_fetch_manifest_failed),
                        reason =
                            WebappStatsLog
                                .WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__MANIFEST_FETCH_FAILURE,
                        result = WebAppInstallRequest.RESULT_NETWORK_ERROR,
                        logMessage = "Failed to fetch and parse manifest",
                    )
                    return
                }
        val apkInfo = generateApkInfo(request, manifest)
        val packageName = apkInfo.packageName
        currentAppName = apkInfo.appName

        val workingDir = File(context.cacheDir, packageName)
        try {
            if (workingDir.exists() && !workingDir.deleteRecursively()) {
                fail(
                    errorMessage = context.getString(R.string.error_delete_working_dir_failed),
                    reason =
                        WebappStatsLog
                            .WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__WORKING_DIR_DELETION_FAILURE,
                    result = WebAppInstallRequest.RESULT_INTERNAL_ERROR,
                    logMessage = "Failed to delete existing working directory",
                )
                return
            }
            if (!workingDir.mkdirs()) {
                fail(
                    errorMessage = context.getString(R.string.error_create_working_dir_failed),
                    reason =
                        WebappStatsLog
                            .WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__WORKING_DIR_CREATION_FAILURE,
                    result = WebAppInstallRequest.RESULT_INTERNAL_ERROR,
                    logMessage = "Failed to create working directory",
                )
                return
            }

            val iconResult =
                IconProcessor.downloadAndProcessIcons(
                    request.manifestUrl,
                    apkInfo.icons,
                    workingDir,
                )
            appIcon =
                when (iconResult) {
                    is IconProcessingResult.Success -> iconResult.appIcon
                    is IconProcessingResult.Failure -> {
                        fail(
                            errorMessage =
                                context.getString(R.string.error_generate_fallback_icons_failed),
                            reason =
                                WebappStatsLog
                                    .WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__ICON_GENERATION_FAILURE,
                            result = WebAppInstallRequest.RESULT_INTERNAL_ERROR,
                            logMessage = "Failed to generate fallback icons",
                            exception = iconResult.cause,
                        )
                        return
                    }
                }

            updateNotification(
                type = NotificationType.IN_PROGRESS,
                notificationId = notificationId,
                callingAppName = request.callingAppName,
                appName = currentAppName,
                messageId = R.string.notification_installing,
                largeIcon = appIcon,
            )

            val parsedScreenshots =
                ScreenshotParser.parseScreenshots(manifest.screenshots, request.manifestUrl)
            if (
                !waitForUserConfirm(
                    request,
                    apkInfo,
                    appIcon,
                    manifest.description,
                    parsedScreenshots,
                )
            ) {
                Log.w(TAG, "User cancelled installation")
                logInstallResult(
                    WebappStatsLog.WEBAPP_INSTALLER_APP_INSTALLED__STATUS__INSTALL_STATUS_CANCELLED,
                    startTime,
                    apkSizeKb,
                    request,
                )
                request.callback.onInstallResult(
                    WebAppInstallRequest.RESULT_CANCELLED_BY_USER,
                    null,
                )
                updateNotification(
                    type = NotificationType.FAILURE,
                    notificationId = notificationId,
                    callingAppName = request.callingAppName,
                    appName = currentAppName,
                    messageId = R.string.notification_cancelled,
                    largeIcon = appIcon,
                )
                return
            }

            val signedApk =
                ApkMinter(keyStore, workingDir, apkInfo).mintApk()
                    ?: run {
                        fail(
                            errorMessage = context.getString(R.string.error_mint_apk_failed),
                            reason =
                                WebappStatsLog
                                    .WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__APK_MINTING_FAILURE,
                            result = WebAppInstallRequest.RESULT_INTERNAL_ERROR,
                            logMessage = "Failed to mint APK",
                        )
                        return
                    }
            apkSizeKb = signedApk.length() / 1024

            Log.i(TAG, "Start installing minted APK for $packageName")
            val installResult =
                withTimeoutOrNull(PACKAGE_MANAGER_TIMEOUT_SECONDS.seconds) {
                    installApk(signedApk, packageName, request)
                }
                    ?: run {
                        fail(
                            errorMessage =
                                context.getString(R.string.error_package_manager_timeout),
                            reason =
                                WebappStatsLog
                                    .WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__PACKAGE_MANAGER_FAILURE,
                            result = WebAppInstallRequest.RESULT_INTERNAL_ERROR,
                            logMessage =
                                "Timed out waiting for package manager to install $packageName",
                        )
                        return
                    }
            val statusCode = installResult.first
            val errorMessage = installResult.second

            if (statusCode != PackageInstaller.STATUS_SUCCESS) {
                fail(
                    errorMessage =
                        if (errorMessage.isNullOrBlank()) {
                            context.getString(R.string.error_installation_failed_status, statusCode)
                        } else {
                            context.getString(
                                R.string.error_installation_failed_status_with_message,
                                statusCode,
                                errorMessage,
                            )
                        },
                    reason =
                        WebappStatsLog
                            .WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__APK_INSTALL_FAILURE,
                    result =
                        if (statusCode == PackageInstaller.STATUS_FAILURE_BLOCKED)
                            WebAppInstallRequest.RESULT_SECURITY_ERROR
                        else WebAppInstallRequest.RESULT_INTERNAL_ERROR,
                    logMessage = "Failed to install APK: $statusCode\nError message: $errorMessage",
                )
                return
            }
        } catch (e: Exception) {
            fail(
                errorMessage = context.getString(R.string.error_mint_and_install_apk_failed),
                reason =
                    WebappStatsLog
                        .WEBAPP_INSTALLER_APP_INSTALLED__FAILURE_REASON__APK_MINTING_FAILURE,
                result = WebAppInstallRequest.RESULT_INTERNAL_ERROR,
                logMessage = "Failed to mint and install APK",
                exception = e,
            )
            return
        } finally {
            if (!workingDir.deleteRecursively()) {
                Log.e(TAG, "Failed to delete working directory: $workingDir")
            }
        }

        Log.i(TAG, "Successfully installed $packageName for $request")
        logInstallResult(
            WebappStatsLog.WEBAPP_INSTALLER_APP_INSTALLED__STATUS__INSTALL_STATUS_SUCCESS,
            startTime,
            apkSizeKb,
            request,
        )
        request.callback.onInstallResult(WebAppInstallRequest.RESULT_SUCCESS, packageName)
        updateNotification(
            type = NotificationType.SUCCESS,
            notificationId = notificationId,
            callingAppName = request.callingAppName,
            appName = currentAppName,
            messageId = R.string.notification_installed,
            largeIcon = appIcon,
            packageName = packageName,
        )
        return
    }

    private fun updateNotification(
        type: NotificationType,
        notificationId: Int,
        callingAppName: CharSequence,
        appName: String,
        @StringRes messageId: Int,
        largeIcon: Bitmap? = null,
        packageName: String? = null,
        errorMessage: String? = null,
    ) {
        val builder =
            Notification.Builder(context, NOTIFICATION_CHANNEL_ID).apply {
                when (type) {
                    NotificationType.IN_PROGRESS -> {
                        setOngoing(true)
                        setSmallIcon(android.R.drawable.stat_sys_download)
                    }
                    NotificationType.SUCCESS ->
                        let {
                            setOngoing(false)
                            setSmallIcon(android.R.drawable.stat_sys_download_done)

                            // Add Launch button for successful cases
                            val packageName =
                                packageName
                                    ?: run {
                                        Log.wtf(
                                            TAG,
                                            "Package name is null for successful installations",
                                        )
                                        return@let
                                    }
                            val launchIntent =
                                context.packageManager.getLaunchIntentForPackage(packageName)
                            if (launchIntent != null) {
                                val pendingIntent =
                                    PendingIntent.getActivity(
                                        context,
                                        0,
                                        launchIntent,
                                        PendingIntent.FLAG_IMMUTABLE,
                                    )
                                setContentIntent(pendingIntent)
                                val action =
                                    Notification.Action.Builder(
                                            null,
                                            context.getString(R.string.notification_launch),
                                            pendingIntent,
                                        )
                                        .build()
                                addAction(action)
                            }
                        }
                    NotificationType.FAILURE -> {
                        setOngoing(false)
                        setSmallIcon(android.R.drawable.stat_notify_error)

                        // Add Details and Got it buttons for failure cases
                        if (errorMessage != null) {
                            val detailsIntent =
                                InstallErrorActivity.createIntent(context, errorMessage).apply {
                                    setFlags(
                                        Intent.FLAG_ACTIVITY_NEW_TASK or
                                            Intent.FLAG_ACTIVITY_CLEAR_TASK
                                    )
                                }
                            val detailsPendingIntent =
                                PendingIntent.getActivity(
                                    context,
                                    0,
                                    detailsIntent,
                                    PendingIntent.FLAG_IMMUTABLE or
                                        PendingIntent.FLAG_UPDATE_CURRENT,
                                )
                            val detailsAction =
                                Notification.Action.Builder(
                                        null,
                                        context.getString(R.string.notification_action_details),
                                        detailsPendingIntent,
                                    )
                                    .build()
                            addAction(detailsAction)
                        }

                        val dismissIntent =
                            Intent(context, NotificationReceiver::class.java).apply {
                                action = NotificationReceiver.ACTION_DISMISS_NOTIFICATION
                                putExtra(NotificationReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                            }
                        val dismissPendingIntent =
                            PendingIntent.getBroadcast(
                                context,
                                0,
                                dismissIntent,
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            )
                        val dismissAction =
                            Notification.Action.Builder(
                                    null,
                                    context.getString(R.string.notification_action_got_it),
                                    dismissPendingIntent,
                                )
                                .build()
                        addAction(dismissAction)
                    }
                }

                if (largeIcon != null) {
                    setLargeIcon(largeIcon)
                }

                // Prevent grouping of notifications so that substitute app name still works when
                // there are multiple notifications.
                setGroup("group_$notificationId")
                setContentTitle(context.getString(messageId, appName))

                addExtras(
                    Bundle().apply {
                        // Substitute notification app name with the calling app name.
                        putString(Notification.EXTRA_SUBSTITUTE_APP_NAME, callingAppName.toString())
                    }
                )
            }

        notificationManager.notify(notificationId, builder.build())
    }

    /**
     * Wait for user confirmation in [InstallConfirmActivity].
     *
     * @return `true` if the user confirmed the installation, `false` if the user cancelled the
     *   installation, dismissed the dialog, or there was a problem processing the request in the
     *   dialog.
     */
    private suspend fun waitForUserConfirm(
        request: InstallRequest,
        apkInfo: ApkInfo,
        appIcon: Bitmap,
        description: String?,
        appScreenshots: List<Screenshot>,
    ): Boolean = suspendCancellableCoroutine { continuation ->
        InstallContinuationManager.userContinuations[request] = continuation

        val userConfirmIntent =
            Intent(context, InstallConfirmActivity::class.java).apply {
                putExtra(InstallConfirmActivity.EXTRA_INSTALL_REQUEST, request.toBundle())
                putExtra(InstallConfirmActivity.EXTRA_APP_NAME, apkInfo.appName)
                putExtra(InstallConfirmActivity.EXTRA_APP_START_URL, apkInfo.startUrl)
                putExtra(InstallConfirmActivity.EXTRA_APP_ICON, appIcon)
                putExtra(InstallConfirmActivity.EXTRA_APP_DESCRIPTION, description)
                putParcelableArrayListExtra(
                    InstallConfirmActivity.EXTRA_APP_SCREENSHOTS,
                    ArrayList(appScreenshots),
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        service.startActivity(userConfirmIntent)

        continuation.invokeOnCancellation {
            Log.e(TAG, "Installation for $request cancelled while awaiting user confirmation")
            InstallContinuationManager.userContinuations.remove(request)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun fetchAndParseManifest(manifestUrl: String): PwaManifest? {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(manifestUrl)
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connect()

            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "HTTP response code of $manifestUrl is $responseCode")
                return null
            }

            // Check Content-Length if available
            val contentLength = connection.contentLengthLong
            if (contentLength > MAX_MANIFEST_SIZE_BYTES) {
                Log.e(
                    TAG,
                    "Manifest size $contentLength exceeds limit of $MAX_MANIFEST_SIZE_BYTES bytes",
                )
                return null
            }

            // Limit the input stream to MAX_MANIFEST_SIZE_BYTES + 1 to detect if the manifest size
            // exceeds the limit.
            val inputStream = ByteStreams.limit(connection.inputStream, MAX_MANIFEST_SIZE_BYTES + 1)
            val responseBytes = inputStream.readBytes()
            if (responseBytes.size > MAX_MANIFEST_SIZE_BYTES) {
                Log.e(TAG, "Manifest size exceeds limit of $MAX_MANIFEST_SIZE_BYTES bytes")
                return null
            }

            var response = responseBytes.toString(StandardCharsets.UTF_8)
            // Strip UTF-8 BOM if present, as kotlinx.serialization does not support it at offset 0.
            if (response.startsWith("\ufeff")) {
                response = response.substring(1)
            }
            val json = Json {
                allowComments = true
                allowTrailingComma = true
                ignoreUnknownKeys = true
                isLenient = true
            }
            return json.decodeFromString(response)
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching or parsing $manifestUrl", e)
            return null
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Installs the APK specified in [apkFile].
     *
     * @param[apkFile] The APK file to install.
     * @param[packageName] Package name of the APK.
     * @param[request] The web app installation request.
     * @return A [Pair] of [Int] and optional [String]. The [Int] is the status code
     *   [PackageInstaller.EXTRA_STATUS] from [PackageInstaller]. The optional String is the error
     *   message [PackageInstaller.EXTRA_STATUS_MESSAGE] from [PackageInstaller].
     */
    private suspend fun installApk(
        apkFile: File,
        packageName: String,
        request: InstallRequest,
    ): Pair<Int, String?> = suspendCancellableCoroutine { continuation ->
        val packageInstaller = context.packageManager.packageInstaller
        val params =
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(packageName)
                setSize(apkFile.length())
                setInstallLocation(PackageInfo.INSTALL_LOCATION_AUTO)
                setInstallReason(PackageManager.INSTALL_REASON_USER)
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE)
                // Attribute the installation to the calling app.
                setOriginatingUid(request.callingUid)
            }

        val sessionId = packageInstaller.createSession(params)
        InstallContinuationManager.pmContinuations[sessionId] = continuation
        packageInstaller.openSession(sessionId).use { session ->
            session.openWrite("WebAppService", 0, -1).use { output ->
                FileInputStream(apkFile).use { input -> input.copyTo(output) }
                session.fsync(output)
            }

            val pendingIntent =
                PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    Intent(context, PackageManagerReceiver::class.java),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            session.commit(pendingIntent.intentSender)
        }

        continuation.invokeOnCancellation {
            Log.e(TAG, "Installation for $packageName cancelled")
            packageInstaller.abandonSession(sessionId)
            InstallContinuationManager.pmContinuations.remove(sessionId)
        }
    }

    private fun generateApkInfo(request: InstallRequest, manifest: PwaManifest): ApkInfo {
        val appName =
            manifest.shortName
                ?: manifest.name
                ?: run {
                    Log.i(TAG, "Using fallback appName: ${request.appName}")
                    request.appName
                }
        val manifestUri = URI(request.manifestUrl)
        var startUrl =
            manifest.startUrl
                ?: run {
                    Log.i(TAG, "Using fallback startUrl: $DEFAULT_START_URL")
                    DEFAULT_START_URL
                }
        if (!URLUtil.isNetworkUrl(startUrl)) {
            startUrl = manifestUri.resolve(startUrl).toString()
        }
        val displayMode =
            manifest.display
                ?: run {
                    Log.i(TAG, "Using fallback displayMode: $DEFAULT_DISPLAY_MODE")
                    DEFAULT_DISPLAY_MODE
                }
        val backgroundColor =
            validateColor(manifest.backgroundColor, DEFAULT_BACKGROUND_COLOR, "backgroundColor")
        val themeColor = validateColor(manifest.themeColor, DEFAULT_THEME_COLOR, "themeColor")
        val themeColorDark =
            validateColor(manifest.themeColorDark, DEFAULT_THEME_COLOR_DARK, "themeColorDark")
        val navigationColor =
            validateColor(manifest.navigationColor, DEFAULT_NAVIGATION_COLOR, "navigationColor")
        val navigationColorDark =
            validateColor(
                manifest.navigationColorDark,
                DEFAULT_NAVIGATION_COLOR_DARK,
                "navigationColorDark",
            )
        val orientation =
            manifest.orientation
                ?: run {
                    Log.i(TAG, "Using fallback orientation: $DEFAULT_ORIENTATION")
                    DEFAULT_ORIENTATION
                }

        val icons = resolveIcons(manifest, manifestUri)

        // The values are stored raw in ApkInfo and Mustache will automatically HTML-escape
        // them when rendering the AndroidManifest.xml template.
        return ApkInfo(
            appName = appName,
            packageName = generatePackageName(request.callingPackage, request.manifestUrl),
            manifestUrl = request.manifestUrl,
            startUrl = startUrl,
            hostName = manifestUri.host ?: "",
            sdkVersion = APK_SDK_VERSION,
            displayModeFullscreen = displayMode == "fullscreen",
            displayModeFullscreenSticky = displayMode == "fullscreen-sticky",
            displayModeMinimalUi = displayMode == "minimal-ui",
            displayModeBrowser = displayMode == "browser",
            backgroundColor = backgroundColor,
            themeColor = themeColor,
            themeColorDark = themeColorDark,
            navigationColor = navigationColor,
            navigationColorDark = navigationColorDark,
            orientation = orientation,
            icons = icons,
            launchingBrowser = request.callingPackage,
            launchingBrowserName = request.callingAppName.toString(),
        )
    }

    private fun validateColor(color: String?, fallback: String, colorName: String): String {
        if (color == null) {
            Log.i(TAG, "Using fallback $colorName: $fallback (original was null)")
            return fallback
        }

        val parsed = ColorParser.parseColor(color)
        if (parsed != null) {
            return parsed
        }

        Log.w(TAG, "Using fallback $colorName: $fallback (original '$color' is invalid)")
        return fallback
    }

    // TODO(b/448503528): Use origin and manifest ID after parsing the manifest
    private fun generatePackageName(callingPackage: String, manifestUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes =
            digest.digest((callingPackage + manifestUrl).toByteArray(StandardCharsets.UTF_8))
        val hexString = hashBytes.joinToString("") { "%02x".format(it) }
        val prefixedString = PACKAGE_NAME_PREFIX + hexString
        return prefixedString.substring(0, min(prefixedString.length, PACKAGE_NAME_MAX_LENGTH))
    }

    open suspend fun queryPackage(packageName: String, callingUid: Int): Int {
        // Generate a random integer as cookie for performance trace.
        val cookie = Random.nextInt()
        Trace.beginAsyncSection(QUERY_TRACE_NAME, cookie)
        try {
            return keyStore.queryPackage(context.packageManager, packageName, callingUid)
        } finally {
            Trace.endAsyncSection(QUERY_TRACE_NAME, cookie)
        }
    }

    companion object {
        private const val APK_SDK_VERSION = "36"
        private const val DEFAULT_BACKGROUND_COLOR = "#ffffffff"
        private const val DEFAULT_DISPLAY_MODE = "standalone"
        private const val DEFAULT_NAVIGATION_COLOR = "#ff303f9f"
        private const val DEFAULT_NAVIGATION_COLOR_DARK = "#ffff0000"
        private const val DEFAULT_ORIENTATION = "any"
        private const val DEFAULT_START_URL = "/"
        private const val DEFAULT_THEME_COLOR = "#ff303f9f"
        private const val DEFAULT_THEME_COLOR_DARK = "#ff00ff00"
        private const val PACKAGE_NAME_PREFIX = "com.android.webapp"
        private const val PACKAGE_NAME_MAX_LENGTH = 150
        private const val TAG = "WebAppInstaller"

        private const val MAX_MANIFEST_SIZE_BYTES = 1024 * 1024L // 1 MB
        private const val MAX_QUEUE_LENGTH = 1000
        private const val PACKAGE_MANAGER_TIMEOUT_SECONDS = 600L
        private const val NOTIFICATION_CHANNEL_ID = "web_app_installation"
        private const val INSTALL_TRACE_NAME = "PerformWebAppInstall"
        private const val QUERY_TRACE_NAME = "PerformWebAppQuery"
    }
}
