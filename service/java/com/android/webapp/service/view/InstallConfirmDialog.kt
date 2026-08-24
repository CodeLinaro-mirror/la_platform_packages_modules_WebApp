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
import android.text.BidiFormatter
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.outlined.InstallDesktop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.android.webapp.service.R
import com.android.webapp.service.image.ImageLoader
import com.android.webapp.service.model.Screenshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Test tag for the [ScreenshotPager] container box to allow UI testing of visibility states. */
@VisibleForTesting const val SCREENSHOT_PAGER_TEST_TAG = "screenshot_pager"

/** Test tag for an individual loaded screenshot [Image] node. */
@VisibleForTesting const val SCREENSHOT_IMAGE_TEST_TAG = "screenshot_image"

/** Test tag for an individual loading/shimmer screenshot placeholder box. */
@VisibleForTesting const val SCREENSHOT_SHIMMER_TEST_TAG = "screenshot_shimmer"

/**
 * CompositionLocal providing the image loading function for screenshots. Defaults to downloading
 * and decoding via [ImageLoader] on [Dispatchers.IO], but can be overridden in tests to
 * deterministically control async loading and failure behaviors.
 */
@VisibleForTesting
val LocalScreenshotLoader =
    staticCompositionLocalOf<suspend (String) -> Bitmap?> {
        { url -> withContext(Dispatchers.IO) { ImageLoader.downloadAndDecode(url) } }
    }

private object DialogDimens {
    const val VIEWPORT_SCROLL_RATIO = 0.7f
    val APP_ICON_SIZE = 32.dp
    val HEADER_HORIZONTAL_PADDING = 16.dp
    val HEADER_VERTICAL_PADDING = 12.dp
    val HEADER_ICON_TEXT_SPACING = 10.dp
    // Default AlertDialog content spacing is 16dp, we need an additional 4dp to match Figma's 20dp.
    val DIALOG_CONTENT_TOP_PADDING = 4.dp
    val CARD_CORNER_RADIUS_LARGE = 20.dp
    val CARD_CORNER_RADIUS_SMALL = 2.dp
    val CARD_SPACING = 2.dp
    val DETAILS_HORIZONTAL_PADDING = 16.dp
    val DETAILS_TOP_PADDING = 16.dp
    val DETAILS_BOTTOM_PADDING = 12.dp
    val DETAILS_ITEM_SPACING = 4.dp
    val PAGER_TOP_PADDING = 12.dp
    val SCREENSHOT_HEIGHT = 167.dp
    val SCREENSHOT_SPACING = 8.dp
    val SCREENSHOT_CORNER_RADIUS = 12.dp
    val FLOATING_ARROW_OFFSET = 8.dp
    const val FALLBACK_ASPECT_WIDE = 16f / 9f
    const val FALLBACK_ASPECT_NARROW = 9f / 20f
}

