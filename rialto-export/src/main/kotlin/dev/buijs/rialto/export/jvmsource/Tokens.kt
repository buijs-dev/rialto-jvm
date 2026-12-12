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

/** The kinds of [Token]. */
internal enum class TokenType {
    /** A name or a keyword: the parser tells them apart, and a Kotlin name in backticks is never a keyword. */
    IDENTIFIER,
    STRING,
    CHARACTER,
    NUMBER,
    SYMBOL,

    /** A line break, which can end a declaration in Kotlin; a Java source has none. */
    NEWLINE,
}

/** A piece of a string literal: text, or a template with the tokens of its expression. */
internal sealed interface StringPart {
    data class Text(
        val value: String,
    ) : StringPart

    data class Template(
        val tokens: List<Token>,
    ) : StringPart
}

/**
 * One token of a Kotlin or Java source.
 *
 * @property text the source text; for a name in backticks, the name without them
 * @property quoted whether a Kotlin name is written in backticks, which makes it never a keyword
 * @property parts the content of a string or character literal, with its escapes read
 */
internal data class Token(
    val type: TokenType,
    val text: String,
    val line: Int,
    val quoted: Boolean = false,
    val parts: List<StringPart> = emptyList(),
)

/**
 * A source that cannot be read, at [line] (`RIALTO-E005`).
 *
 * @property declaration the name of the declaration being read, which the message starts with
 */
internal class SourceSyntaxException(
    val reason: String,
    val line: Int,
    val declaration: String? = null,
) : Exception(declaration?.let { "$it: $reason" } ?: reason)

/**
 * The tokens of a source and its documentation comments.
 *
 * @property docs each documentation comment, by the index of the first token after it that is no line break
 */
internal data class Lexed(
    val tokens: List<Token>,
    val docs: Map<Int, String>,
)

/**
 * The token as a message shows it: in quotes, or by its code point when it is a character that shows nothing, such
 * as a byte order mark or a control character.
 */
internal val Token.shown: String
    get() {
        val code = text.codePointAt(0)
        val invisible = Character.charCount(code) == text.length && isInvisible(code)
        return if (invisible) "U+" + code.toString(HEX).uppercase().padStart(CODE_DIGITS, '0') else "'$text'"
    }

/** The character at [index] of [text], two halves of a surrogate pair included: never half of one. */
internal fun codePoint(
    text: String,
    index: Int,
): String = text.substring(index, index + Character.charCount(text.codePointAt(index)))

/** Whether [code] shows nothing: a control or format character, half of a surrogate pair, or none at all. */
private fun isInvisible(code: Int): Boolean = Character.isISOControl(code) || Character.getType(code) in INVISIBLE

private val INVISIBLE =
    setOf(Character.FORMAT, Character.SURROGATE, Character.UNASSIGNED, Character.PRIVATE_USE).map(Byte::toInt)

private const val HEX = 16
private const val CODE_DIGITS = 4

/** The text of a name or keyword, unless it is in backticks: never a keyword then. */
internal fun Token.word(): String? = text.takeIf { type == TokenType.IDENTIFIER && !quoted }

internal fun Token.isSymbol(symbol: String): Boolean = type == TokenType.SYMBOL && text == symbol
