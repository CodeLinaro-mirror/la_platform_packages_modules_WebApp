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

package com.android.webapp.service.view

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.android.webapp.service.R
import com.android.webapp.service.model.Screenshot

@Composable
private fun DetailRow(label: String, value: String) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(label)
                append(" ")
            }
            append(value)
        },
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Start
    )
}

@Composable
fun InstallConfirmDialog(
    appName: String,
    startUrl: String,
    appIcon: Bitmap,
    invokingAppName: String,
    description: String? = null,
    screenshots: List<Screenshot> = emptyList(),
    onInstall: () -> Unit,
    onCancel: () -> Unit,
) {
    // TODO: b/498501144 - Validate startUrl before displaying this dialog.
    val uri = Uri.parse(startUrl)
    val developerContactUrl = "${uri.scheme}://${uri.host}/"

    AlertDialog(
        icon = {
            Image(
                bitmap = appIcon.asImageBitmap(),
                // Add description for accessibility purpose
                contentDescription =
                    stringResource(R.string.install_confirm_icon_description, appName),
                modifier = Modifier.size(64.dp),
            )
        },
        title = {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.install_confirm_title, appName),
                    textAlign = TextAlign.Center,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.install_confirm_message, invokingAppName, startUrl),
                    textAlign = TextAlign.Start,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                if (!description.isNullOrEmpty()) {
                    DetailRow(
                        label = stringResource(R.string.install_confirm_description_label),
                        value = description,
                    )
                }
                DetailRow(
                    label = stringResource(R.string.install_confirm_download_size_label),
                    value = stringResource(R.string.install_confirm_download_size_value)
                )
                DetailRow(
                    label = stringResource(R.string.install_confirm_version_label),
                    value = stringResource(R.string.install_confirm_version_value)
                )
                DetailRow(
                    label = stringResource(R.string.install_confirm_developer_contact_label),
                    value = developerContactUrl
                )
            }
        },
        onDismissRequest = onCancel,
        confirmButton = {
            Button(onClick = onInstall) {
                Text(stringResource(R.string.install_confirm_button_install))
            }
        },
        dismissButton = {
            Button(onClick = onCancel) {
                Text(stringResource(R.string.install_confirm_button_cancel))
            }
        },
    )
}