@Composable
fun InstallConfirmDialog(
    appName: String,
    startUrl: String,
    appIcon: Bitmap,
    invokingAppName: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    screenshots: List<Screenshot> = emptyList(),
    onInstall: () -> Unit,
    onCancel: () -> Unit,
) {
    // TODO: b/498501144 - Validate startUrl before displaying this dialog.
    val uri = Uri.parse(startUrl)
    val developerContactUrl = "${uri.scheme}://${uri.host}/"
    val appIconImageBitmap = remember(appIcon) { appIcon.asImageBitmap() }

    AlertDialog(
        icon = {
            Icon(
                imageVector = Icons.Outlined.InstallDesktop,
                contentDescription = null,
                modifier = Modifier.size(DialogDimens.APP_ICON_SIZE),
            )
        },
        title = {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val titleText =
                    stringResource(R.string.install_confirm_dialog_title, invokingAppName)
                Text(
                    // Wrap with BidiFormatter to prevent trailing punctuation (like '?') from
                    // flipping to the start when LTR text is displayed in RTL layouts.
                    text =
                        remember(titleText) { BidiFormatter.getInstance().unicodeWrap(titleText) },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
            }
        },
        text = {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(top = DialogDimens.DIALOG_CONTENT_TOP_PADDING)
                        .verticalScroll(rememberScrollState())
            ) {
                HeaderCard(appName = appName, appIcon = appIconImageBitmap)

                Spacer(modifier = Modifier.height(DialogDimens.CARD_SPACING))

                DetailsCard(
                    startUrl = startUrl,
                    developerContact = developerContactUrl,
                    description = description,
                    screenshots = screenshots,
                )
            }
        },
        onDismissRequest = onCancel,
        confirmButton = {
            Button(onClick = onInstall) {
                Text(stringResource(R.string.install_confirm_button_allow))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onCancel) {
                Text(stringResource(R.string.install_confirm_button_cancel))
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun HeaderCard(appName: String, appIcon: ImageBitmap) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape =
            RoundedCornerShape(
                topStart = DialogDimens.CARD_CORNER_RADIUS_LARGE,
                topEnd = DialogDimens.CARD_CORNER_RADIUS_LARGE,
                bottomStart = DialogDimens.CARD_CORNER_RADIUS_SMALL,
                bottomEnd = DialogDimens.CARD_CORNER_RADIUS_SMALL,
            ),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        AppHeader(appName = appName, appIcon = appIcon)
    }
}

@Composable
private fun AppHeader(appName: String, appIcon: ImageBitmap) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .padding(
                    horizontal = DialogDimens.HEADER_HORIZONTAL_PADDING,
                    vertical = DialogDimens.HEADER_VERTICAL_PADDING,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            bitmap = appIcon,
            contentDescription = null,
            modifier = Modifier.size(DialogDimens.APP_ICON_SIZE),
        )
        Spacer(modifier = Modifier.width(DialogDimens.HEADER_ICON_TEXT_SPACING))
        Text(
            text = appName,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailsCard(
    startUrl: String,
    developerContact: String,
    description: String? = null,
    screenshots: List<Screenshot> = emptyList(),
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape =
            RoundedCornerShape(
                topStart = DialogDimens.CARD_CORNER_RADIUS_SMALL,
                topEnd = DialogDimens.CARD_CORNER_RADIUS_SMALL,
                bottomStart = DialogDimens.CARD_CORNER_RADIUS_LARGE,
                bottomEnd = DialogDimens.CARD_CORNER_RADIUS_LARGE,
            ),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(
                        start = DialogDimens.DETAILS_HORIZONTAL_PADDING,
                        top = DialogDimens.DETAILS_TOP_PADDING,
                        end = DialogDimens.DETAILS_HORIZONTAL_PADDING,
                        bottom = DialogDimens.DETAILS_BOTTOM_PADDING,
                    ),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(DialogDimens.DETAILS_ITEM_SPACING),
        ) {
            DetailRow(
                label = stringResource(R.string.install_confirm_install_from_label),
                value = startUrl,
            )
            if (!description.isNullOrEmpty()) {
                ExpandableDescriptionRow(
                    label = stringResource(R.string.install_confirm_description_label),
                    value = description,
                )
            }
            DetailRow(
                label = stringResource(R.string.install_confirm_download_size_label),
                value = stringResource(R.string.install_confirm_download_size_value),
            )
            DetailRow(
                label = stringResource(R.string.install_confirm_version_label),
                value = stringResource(R.string.install_confirm_version_value),
            )
            DetailRow(
                label = stringResource(R.string.install_confirm_developer_contact_label),
                value = developerContact,
            )

            if (screenshots.isNotEmpty()) {
                ScreenshotPager(
                    screenshots = screenshots,
                    modifier = Modifier.padding(top = DialogDimens.PAGER_TOP_PADDING),
                )
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    // Isolate label and value to prevent neutral punctuation (colons, slashes, '~') from
    // flipping in mixed LTR/RTL text.
    val formattedLabel = remember(label) { BidiFormatter.getInstance().unicodeWrap(label) }
    val formattedValue = remember(value) { BidiFormatter.getInstance().unicodeWrap(value) }
    Text(
        text =
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(formattedLabel)
                    append(" ")
                }
                append(formattedValue)
            },
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Start,
    )
}

@Composable
private fun ExpandableDescriptionRow(label: String, value: String) {
    var isExpanded by rememberSaveable(label, value) { mutableStateOf(false) }
    var truncatedText by remember(label, value) { mutableStateOf<AnnotatedString?>(null) }

    val moreString = stringResource(R.string.install_confirm_more)
    val primaryColor = MaterialTheme.colorScheme.primary

    val formattedLabel = remember(label) { BidiFormatter.getInstance().unicodeWrap(label) }
    val fullText = remember(formattedLabel, value) { buildDescriptionText(formattedLabel, value) }

    Text(
        text = if (isExpanded) fullText else (truncatedText ?: fullText),
        maxLines = if (isExpanded) Int.MAX_VALUE else 2,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Start,
        modifier =
            Modifier.fillMaxWidth()
                .animateContentSize()
                .semantics {
                    // For screen readers, always announce the full unabridged description
                    contentDescription = fullText.text
                }
                .clickable(
                    enabled = isExpanded || truncatedText != null,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    isExpanded = !isExpanded
                },
        onTextLayout = { textLayoutResult ->
            if (!isExpanded && truncatedText == null && textLayoutResult.hasVisualOverflow) {
                // Target the last visible line (line 0 or 1).
                val targetLine = (textLayoutResult.lineCount - 1).coerceAtMost(1)
                val lastCharIndex = textLayoutResult.getLineEnd(targetLine, visibleEnd = true)
                // Add 1 to account for the space between the label and the value
                val labelPrefixLength = formattedLabel.length + 1
                // We cut an additional 12 characters of buffer to account for proportional font
                // width variance (e.g. replacing "iiiiii" with "...More" leads to a wider cut)
                val valueCutIndex =
                    (lastCharIndex - labelPrefixLength - moreString.length - 12).coerceIn(
                        0,
                        value.length,
                    )
                // Guard against cutting between UTF-16 surrogate pairs (e.g., emojis)
                val safeCutIndex =
                    if (valueCutIndex > 0 && Character.isHighSurrogate(value[valueCutIndex - 1])) {
                        valueCutIndex - 1
                    } else {
                        valueCutIndex
                    }

                truncatedText =
                    buildDescriptionText(
                        formattedLabel = formattedLabel,
                        value = value.substring(0, safeCutIndex),
                        moreText = moreString,
                        moreColor = primaryColor,
                    )
            }
        },
    )
}

private fun buildDescriptionText(
    formattedLabel: String,
    value: String,
    moreText: String? = null,
    moreColor: Color = Color.Unspecified,
): AnnotatedString {
    val formattedValue = BidiFormatter.getInstance().unicodeWrap(value)
    return buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(formattedLabel)
            append(" ")
        }
        append(formattedValue)
        if (moreText != null) {
            withStyle(SpanStyle(color = moreColor, fontWeight = FontWeight.Bold)) {
                append(moreText)
            }
        }
    }
}

