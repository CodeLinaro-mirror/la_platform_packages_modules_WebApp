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
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationReceiverTest {

    private lateinit var context: Context
    private lateinit var receiver: NotificationReceiver
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        receiver = NotificationReceiver()
        notificationManager = context.getSystemService(NotificationManager::class.java);
    }

    @After
    fun tearDown() {
        notificationManager.cancelAll()
        notificationManager.deleteNotificationChannel("test_webapp_channel")
    }

    @Test
    fun onReceive_validDismissIntent_cancelsNotification() {
        val notificationId = postTestNotification()
        val intent = createDismissIntent(notificationId)

        receiver.onReceive(context, intent)

        assertNotificationCancelled(notificationId)
    }

    @Test
    fun onReceive_dismissIntentWithMissingId_doesNotCancel() {
        val notificationId = postTestNotification()
        val intent = createDismissIntent(notificationId = null)

        receiver.onReceive(context, intent)

        assertNotificationActive(notificationId)
    }

    @Test
    fun onReceive_dismissIntentWithInvalidId_doesNotCancel() {
        val notificationId = postTestNotification()
        val intent = createDismissIntent(notificationId = -1)

        receiver.onReceive(context, intent)

        assertNotificationActive(notificationId)
    }

    @Test
    fun onReceive_unhandledAction_doesNotCancel() {
        val notificationId = postTestNotification()
        val intent =
            Intent("com.android.webapp.service.action.UNKNOWN_ACTION").apply {
                putExtra(NotificationReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            }

        receiver.onReceive(context, intent)

        assertNotificationActive(notificationId)
    }

    @Test
    fun onReceive_nullAction_doesNotCancel() {
        val notificationId = postTestNotification()
        val intent =
            Intent().apply {
                putExtra(NotificationReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            }

        receiver.onReceive(context, intent)

        assertNotificationActive(notificationId)
    }

    private fun createDismissIntent(notificationId: Int? = 1001): Intent =
        Intent(NotificationReceiver.ACTION_DISMISS_NOTIFICATION).apply {
            notificationId?.let { putExtra(NotificationReceiver.EXTRA_NOTIFICATION_ID, it) }
        }

    private fun postTestNotification(notificationId: Int = 1001): Int {
        val channelId = "test_webapp_channel"
        val channel =
            NotificationChannel(
                channelId,
                "Test Channel",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        notificationManager.createNotificationChannel(channel)
        val notification =
            Notification.Builder(context, channelId)
                .setContentTitle("Test WebApp Notification")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        notificationManager.notify(notificationId, notification)
        assertNotificationActive(notificationId)
        return notificationId
    }

    private fun assertNotificationActive(id: Int) {
        val isActive = waitForCondition {
            notificationManager.activeNotifications.any { it.id == id }
        }
        assertThat(isActive).isTrue()
    }

    private fun assertNotificationCancelled(id: Int) {
        val isCancelled = waitForCondition {
            notificationManager.activeNotifications.none { it.id == id }
        }
        assertThat(isCancelled).isTrue()
    }

    private fun waitForCondition(
        timeoutMs: Long = 3000,
        intervalMs: Long = 50,
        condition: () -> Boolean,
    ): Boolean {
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            if (condition()) return true
            Thread.sleep(intervalMs)
        }
        return condition()
    }
}
