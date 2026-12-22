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
 * **Preparation.** Like the compiler, the lexer first translates unicode escapes. It reads `\r`, `\n` and `\r\n` as
 * line breaks, but a line break does not become a token.
 *
 * **Comments.** Ordinary comments are dropped. Documentation comments are kept in [Lexed.docs].
 *
 * **Literals.** A string, text block or character literal holds its value with the escapes translated. A text block
 * also loses its incidental white space.
 *
 * **Angle brackets.** Every `>` is a separate token, so that `List<List<String>>` closes two lists. A right shift is
 * therefore not one symbol, but the exporter does not read constants with a right shift.
 *
 * @throws SourceSyntaxException when the source holds an invalid unicode escape
 */
internal class JavaLexer(
    text: String,
) {
    /**
     * The source as the lexer reads it, after three preparations:
     *
     * - Unicode escapes are translated (JLS 3.3).
     * - A Control-Z at the end is removed (JLS 3.5).
     * - Every line break is `\n` (JLS 3.4).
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

    /** The line number of the last `///` line read, or 0 before the first one. */
    private var markdownLine = 0

    /**
     * Returns the tokens and documentation comments of the source.
     *
     * @throws SourceSyntaxException when the source is not valid Java, for example because a string is not closed
     */
    fun lex(): Lexed {
        while (index < source.length) {
            next()?.let { tokens += it }
        }

        return Lexed(tokens, docs)
    }

    /** Reads what is at [index] and returns its token. Returns null for white space and comments, which are skipped. */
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

    /**
     * Skips a line comment. A line that starts with `///` is a Markdown documentation comment and is kept for the next
     * token.
     */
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
     * Keeps a line of a Markdown documentation comment for the next token (JEP 467).
     *
     * The line is added to the comment on the line right before it, if that is a Markdown comment for the same token.
     * Otherwise the line starts a new comment, which replaces any earlier comment for that token.
     */
    private fun markdown(text: String) {
        val before = docs[tokens.size]?.takeIf { markdownLine == line - 1 && it.startsWith(MARKDOWN) }
        docs[tokens.size] = if (before == null) text else "$before\n$text"
        markdownLine = line
    }

    /**
     * Skips a block comment, which cannot contain another block comment in Java.
     *
     * A documentation comment is kept for the next token and replaces any earlier comment for that token. The empty
     * comment `/**/` is not a documentation comment.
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
     * Reads a text block, `"""…"""`, as the compiler does (JLS 3.10.6).
     *
     * The content starts on the line after the opening quotes. The incidental white space is removed before the escapes
     * are translated. The token gets the line of the opening quotes.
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
     * Reads the escape at [index] and returns it as written. The caller translates it later with [translateEscapes].
     *
     * These escapes are valid (JLS 3.10.7):
     *
     * - A backslash and one of `btnfrs"'\`.
     * - A backslash and an octal number.
     * - A backslash at the end of a line, which joins two lines. This is only valid in a [textBlock].
     *
     * @throws SourceSyntaxException when the escape is not valid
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

    /**
     * Moves past the digits that follow the [first] digit of an octal escape.
     *
     * At most two digits follow when [first] is `0` to `3`, and at most one otherwise.
     */
    private fun octalDigits(first: Char) {
        val most = if (first <= MAX_THREE_DIGIT_START) 2 else 1
        var read = 0
        while (read < most && source.getOrNull(index) in OCTAL) {
            index++
            read++
        }
    }

    /** Reads a character literal, `'…'`, which holds one character or one escape. */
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

    /** Checks whether a number starts at [index], with a digit or with a `.` before a digit. */
    private fun isNumberStart(): Boolean {
        val c = source[index]
        val fraction = c == '.' && source.getOrNull(index + 1) in DIGITS
        return c in DIGITS || fraction
    }

    /** Reads a number literal and keeps it as written, such as `1_000L`, `0x1F`, `017`, `1.5e-3`, `.5` or `0x1.8p1`. */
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
     * Checks whether the character at [index] continues the number [read] so far.
     *
     * - A digit, a letter or `_` always does.
     * - A `.` does when it is the first one and no exponent has started.
     * - A sign does right after the exponent letter, which is `p` in a [hex] number and `e` in any other.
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

    /**
     * Reads the longest symbol at [index], such as `...` or `->`. A character that starts no known symbol is a symbol
     * by itself.
     */
    private fun symbol(): Token {
        val symbol = SYMBOLS.firstOrNull { source.startsWith(it, index) } ?: codePoint(source, index)
        index += symbol.length
        return Token(TokenType.SYMBOL, symbol, line)
    }

    private companion object {
        const val TEXT_BLOCK = "\"\"\""

        /** The start of each line of a Markdown documentation comment. */
        const val MARKDOWN = "///"

        /** The ASCII SUB character, which old DOS and Windows programs write at the end of a text file. */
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
         * The symbols of more than one character, with the longest first.
         *
         * No symbol starts with `>`, so that type arguments always close one `>` at a time.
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
