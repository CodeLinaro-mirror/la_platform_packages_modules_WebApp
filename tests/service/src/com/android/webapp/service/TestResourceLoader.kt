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

import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * Loads a test resource stream from the root classpath.
 */
private fun getResourceStream(fileName: String): InputStream =
    TestResourceLoader::class.java.getResourceAsStream("/$fileName")
        ?: throw IllegalArgumentException("Test resource '$fileName' not found on classpath.")

/**
 * Reads a test resource file from the classpath as a UTF-8 string.
 */
fun getTestResourceText(fileName: String): String =
    getResourceStream(fileName).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }

/**
 * Reads a test resource file from the classpath as a byte array.
 */
fun getTestResourceBytes(fileName: String): ByteArray =
    getResourceStream(fileName).use { it.readBytes() }

private object TestResourceLoader
