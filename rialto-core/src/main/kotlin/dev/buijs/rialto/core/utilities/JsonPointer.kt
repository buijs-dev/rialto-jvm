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

import java.net.URLDecoder

/** JSON Pointers (RFC 6901), as diagnostics use them to point at an element of a document. */
internal object JsonPointer {
    /** Escapes one JSON Pointer segment. */
    fun segment(name: String): String = name.replace("~", "~0").replace("/", "~1")

    /** Builds a JSON Pointer from its [segments], each converted to a string and escaped. */
    fun of(vararg segments: Any): String = of(segments.map { it.toString() })

    /** Builds a JSON Pointer from its [segments], each escaped. */
    fun of(segments: Iterable<String>): String = segments.joinToString("") { "/" + segment(it) }

    /**
     * Returns the JSON Pointer in [fragment], the part of a URI after the `#` (RFC 6901 §6).
     *
     * The fragment is percent-decoded, but a `+` stays a `+`. Returns null when a `%` is not followed by two
     * hexadecimal digits.
     */
    fun ofFragment(fragment: String): String? =
        if (NO_ESCAPE in fragment) {
            null
        } else {
            // In a form a `+` is a space, in a fragment it is itself.
            URLDecoder.decode(fragment.replace("+", "%2B"), Charsets.UTF_8)
        }

    private val NO_ESCAPE = Regex("%(?![0-9A-Fa-f]{2})")

    /**
     * Returns the unescaped segments of [pointer], or null when [pointer] is no JSON Pointer.
     *
     * The pointer to the whole document is empty and has no segments.
     */
    fun segments(pointer: String): List<String>? =
        when {
            pointer.isEmpty() -> emptyList()
            !pointer.startsWith('/') -> null
            else -> pointer.drop(1).split('/').map { it.replace("~1", "/").replace("~0", "~") }
        }
}
