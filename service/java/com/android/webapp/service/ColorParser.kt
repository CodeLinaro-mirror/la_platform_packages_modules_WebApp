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

import android.util.Log
import java.util.Locale
import kotlin.math.roundToInt

/** Utility class to parse and normalize CSS colors to Android hex format. */
object ColorParser {
    private const val TAG = "ColorParser"

    /**
     * Parses a CSS color string and returns a normalized Android hex color string
     * (#RGB, #ARGB, #RRGGBB, or #AARRGGBB). Returns null if the color format is unsupported or
     * invalid.
     *
     * Supported formats:
     * - Hex: #RGB, #RGBA, #RRGGBB, #RRGGBBAA (case-insensitive).
     * - Functional: rgb(r, g, b), rgba(r, g, b, a). Supports comma-separated and CSS4
     *   space-separated arguments. Components can be integers (0-255) or percentages (0%-100%).
     *   Alpha can be a float (0.0-1.0) or percentage.
     *
     * Named colors (like 'red') are NOT supported and will return null.
     */
    fun parseColor(color: String): String? {
        val cleaned = color.trim().lowercase(Locale.ROOT)
        Log.v(TAG, "parseColor: parsing '$color' (cleaned: '$cleaned')")

        // 1. Try Hex
        val hex = parseHex(cleaned)
        if (hex != null) {
            Log.v(TAG, "parseColor: parsed as hex: $hex")
            return hex
        }

        // 2. Try Functional (rgb/rgba)
        val functional = parseFunctional(cleaned)
        if (functional != null) {
            Log.v(TAG, "parseColor: parsed as functional: $functional")
            return functional
        }

        Log.w(TAG, "parseColor: failed to parse '$color'")
        return null
    }

    private fun parseHex(color: String): String? {
        if (!color.startsWith("#")) return null
        val hex = color.substring(1)
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' }) {
            Log.w(TAG, "parseHex: invalid chars in hex '$color'")
            return null
        }

        return when (hex.length) {
            3,
            6 -> {
                "#$hex"
            }
            4 -> {
                val rgb = hex.substring(0, 3)
                val a = hex[3]
                "#$a$rgb"
            }
            8 -> {
                val rrggbb = hex.substring(0, 6)
                val aa = hex.substring(6, 8)
                "#$aa$rrggbb"
            }
            else -> {
                Log.w(TAG, "parseHex: invalid hex length ${hex.length} for '$color'")
                null
            }
        }
    }

    private fun parseFunctional(color: String): String? {
        val isRgba = color.startsWith("rgba(")
        val isRgb = color.startsWith("rgb(")
        if (!isRgb && !isRgba) return null

        val startIdx = if (isRgba) 5 else 4
        if (!color.endsWith(")")) {
            Log.w(TAG, "parseFunctional: missing closing parenthesis in '$color'")
            return null
        }

        val content = color.substring(startIdx, color.length - 1).trim()
        val normalized = content.replace(',', ' ').replace('/', ' ')
        val tokens = normalized.split("\\s+".toRegex()).filter { it.isNotEmpty() }

        // In CSS Color Level 4, rgb() and rgba() are full aliases, accepting 3 or 4 arguments.
        if (tokens.size !in 3..4) {
            Log.w(
                TAG,
                "parseFunctional: invalid number of arguments (${tokens.size}, expected 3 or 4) in '$color'",
            )
            return null
        }

        try {
            val r = parseComponent(tokens[0], 255) ?: return null
            val g = parseComponent(tokens[1], 255) ?: return null
            val b = parseComponent(tokens[2], 255) ?: return null
            val a =
                if (tokens.size == 4) {
                    parseAlpha(tokens[3]) ?: return null
                } else {
                    255
                }

            return "#%02x%02x%02x%02x".format(java.util.Locale.US, a, r, g, b)
        } catch (e: Exception) {
            Log.w(TAG, "parseFunctional: error parsing components in '$color'", e)
            return null
        }
    }

    /**
     * Parses a percentage string (e.g. "50%") and scales it to the [max] value. Precondition:
     * [token] must end with "%". Returns the scaled integer value (0..max), or null if parsing
     * fails.
     */
    private fun parsePercentage(token: String, max: Int): Int? {
        val pctStr = token.dropLast(1)
        val pct = pctStr.toFloatOrNull()
        if (pct == null) {
            Log.w(TAG, "parsePercentage: failed to parse float from '$pctStr' in '$token'")
            return null
        }
        val clampedPct = pct.coerceIn(0f, 100f)
        if (pct != clampedPct) {
            Log.w(TAG, "parsePercentage: percentage '$pct' out of bounds (0-100) in '$token', clamping to '$clampedPct'")
        }
        return ((clampedPct / 100f) * max).roundToInt()
    }

    /**
     * Parses a color component (R, G, or B). It can be either a number (0-max, floats allowed) or a
     * percentage (0%-100%). Returns the integer value (0-max), or null if parsing fails.
     */
    private fun parseComponent(token: String, max: Int): Int? {
        if (token.endsWith("%")) {
            return parsePercentage(token, max)
        }
        val valueFloat = token.toFloatOrNull()
        if (valueFloat == null) {
            Log.w(TAG, "parseComponent: failed to parse number token '$token'")
            return null
        }
        val value = valueFloat.roundToInt()
        val clampedValue = value.coerceIn(0, max)
        if (value != clampedValue) {
            Log.w(TAG, "parseComponent: value '$value' (from '$token') out of bounds (0-$max), clamping to '$clampedValue'")
        }
        return clampedValue
    }

    /**
     * Parses the alpha component. It can be either a percentage (0%-100%) or a float value
     * (0.0-1.0). Returns the alpha value scaled to 0..255, or null if parsing fails.
     */
    private fun parseAlpha(token: String): Int? {
        if (token.endsWith("%")) {
            return parsePercentage(token, 255)
        }
        val value = token.toFloatOrNull()
        if (value == null) {
            Log.w(TAG, "parseAlpha: failed to parse float token '$token'")
            return null
        }
        val clampedValue = value.coerceIn(0f, 1.0f)
        if (value != clampedValue) {
            Log.w(TAG, "parseAlpha: alpha '$value' out of bounds (0.0-1.0) in '$token', clamping to '$clampedValue'")
        }
        return (clampedValue * 255f).roundToInt()
    }
}
