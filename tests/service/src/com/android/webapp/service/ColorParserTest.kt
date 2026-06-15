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

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ColorParserTest {

    @Test
    fun testParseColor_Hex3_KeepsAsIs() {
        // #RGB -> #RGB (lowercased)
        assertThat(ColorParser.parseColor("#123")).isEqualTo("#123")
        assertThat(ColorParser.parseColor("  #f00  ")).isEqualTo("#f00")
        assertThat(ColorParser.parseColor("#AbC")).isEqualTo("#abc")
    }

    @Test
    fun testParseColor_Hex4_SwapsChannelsToArgb() {
        // #RGBA -> #ARGB (lowercased)
        // #1234 -> R=1, G=2, B=3, A=4 -> A=4, R=1, G=2, B=3 -> #4123
        assertThat(ColorParser.parseColor("#1234")).isEqualTo("#4123")
        // #f008 -> R=f, G=0, B=0, A=8 -> A=8, R=f, G=0, B=0 -> #8f00
        assertThat(ColorParser.parseColor("#f008")).isEqualTo("#8f00")
    }

    @Test
    fun testParseColor_Hex6_KeepsAsIs() {
        // #RRGGBB -> #RRGGBB
        assertThat(ColorParser.parseColor("#123456")).isEqualTo("#123456")
        assertThat(ColorParser.parseColor("#ff0000")).isEqualTo("#ff0000")
    }

    @Test
    fun testParseColor_Hex8_SwapsChannelsToAarrggbb() {
        // #RRGGBBAA -> #AARRGGBB
        // #12345678 -> R=12, G=34, B=56, A=78 -> #78123456
        assertThat(ColorParser.parseColor("#12345678")).isEqualTo("#78123456")
        // #ff000080 -> R=ff, G=00, B=00, A=80 -> #80ff0000
        assertThat(ColorParser.parseColor("#ff000080")).isEqualTo("#80ff0000")
    }

    @Test
    fun testParseColor_InvalidHex_ReturnsNull() {
        assertThat(ColorParser.parseColor("#")).isNull()
        assertThat(ColorParser.parseColor("#1")).isNull()
        assertThat(ColorParser.parseColor("#12")).isNull()
        assertThat(ColorParser.parseColor("#12345")).isNull()
        assertThat(ColorParser.parseColor("#1234567")).isNull()
        assertThat(ColorParser.parseColor("#123456789")).isNull()
        assertThat(ColorParser.parseColor("#12g")).isNull()
        assertThat(ColorParser.parseColor("#123s")).isNull()
    }

    @Test
    fun testParseColor_Rgb_CommaSeparated() {
        assertThat(ColorParser.parseColor("rgb(204, 24, 54)")).isEqualTo("#ffcc1836") // 204=cc, 24=18, 54=36
        assertThat(ColorParser.parseColor("rgb(0, 0, 0)")).isEqualTo("#ff000000")
        assertThat(ColorParser.parseColor("rgb(255, 255, 255)")).isEqualTo("#ffffffff")
        // With spaces
        assertThat(ColorParser.parseColor("  rgb( 204 , 24 , 54 )  ")).isEqualTo("#ffcc1836")
        // Floats (CSS Color Level 4)
        assertThat(ColorParser.parseColor("rgb(127.5, 127.5, 127.5)")).isEqualTo("#ff808080")
        assertThat(ColorParser.parseColor("rgb(127.2, 127.2, 127.2)")).isEqualTo("#ff7f7f7f")
        // 4 arguments (alias of rgba)
        assertThat(ColorParser.parseColor("rgb(255, 0, 0, 0.5)")).isEqualTo("#80ff0000")
    }

    @Test
    fun testParseColor_Rgb_Percentages() {
        assertThat(ColorParser.parseColor("rgb(100%, 0%, 0%)")).isEqualTo("#ffff0000")
        assertThat(ColorParser.parseColor("rgb(50%, 50%, 50%)")).isEqualTo("#ff808080")
    }

    @Test
    fun testParseColor_Rgba_CommaSeparated() {
        assertThat(ColorParser.parseColor("rgba(204, 24, 54, 0.5)")).isEqualTo("#80cc1836") // 0.5 * 255 = 127.5 -> 128 (80 hex)
        assertThat(ColorParser.parseColor("rgba(255, 0, 0, 1.0)")).isEqualTo("#ffff0000")
        assertThat(ColorParser.parseColor("rgba(255, 0, 0, 0)")).isEqualTo("#00ff0000")
        // Alpha as percentage
        assertThat(ColorParser.parseColor("rgba(255, 0, 0, 50%)")).isEqualTo("#80ff0000")
        // 3 arguments (alias of rgb, opaque)
        assertThat(ColorParser.parseColor("rgba(255, 0, 0)")).isEqualTo("#ffff0000")
    }

    @Test
    fun testParseColor_Rgb_SpaceSeparated_CSS4() {
        assertThat(ColorParser.parseColor("rgb(255 0 0)")).isEqualTo("#ffff0000")
        assertThat(ColorParser.parseColor("rgb(255 0 0 / 0.5)")).isEqualTo("#80ff0000")
        assertThat(ColorParser.parseColor("rgb(255 0 0 / 50%)")).isEqualTo("#80ff0000")
        assertThat(ColorParser.parseColor("rgb(100% 0% 0% / 50%)")).isEqualTo("#80ff0000")
    }

    @Test
    fun testParseColor_Rgba_SpaceSeparated_CSS4() {
        assertThat(ColorParser.parseColor("rgba(255 0 0 / 0.5)")).isEqualTo("#80ff0000")
    }

    @Test
    fun testParseColor_InvalidFunctional_ReturnsNull() {
        assertThat(ColorParser.parseColor("rgb(255, 0)")).isNull() // Too few args
        assertThat(ColorParser.parseColor("rgba(255, 0)")).isNull() // Too few args
        assertThat(ColorParser.parseColor("rgb(255, 0, 0, 0, 0)")).isNull() // Too many args
        assertThat(ColorParser.parseColor("rgba(255, 0, 0, 0, 0)")).isNull() // Too many args
        assertThat(ColorParser.parseColor("rgb(255, 0, 0, 0.5, 0.5)")).isNull() // Too many args
        assertThat(ColorParser.parseColor("rgb(255, 0, 0")).isNull() // Missing paren
    }

    @Test
    fun testParseColor_OutOfBounds_Clamps() {
        // Integer out of bounds
        assertThat(ColorParser.parseColor("rgb(300, 0, 0)")).isEqualTo("#ffff0000") // Clamps to 255
        assertThat(ColorParser.parseColor("rgb(-10, 0, 0)")).isEqualTo("#ff000000") // Clamps to 0

        // Percentage out of bounds
        assertThat(ColorParser.parseColor("rgb(110%, 0%, 0%)")).isEqualTo("#ffff0000") // Clamps to 100% (255)
        assertThat(ColorParser.parseColor("rgb(-10%, 0%, 0%)")).isEqualTo("#ff000000") // Clamps to 0% (0)

        // Alpha out of bounds (percentage and float)
        assertThat(ColorParser.parseColor("rgba(100%, 0%, 0%, -10%)")).isEqualTo("#00ff0000") // Clamps to 0% (00)
        assertThat(ColorParser.parseColor("rgba(100%, 0%, 0%, 110%)")).isEqualTo("#ffff0000") // Clamps to 100% (ff)
        assertThat(ColorParser.parseColor("rgba(100%, 0%, 0%, 1.5)")).isEqualTo("#ffff0000") // Clamps to 1.0 (ff)
        assertThat(ColorParser.parseColor("rgba(100%, 0%, 0%, -0.5)")).isEqualTo("#00ff0000") // Clamps to 0.0 (00)
    }

    @Test
    fun testParseColor_NamedColors_ReturnsNull() {
        assertThat(ColorParser.parseColor("red")).isNull()
        assertThat(ColorParser.parseColor("blue")).isNull()
        assertThat(ColorParser.parseColor("orange")).isNull()
        assertThat(ColorParser.parseColor("not-a-color")).isNull()
    }
}
