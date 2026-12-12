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

/**
 * Splits Kotlin source into tokens by the lexical grammar of Kotlin. Comments are dropped and documentation comments
 * kept apart; a line break is a token, as it can end a declaration. What does not read as Kotlin, such as a string
 * that is never closed, is a [SourceSyntaxException].
 */
internal class KotlinLexer(
    text: String,
) {
    /**
     * The source with `\n` as its only line break, as the Kotlin compiler reads it, and without the byte order mark
     * that some editors on Windows write first.
     */
    private val source = text.removePrefix(BYTE_ORDER_MARK).replace("\r\n", "\n").replace('\r', '\n')
    private var index = 0
    private var line = 1
    private val docs = mutableMapOf<Int, String>()

    /** The last documentation comment, until a token takes it. */
    private var doc: String? = null

    fun lex(): Lexed {
        if (source.startsWith("#!")) {
            skipLineComment()
        }

        return Lexed(tokens(template = false), docs)
    }

    /** The tokens up to the end of the source or, in a [template], up to and past its closing `}`. */
    private fun tokens(template: Boolean): List<Token> {
        val start = line
        val tokens = mutableListOf<Token>()
        var depth = 0
        while (index < source.length) {
            val closesTemplate = source[index] == '}' && depth == 0
            if (template && closesTemplate) {
                index++
                return tokens
            }

            val token = next() ?: continue
            depth += BRACES[token.text.takeIf { token.type == TokenType.SYMBOL }] ?: 0
            if (!template && token.type != TokenType.NEWLINE) {
                doc?.let { docs[tokens.size] = it }
                doc = null
            }

            tokens += token
        }

        if (template) {
            throw SourceSyntaxException(STRING_NOT_CLOSED, start)
        }

        return tokens
    }

    /** The token at [index], or null for whitespace and comments. */
    private fun next(): Token? {
        val c = source[index]
        return when {
            c == '\n' -> newline()
            c.isWhitespace() -> skip()
            source.startsWith("//", index) -> skipLineComment()
            source.startsWith("/*", index) -> blockComment()
            c == '"' -> string(dollars = 0)
            c == '$' -> dollars()
            c == '\'' -> character()
            c == '`' -> quotedName()
            c.isDigit() -> number()
            isNameStart(c) -> name()
            else -> symbol()
        }
    }

    private fun newline(): Token {
        val token = Token(TokenType.NEWLINE, "\n", line)
        line++
        index++
        return token
    }

    private fun skip(): Token? {
        index++
        return null
    }

    private fun skipLineComment(): Token? {
        while (index < source.length && source[index] != '\n') {
            index++
        }

        return null
    }

    /** A block comment, nested ones included; a documentation comment is kept for the next token. */
    private fun blockComment(): Token? {
        val start = index
        val startLine = line
        var depth = 0
        do {
            val step = COMMENT_DEPTH.entries.firstOrNull { source.startsWith(it.key, index) }
            when {
                index >= source.length -> {
                    throw SourceSyntaxException("A comment is not closed", startLine)
                }
                step == null -> {
                    skipCharacter()
                }
                else -> {
                    depth += step.value
                    index += step.key.length
                }
            }
        } while (depth > 0)

        val text = source.substring(start, index)
        if (text.startsWith("/**") && text != "/**/") {
            doc = text
        }

        return null
    }

    /** Moves past one character of a comment or raw string, counting the line it ends. */
    private fun skipCharacter() {
        if (source[index] == '\n') {
            line++
        }

        index++
    }

    /** A `$` outside a string: the prefix of a string with multi-dollar interpolation, or the symbol `$`. */
    private fun dollars(): Token {
        val run = run('$', index)
        return if (source.getOrNull(index + run) == '"') string(dollars = run) else symbol()
    }

    /**
     * A string literal at [index], after the [dollars] that prefix it. With a prefix of n dollars, a template takes
     * n of them, so a run of fewer is text (multi-dollar interpolation); without one, a template takes one.
     */
    private fun string(dollars: Int): Token {
        val start = index
        val startLine = line
        index += dollars
        val raw = source.startsWith(TRIPLE_QUOTE, index)
        index += if (raw) TRIPLE_QUOTE.length else 1
        val parts = Parts()
        while (!closesString(raw, parts, startLine)) {
            when (val c = source[index]) {
                '\n' if !raw -> {
                    throw SourceSyntaxException(STRING_NOT_CLOSED, startLine)
                }
                '\\' if !raw -> {
                    parts.text.append(escape())
                }
                '$' -> {
                    template(parts, maxOf(dollars, 1))
                }
                else -> {
                    parts.text.append(c)
                    skipCharacter()
                }
            }
        }

        return Token(TokenType.STRING, source.substring(start, index), startLine, parts = parts.done())
    }

    /**
     * Whether the string ends at [index], and if so moves past its closing quotes. A raw string ends at the last
     * three of a run of quotes: the quotes before them are its text.
     */
    private fun closesString(
        raw: Boolean,
        parts: Parts,
        startLine: Int,
    ): Boolean {
        val c = source.getOrNull(index) ?: throw SourceSyntaxException(STRING_NOT_CLOSED, startLine)
        return when {
            c != '"' -> {
                false
            }
            !raw -> {
                index++
                true
            }
            else -> {
                val run = run('"', index)
                if (run >= TRIPLE_QUOTE.length) {
                    parts.text.append("\"".repeat(run - TRIPLE_QUOTE.length))
                    index += run
                }

                run >= TRIPLE_QUOTE.length
            }
        }
    }

    /** The text and templates of a string being read. */
    private class Parts {
        val text = StringBuilder()
        private val parts = mutableListOf<StringPart>()

        fun add(template: StringPart.Template) {
            flush()
            parts += template
        }

        fun done(): List<StringPart> {
            flush()
            return parts
        }

        private fun flush() {
            if (text.isNotEmpty()) {
                parts += StringPart.Text(text.toString())
                text.clear()
            }
        }
    }

    /**
     * A run of `$` at [index] in a string whose templates take [dollars] of them: text, or the start of a template,
     * `$name` or `${…}`.
     */
    private fun template(
        parts: Parts,
        dollars: Int,
    ) {
        val run = run('$', index)
        // At the end of the source, a space: what follows the dollars is then no template.
        val after = if (index + run < source.length) source[index + run] else ' '
        val opens = after == '{' || startsName(after, index + run)
        val text = if (opens && run >= dollars) run - dollars else run
        parts.text.append("$".repeat(text))
        index += run
        if (text == run) {
            return
        }

        when (after) {
            '{' -> {
                index++
                parts.add(StringPart.Template(tokens(template = true)))
            }
            '`' -> {
                parts.add(StringPart.Template(listOf(quotedName())))
            }
            else -> {
                parts.add(StringPart.Template(listOf(name())))
            }
        }
    }

    /** Whether a name starts at [at], whose character is [c]: a name in backticks only when it is closed. */
    private fun startsName(
        c: Char,
        at: Int,
    ): Boolean = isNameStart(c) || closingBacktick(at) != null

    /** Where the name in backticks at [from] closes, or null when there is none or it is not closed on its line. */
    private fun closingBacktick(from: Int): Int? {
        if (source.getOrNull(from) != '`') {
            return null
        }

        val end = source.indexOf('`', from + 1)
        val newline = source.indexOf('\n', from + 1)
        return end.takeIf { it >= 0 && newline !in 0..<it }
    }

    /** The escape at [index], a backslash and what it stands for, as the character it reads as. */
    private fun escape(): Char {
        val c = source.getOrNull(index + 1)
        val simple = ESCAPES[c]
        if (simple != null) {
            index += 2
            return simple
        }

        val hex = source.substring(minOf(index + 2, source.length), minOf(index + UNICODE_ESCAPE, source.length))
        val unicode = c == 'u' && hex.length == UNICODE_DIGITS
        val code = hex.toIntOrNull(HEX).takeIf { unicode }
        // A sign reads as a number, but is no hex digit.
        val signed = hex.any { it in "+-" }
        if (code == null || signed) {
            throw SourceSyntaxException("'\\${c ?: ""}' is not a valid escape", line)
        }

        index += UNICODE_ESCAPE
        return code.toChar()
    }

    private fun character(): Token {
        val start = index
        index++
        val c = source.getOrNull(index)
        val value =
            when (c) {
                null, '\n', '\'' -> {
                    throw SourceSyntaxException(CHARACTER_NOT_CLOSED, line)
                }
                '\\' -> {
                    escape().toString()
                }
                // One UTF-16 character, as Kotlin's Char: half of an emoji leaves the literal unclosed.
                else -> {
                    index++
                    c.toString()
                }
            }

        if (source.getOrNull(index) != '\'') {
            throw SourceSyntaxException(CHARACTER_NOT_CLOSED, line)
        }

        index++
        return Token(TokenType.CHARACTER, source.substring(start, index), line, parts = listOf(StringPart.Text(value)))
    }

    private fun quotedName(): Token {
        val end = closingBacktick(index) ?: throw SourceSyntaxException("A name in backticks is not closed", line)

        val token = Token(TokenType.IDENTIFIER, source.substring(index + 1, end), line, quoted = true)
        index = end + 1
        return token
    }

    /** A number literal, as written: `80`, `1_000L`, `0xFF`, `1.5e-3`, `2f`. */
    private fun number(): Token {
        val start = index
        val prefixed = PREFIXES.any { source.startsWith(it, index, ignoreCase = true) }
        index += if (prefixed) 2 else 1
        while (index < source.length && isNumberPart(prefixed, source.substring(start, index))) {
            index++
        }

        return Token(TokenType.NUMBER, source.substring(start, index), line)
    }

    /**
     * Whether the character at [index] goes on the number [read] so far; one with a radix [prefixed] has no `.` and
     * no exponent.
     */
    private fun isNumberPart(
        prefixed: Boolean,
        read: String,
    ): Boolean {
        val c = source[index]
        return when {
            isNamePart(c) -> true
            prefixed -> false
            c == '.' -> source.getOrNull(index + 1)?.isDigit() == true && '.' !in read
            else -> c in "+-" && read.last() in "eE"
        }
    }

    private fun name(): Token {
        val start = index
        while (index < source.length && isNamePart(source[index])) {
            index++
        }

        return Token(TokenType.IDENTIFIER, source.substring(start, index), line)
    }

    /** The longest symbol at [index]: an operator such as `->` or `?.`, or one character. */
    private fun symbol(): Token {
        val symbol = SYMBOLS.firstOrNull { source.startsWith(it, index) } ?: codePoint(source, index)
        index += symbol.length
        return Token(TokenType.SYMBOL, symbol, line)
    }

    /** The number of [c] in a row from [from]. */
    private fun run(
        c: Char,
        from: Int,
    ): Int {
        var end = from
        while (source.getOrNull(end) == c) {
            end++
        }

        return end - from
    }

    private fun isNameStart(c: Char): Boolean = c.isLetter() || c == '_'

    private fun isNamePart(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    private companion object {
        const val TRIPLE_QUOTE = "\"\"\""
        const val BYTE_ORDER_MARK = "\uFEFF"
        const val STRING_NOT_CLOSED = "A string literal is not closed"
        const val CHARACTER_NOT_CLOSED = "A character literal is not closed"
        const val HEX = 16
        const val UNICODE_DIGITS = 4

        /** The length of a unicode escape: a backslash, `u` and four hexadecimal digits. */
        const val UNICODE_ESCAPE = 6

        private val ESCAPES =
            mapOf(
                't' to '\t',
                'b' to '\b',
                'n' to '\n',
                'r' to '\r',
                '\'' to '\'',
                '"' to '"',
                '\\' to '\\',
                '$' to '$',
            )

        val BRACES = mapOf("{" to 1, "}" to -1)
        val COMMENT_DEPTH = mapOf("/*" to 1, "*/" to -1)
        val PREFIXES = listOf("0x", "0b")

        /** The symbols of more than one character, the longest first. */
        private val SYMBOLS =
            listOf(
                "===",
                "!==",
                "..<",
                "->",
                "::",
                "?.",
                "?:",
                "..",
                "==",
                "!=",
                "<=",
                ">=",
                "&&",
                "||",
                "++",
                "--",
                "+=",
                "-=",
                "*=",
                "/=",
                "%=",
                "!!",
            )
    }
}