@Composable
private fun ScreenshotPager(screenshots: List<Screenshot>, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    // Cache bitmaps to avoid re-downloading them whenever the user scrolls the pager.
    val bitmapCache = remember { mutableStateMapOf<String, Bitmap>() }
    // Track failed URLs to avoid re-downloading them, also hide the pager if all screenshots fail.
    val failedUrls = remember { mutableStateMapOf<String, Boolean>() }

    // Deduplicate screenshots by URL to ensure stable, unique item keys for LazyRow.
    val distinctScreenshots = remember(screenshots) { screenshots.distinctBy { it.url } }
    val visibleScreenshots = distinctScreenshots.filter { it.url !in failedUrls }

    if (visibleScreenshots.isEmpty()) {
        return
    }

    // Tagged with SCREENSHOT_PAGER_TEST_TAG so tests can verify the pager container's
    // presence/absence.
    Box(modifier = modifier.fillMaxWidth().testTag(SCREENSHOT_PAGER_TEST_TAG)) {
        ScreenshotList(
            screenshots = visibleScreenshots,
            bitmapCache = bitmapCache,
            listState = listState,
            onDownloadFailed = { url -> failedUrls[url] = true },
        )

        if (listState.canScrollBackward) {
            FloatingArrowButton(
                isForward = false,
                modifier =
                    Modifier.align(Alignment.CenterStart)
                        .offset(x = -DialogDimens.FLOATING_ARROW_OFFSET),
                onClick = {
                    coroutineScope.launch { listState.animateCarouselScroll(forward = false) }
                },
            )
        }

        if (listState.canScrollForward) {
            FloatingArrowButton(
                isForward = true,
                modifier =
                    Modifier.align(Alignment.CenterEnd)
                        .offset(x = DialogDimens.FLOATING_ARROW_OFFSET),
                onClick = {
                    coroutineScope.launch { listState.animateCarouselScroll(forward = true) }
                },
            )
        }
    }
}

