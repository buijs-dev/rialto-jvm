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
    /** A name or a keyword, which only the parser tells apart. A Kotlin name in backticks is never a keyword. */
    IDENTIFIER,
    STRING,
    CHARACTER,
    NUMBER,
    SYMBOL,

    /** A line break, which can end a declaration in Kotlin. The Java lexer never produces this token. */
    NEWLINE,
}

/** A piece of a string literal, either plain text or a template with the tokens of its expression. */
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
 * @property text the source text, without the backticks when the token is a name in backticks
 * @property quoted whether the token is a Kotlin name in backticks, which is never a keyword
 * @property parts the content of a string or character literal with its escapes translated, or empty for any other
 *   token and for an empty Kotlin string
 */
internal data class Token(
    val type: TokenType,
    val text: String,
    val line: Int,
    val quoted: Boolean = false,
    val parts: List<StringPart> = emptyList(),
)

/**
 * Thrown when a source cannot be read as valid Kotlin or Java (`RIALTO-E005`).
 *
 * @property line the line of the error
 * @property declaration the name of the declaration that contains the error, or null when unknown. The message starts
 *   with this name.
 * @property hint what to write instead, or null when the parser cannot tell
 */
internal class SourceSyntaxException(
    val reason: String,
    val line: Int,
    val declaration: String? = null,
    val hint: String? = null,
) : Exception(declaration?.let { "$it: $reason" } ?: reason)

/**
 * The tokens of a source, with its documentation comments kept apart.
 *
 * @property docs the documentation comments, by the index of the first token after the comment that is not a line break
 */
internal data class Lexed(
    val tokens: List<Token>,
    val docs: Map<Int, String>,
)

/**
 * The token as an error message shows it, always on one line.
 *
 * - A single invisible character, such as a byte order mark, is shown as `U+XXXX`.
 * - Any other text is shown in quotes. When the text has more than one line, only the first is shown, followed by `…`.
 */
internal val Token.shown: String
    get() {
        val code = text.codePointAt(0)
        val invisible = Character.charCount(code) == text.length && isInvisible(code)
        val first = text.lineSequence().first()
        val line = if (first.length < text.length) "$first…" else text
        return if (invisible) "U+" + code.toString(HEX).uppercase().padStart(CODE_DIGITS, '0') else "'$line'"
    }

/**
 * Returns the annotation whose `@` is the token at [at], with only its name and line.
 *
 * The name leaves out a use-site target, so `@field:A` has the name `A`.
 */
internal fun List<Token>.annotationAt(at: Int): Annotation {
    val first = if (isSymbolAt(at + 2, ":")) at + 3 else at + 1
    var end = first + 1
    while (isSymbolAt(end, ".")) {
        end += 2
    }

    val name = subList(first.coerceAtMost(size), end.coerceAtMost(size)).joinToString("") { it.text }
    return Annotation(name, this[at].line, emptyList())
}

private fun List<Token>.isSymbolAt(
    at: Int,
    symbol: String,
): Boolean = getOrNull(at)?.isSymbol(symbol) == true

/** Returns the character at [index] of [text] as a string, with both halves when it is a surrogate pair. */
internal fun codePoint(
    text: String,
    index: Int,
): String = text.substring(index, index + Character.charCount(text.codePointAt(index)))

/**
 * Checks whether [code] is a character that shows nothing in print.
 *
 * This holds for a control or format character, half of a surrogate pair, a private-use character and an unassigned
 * code point.
 */
private fun isInvisible(code: Int): Boolean = Character.isISOControl(code) || Character.getType(code) in INVISIBLE

private val INVISIBLE =
    setOf(Character.FORMAT, Character.SURROGATE, Character.UNASSIGNED, Character.PRIVATE_USE).map(Byte::toInt)

private const val HEX = 16
private const val CODE_DIGITS = 4

/** Returns the text of a name or keyword token. Returns null for any other token, and for a name in backticks. */
internal fun Token.word(): String? = text.takeIf { type == TokenType.IDENTIFIER && !quoted }

internal fun Token.isSymbol(symbol: String): Boolean = type == TokenType.SYMBOL && text == symbol
