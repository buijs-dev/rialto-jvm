/**
 * Copyright (c) 2021 - 2026 Buijs Software
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package dev.buijs.rialto.core.utilities

/**
 * Orders strings by code point, as the specification orders file names (K1.9, K5.2).
 *
 * [String.compareTo] compares UTF-16 units instead. The two orders differ for characters outside the Basic Multilingual
 * Plane, such as an emoji. Those come after U+E000 to U+FFFF by code point, but before them by UTF-16 unit.
 */
internal val codePointOrder: Comparator<String> =
    Comparator { a, b ->
        var i = 0
        var j = 0
        var order = 0
        while (order == 0 && i < a.length && j < b.length) {
            val x = a.codePointAt(i)
            val y = b.codePointAt(j)
            order = x.compareTo(y)
            i += Character.charCount(x)
            j += Character.charCount(y)
        }

        if (order != 0) order else (a.length - i).compareTo(b.length - j)
    }

/**
 * Orders JSON Pointers segment by segment, so that findings are listed by place.
 *
 * - Two numbers are compared by value, so `/mappings/2` comes before `/mappings/10`.
 * - A number comes before a name.
 * - Two names are compared alphabetically, not by their order in the document.
 * - An element comes before everything inside it.
 */
internal val pointerOrder: Comparator<String> =
    Comparator { a, b ->
        val left = a.split('/')
        val right = b.split('/')
        left
            .zip(right) { x, y -> compareSegments(x, y) }
            .firstOrNull { it != 0 }
            ?: left.size.compareTo(right.size)
    }

private fun compareSegments(
    a: String,
    b: String,
): Int {
    val x = a.toBigIntegerOrNull()
    val y = b.toBigIntegerOrNull()
    return when {
        x == null && y == null -> a.compareTo(b)
        x == null -> 1
        y == null -> -1
        else -> x.compareTo(y)
    }
}