@Composable
private fun ScreenshotList(
    screenshots: List<Screenshot>,
    bitmapCache: MutableMap<String, Bitmap>,
    listState: LazyListState,
    onDownloadFailed: (String) -> Unit,
) {
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth().height(DialogDimens.SCREENSHOT_HEIGHT),
        horizontalArrangement = Arrangement.spacedBy(DialogDimens.SCREENSHOT_SPACING),
    ) {
        items(items = screenshots, key = { it.url }) { screenshot ->
            ScreenshotItem(
                screenshot = screenshot,
                bitmapCache = bitmapCache,
                onDownloadFailed = onDownloadFailed,
            )
        }
    }
}

@Composable
private fun ScreenshotItem(
    screenshot: Screenshot,
    bitmapCache: MutableMap<String, Bitmap>,
    onDownloadFailed: (String) -> Unit,
) {
    val bitmap = bitmapCache[screenshot.url]
    // Read the screenshot loader from CompositionLocal (defaults to ImageLoader.downloadAndDecode).
    val imageLoader = LocalScreenshotLoader.current

    LaunchedEffect(screenshot.url) {
        if (bitmap == null) {
            val loadedBitmap = imageLoader(screenshot.url)
            if (loadedBitmap != null) {
                bitmapCache[screenshot.url] = loadedBitmap
            } else {
                onDownloadFailed(screenshot.url)
            }
        }
    }

    val description =
        screenshot.label ?: stringResource(R.string.install_confirm_screenshot_fallback)

    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier =
                Modifier.fillMaxHeight()
                    .clip(RoundedCornerShape(DialogDimens.SCREENSHOT_CORNER_RADIUS))
                    .testTag(SCREENSHOT_IMAGE_TEST_TAG),
        )
    } else {
        ShimmerBox(
            screenshot = screenshot,
            modifier =
                Modifier.fillMaxHeight()
                    .clip(RoundedCornerShape(DialogDimens.SCREENSHOT_CORNER_RADIUS))
                    .semantics { contentDescription = description }
                    .testTag(SCREENSHOT_SHIMMER_TEST_TAG),
        )
    }
}

@Composable
private fun ShimmerBox(screenshot: Screenshot, modifier: Modifier = Modifier) {
    // For the shimmer effect, fallback to portrait aspect ratio if not given since it's
    // more common.
    val fallbackAspect =
        if (screenshot.formFactor == Screenshot.FormFactor.WIDE) DialogDimens.FALLBACK_ASPECT_WIDE
        else DialogDimens.FALLBACK_ASPECT_NARROW
    val safeAspect = screenshot.aspectRatio?.takeIf { it > 0f && it.isFinite() } ?: fallbackAspect

    Box(modifier = modifier.aspectRatio(safeAspect).shimmerEffect())
}

@Composable
private fun FloatingArrowButton(
    isForward: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    SmallFloatingActionButton(onClick = onClick, modifier = modifier, shape = CircleShape) {
        Icon(
            imageVector =
                if (isForward) {
                    Icons.AutoMirrored.Filled.NavigateNext
                } else {
                    Icons.AutoMirrored.Filled.NavigateBefore
                },
            contentDescription =
                if (isForward) {
                    stringResource(id = R.string.install_confirm_next_screenshot)
                } else {
                    stringResource(id = R.string.install_confirm_previous_screenshot)
                },
        )
    }
}

/**
 * Apply a shimmer effect as background to the composable. Note: Copied from the implementation in
 * //packages/providers/MediaProvider/photopicker/src/com/android/photopicker/extensions/Modifier.kt
 */
private fun Modifier.shimmerEffect(): Modifier = composed {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val transition = rememberInfiniteTransition()
    val startOffsetX by
        transition.animateFloat(
            initialValue = -size.width.toFloat(),
            targetValue = 2 * size.width.toFloat(),
            animationSpec = infiniteRepeatable(animation = tween(durationMillis = 3000)),
        )
    val colors =
        listOf(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.surfaceVariant,
        )

    onGloballyPositioned { size = it.size }
        .drawBehind {
            drawRect(
                brush =
                    Brush.linearGradient(
                        colors = colors,
                        start = Offset(startOffsetX, 0f),
                        end = Offset(startOffsetX + size.width.toFloat(), size.height.toFloat()),
                    )
            )
        }
}

private suspend fun LazyListState.animateCarouselScroll(forward: Boolean) {
    val sign = if (forward) 1f else -1f
    animateScrollBy(
        sign * layoutInfo.viewportSize.width.toFloat() * DialogDimens.VIEWPORT_SCROLL_RATIO
    )
}
