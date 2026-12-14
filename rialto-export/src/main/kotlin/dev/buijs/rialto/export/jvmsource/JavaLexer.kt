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
 * Splits Java source into tokens by the lexical grammar of Java (JLS 3).
 *
 * Like the compiler, it translates unicode escapes first and counts `\r`, `\n` and `\r\n` as line breaks; no
 * line break becomes a token. Comments are dropped, and documentation comments are kept apart in [Lexed.docs]. A
 * string, text block or character literal holds its value with its escapes translated; a text block also without its
 * incidental white space. Every `>` is a token of its own, so `List<List<String>>` closes twice; the exporter reads no
 * constant with a right shift. Invalid Java, such as a string that is never closed, throws a [SourceSyntaxException].
 */
internal class JavaLexer(
    text: String,
) {
    /**
     * The source with its unicode escapes translated (JLS 3.3), without a Control-Z at its end (JLS 3.5), and with `\n`
     * as its only line break (JLS 3.4).
     */
    private val source =
        UnicodeEscapes(text)
            .read()
            .removeSuffix(CONTROL_Z)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
    private var index = 0
    private var line = 1
    private val tokens = mutableListOf<Token>()
    private val docs = mutableMapOf<Int, String>()

    /** The line number of the last Markdown documentation comment line (`///`) read so far. */
    private var markdownLine = 0

    fun lex(): Lexed {
        while (index < source.length) {
            next()?.let { tokens += it }
        }

        return Lexed(tokens, docs)
    }

    /** Reads the token at [index]; null for white space and comments, which it moves past. */
    private fun next(): Token? {
        val c = source[index]
        return when {
            c == '\n' -> newline()
            c.isWhitespace() -> skip()
            source.startsWith("//", index) -> skipLineComment()
            source.startsWith("/*", index) -> blockComment()
            source.startsWith(TEXT_BLOCK, index) -> textBlock()
            c == '"' -> string()
            c == '\'' -> character()
            isNumberStart() -> number()
            Character.isJavaIdentifierStart(source.codePointAt(index)) -> name()
            else -> symbol()
        }
    }

    private fun newline(): Token? {
        line++
        index++
        return null
    }

    private fun skip(): Token? {
        index++
        return null
    }

    /** Skips a line comment; a Markdown documentation comment line, `///`, is kept for the next token. */
    private fun skipLineComment(): Token? {
        val start = index
        while (index < source.length && source[index] != '\n') {
            index++
        }

        val text = source.substring(start, index)
        if (text.startsWith(MARKDOWN)) {
            markdown(text)
        }

        return null
    }

    /**
     * Keeps a line of a Markdown documentation comment (JEP 467) for the next token.
     *
     * When the line right before it was also `///` and still awaits that token, the line joins that comment. Otherwise
     * it starts a new comment that replaces any comment already kept for the token, so the last comment wins.
     */
    private fun markdown(text: String) {
        val before = docs[tokens.size]?.takeIf { markdownLine == line - 1 && it.startsWith(MARKDOWN) }
        docs[tokens.size] = if (before == null) text else "$before\n$text"
        markdownLine = line
    }

    /**
     * Skips a block comment, which does not nest; a documentation comment (not the empty `/**/`) is kept for the next
     * token, replacing any comment kept before it.
     */
    private fun blockComment(): Token? {
        val end = source.indexOf("*/", index + 2)
        if (end < 0) {
            throw SourceSyntaxException("A comment is not closed", line)
        }

        val text = source.substring(index, end + 2)
        line += text.count { it == '\n' }
        index = end + 2
        if (text.startsWith("/**") && text != "/**/") {
            docs[tokens.size] = text
        }

        return null
    }

    /** Reads a string literal, `"…"`, with its escapes translated. */
    private fun string(): Token {
        val start = index
        index++
        val content = StringBuilder()
        while (source.getOrNull(index) != '"') {
            when (source.getOrNull(index)) {
                null, '\n' -> throw SourceSyntaxException(STRING_NOT_CLOSED, line)
                '\\' -> content.append(escape(textBlock = false))
                else -> content.append(source[index++])
            }
        }

        index++
        return literal(TokenType.STRING, start, line, translateEscapes(content.toString()))
    }

    /**
     * Reads a text block, `"""…"""` (JLS 3.10.6), as the compiler does.
     *
     * Its content starts on the line after the opening quotes. The incidental white space is stripped first, and the
     * escapes are translated after that. The token's line is that of the opening quotes.
     */
    private fun textBlock(): Token {
        val start = index
        val startLine = line
        index += TEXT_BLOCK.length
        while (source.getOrNull(index)?.let { it in INLINE_SPACE } == true) {
            index++
        }

        if (source.getOrNull(index) != '\n') {
            throw SourceSyntaxException("A text block starts on the line after its opening quotes", startLine)
        }

        val content = StringBuilder()
        newline()
        while (!source.startsWith(TEXT_BLOCK, index)) {
            when (source.getOrNull(index)) {
                null -> throw SourceSyntaxException("A text block is not closed", startLine)
                '\\' -> content.append(escape(textBlock = true))
                '\n' -> content.append('\n').also { newline() }
                else -> content.append(source[index++])
            }
        }

        index += TEXT_BLOCK.length
        return literal(TokenType.STRING, start, startLine, translateEscapes(stripIndent(content.toString())))
    }

    /**
     * Returns the escape at [index] as written, for [translateEscapes] to translate later.
     *
     * A valid escape is a backslash and one of `btnfrs"'\`, an octal escape (JLS 3.10.7), or, only in a [textBlock], a
     * line break, which joins two lines. Any other throws a [SourceSyntaxException].
     */
    private fun escape(textBlock: Boolean): String {
        val start = index
        val c = source.getOrNull(index + 1) ?: throw SourceSyntaxException("'\\' is not a valid escape", line)
        val valid =
            when (c) {
                '\n' -> textBlock
                in OCTAL -> true
                else -> c in SIMPLE_ESCAPES
            }

        if (!valid) {
            // A line break after the backslash shows as nothing.
            throw SourceSyntaxException("'\\${c.toString().trim()}' is not a valid escape", line)
        }

        index += 2
        when (c) {
            '\n' -> line++
            in OCTAL -> octalDigits(c)
        }

        return source.substring(start, index)
    }

    /** Moves past the digits of an octal escape after its [first]: at most two more after `0` to `3`, else one. */
    private fun octalDigits(first: Char) {
        val most = if (first <= MAX_THREE_DIGIT_START) 2 else 1
        var read = 0
        while (read < most && source.getOrNull(index) in OCTAL) {
            index++
            read++
        }
    }

    /** Reads a character literal, `'…'`: one character or one escape. */
    private fun character(): Token {
        val start = index
        index++
        val content =
            when (source.getOrNull(index)) {
                null, '\n', '\'' -> throw SourceSyntaxException(CHARACTER_NOT_CLOSED, line)
                '\\' -> escape(textBlock = false)
                else -> source[index++].toString()
            }

        if (source.getOrNull(index) != '\'') {
            throw SourceSyntaxException(CHARACTER_NOT_CLOSED, line)
        }

        index++
        return literal(TokenType.CHARACTER, start, line, translateEscapes(content))
    }

    /** Creates the token of a string, text block or character literal from [start] to [index], with its [value]. */
    private fun literal(
        type: TokenType,
        start: Int,
        line: Int,
        value: String,
    ): Token = Token(type, source.substring(start, index), line, parts = listOf(StringPart.Text(value)))

    /** Whether a number starts at [index]: a digit, or a `.` before one. */
    private fun isNumberStart(): Boolean {
        val c = source[index]
        val fraction = c == '.' && source.getOrNull(index + 1) in DIGITS
        return c in DIGITS || fraction
    }

    /** Reads a number literal as written: `80`, `1_000L`, `0x1F`, `017`, `0b101`, `1.5e-3`, `.5`, `2f`, `0x1.8p1`. */
    private fun number(): Token {
        val start = index
        val hex = source.startsWith("0x", index, ignoreCase = true)
        index += if (hex) 2 else 1
        while (index < source.length && isNumberPart(hex, source.substring(start, index))) {
            index++
        }

        return Token(TokenType.NUMBER, source.substring(start, index), line)
    }

    /**
     * Whether the character at [index] continues the number [read] so far.
     *
     * It does when it is a digit, letter or `_`; the number's only `.`, before any exponent; or a sign right after the
     * exponent letter, `e`, or `p` for a [hex] number.
     */
    private fun isNumberPart(
        hex: Boolean,
        read: String,
    ): Boolean {
        val c = source[index]
        val exponent = if (hex) HEX_EXPONENT else DECIMAL_EXPONENT
        return when (c) {
            '.' -> '.' !in read && read.none { it in exponent }
            '+', '-' -> read.last() in exponent
            else -> c.isLetterOrDigit() || c == '_'
        }
    }

    private fun name(): Token {
        val start = index
        do {
            index += Character.charCount(source.codePointAt(index))
        } while (index < source.length && Character.isJavaIdentifierPart(source.codePointAt(index)))

        return Token(TokenType.IDENTIFIER, source.substring(start, index), line)
    }

    /** Reads the longest symbol at [index]: an operator such as `...` or `->`, or else one code point. */
    private fun symbol(): Token {
        val symbol = SYMBOLS.firstOrNull { source.startsWith(it, index) } ?: codePoint(source, index)
        index += symbol.length
        return Token(TokenType.SYMBOL, symbol, line)
    }

    private companion object {
        const val TEXT_BLOCK = "\"\"\""

        /** The prefix of each line of a Markdown documentation comment. */
        const val MARKDOWN = "///"

        /** The ASCII SUB character, which an old DOS and Windows convention writes at the end of a text file. */
        const val CONTROL_Z = "\u001A"
        const val STRING_NOT_CLOSED = "A string literal is not closed"
        const val CHARACTER_NOT_CLOSED = "A character literal is not closed"
        const val INLINE_SPACE = " \t\u000C"
        const val SIMPLE_ESCAPES = "btnfrs\"'\\"
        const val DECIMAL_EXPONENT = "eE"
        const val HEX_EXPONENT = "pP"
        const val MAX_THREE_DIGIT_START = '3'

        val OCTAL = '0'..'7'
        val DIGITS = '0'..'9'

        /**
         * The multi-character symbols the lexer recognizes, the longest first. None starts with `>`, so that type
         * arguments always close one `>` at a time.
         */
        private val SYMBOLS =
            listOf(
                "<<=",
                "...",
                "->",
                "::",
                "++",
                "--",
                "&&",
                "||",
                "==",
                "!=",
                "<=",
                "<<",
                "+=",
                "-=",
                "*=",
                "/=",
                "%=",
                "&=",
                "|=",
                "^=",
            )
    }
}
