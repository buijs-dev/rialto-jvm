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

package dev.buijs.rialto.export.jvmsource

/** Returns [text] with its escape sequences translated, as the Java compiler does (JLS 3.10.7). */
internal fun translateEscapes(text: String): String = java(text).translateEscapes()

/** Returns [text] without its incidental white space, as the Java compiler strips a text block (JLS 3.10.6). */
internal fun stripIndent(text: String): String = java(text).stripIndent()

/**
 * Returns [text] as a `java.lang.String`, because Kotlin hides the `translateEscapes` and `stripIndent` of that class.
 */
@Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
private fun java(text: String) = text as java.lang.String

/**
 * Translates the unicode escapes of a Java source into the characters they stand for (JLS 3.3).
 *
 * An escape is written as `\uXXXX`, with one `u` or more. A backslash after an odd number of backslashes does not start
 * an escape, so `\\u0041` stays as written. A backslash that came out of an escape does not start a new escape either.
 */
internal class UnicodeEscapes(
    private val text: String,
) {
    private val read = StringBuilder(text.length)
    private var index = 0

    /** The number of backslashes right before [index] that are written as such in the source. */
    private var backslashes = 0

    /**
     * Returns the whole text with its unicode escapes translated.
     *
     * @throws SourceSyntaxException when `\u` is not followed by four hexadecimal digits
     */
    fun read(): String {
        while (index < text.length) {
            if (isEscape()) {
                escape()
            } else {
                character()
            }
        }

        return read.toString()
    }

    private fun isEscape(): Boolean = backslashes % 2 == 0 && text.startsWith("\\u", index)

    private fun character() {
        val c = text[index++]
        backslashes = if (c == '\\') backslashes + 1 else 0
        read.append(c)
    }

    private fun escape() {
        val start = index++
        while (text.getOrNull(index) == 'u') {
            index++
        }

        val digits = text.substring(index, minOf(index + DIGITS, text.length))
        val hex = digits.length == DIGITS && digits.all { it in HEX_DIGITS }
        if (!hex) {
            val line = text.substring(0, start).lines().size
            throw SourceSyntaxException("'\\u' is not a valid unicode escape", line)
        }

        read.append(digits.toInt(HEX).toChar())
        index += DIGITS
        backslashes = 0
    }

    private companion object {
        const val DIGITS = 4
        const val HEX = 16
        const val HEX_DIGITS = "0123456789abcdefABCDEF"
    }
}
