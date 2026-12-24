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
 * Splits Kotlin source into tokens by the lexical grammar of Kotlin.
 *
 * **Line breaks.** A line break is a token, because it can end a declaration.
 *
 * **Comments.** Ordinary comments and a shebang line at the start are dropped. Documentation comments are kept in
 * [Lexed.docs].
 *
 * **Literals.** A string or character literal holds its content with the escapes translated. The expression in a string
 * template is split into tokens as well.
 */
internal class KotlinLexer(
    text: String,
) {
    /**
     * The source with `\n` as its only line break, which is how the Kotlin compiler reads it.
     *
     * The byte order mark that some Windows editors write at the start is removed.
     */
    private val source = text.removePrefix(BYTE_ORDER_MARK).replace("\r\n", "\n").replace('\r', '\n')
    private var index = 0
    private var line = 1
    private val docs = mutableMapOf<Int, String>()

    /** The last documentation comment that no token has received yet, or null without one. */
    private var doc: String? = null

    /**
     * Returns the tokens and documentation comments of the source.
     *
     * @throws SourceSyntaxException when the source is not valid Kotlin, for example because a string is not closed
     */
    fun lex(): Lexed {
        if (source.startsWith("#!")) {
            skipLineComment()
        }

        return Lexed(fileTokens(), docs)
    }

    /**
     * Reads all tokens up to the end of the source.
     *
     * Each documentation comment is stored in [docs] under the index of the next token that is not a line break.
     */
    private fun fileTokens(): List<Token> {
        val tokens = mutableListOf<Token>()
        while (index < source.length) {
            val token = next() ?: continue
            if (token.type != TokenType.NEWLINE) {
                doc?.let { docs[tokens.size] = it }
                doc = null
            }

            tokens += token
        }

        return tokens
    }

    /** Reads the tokens of a string template, `${…}`, after its `{`, and moves past the `}` that closes it. */
    private fun templateTokens(): List<Token> {
        val start = line
        val tokens = mutableListOf<Token>()
        var depth = 0
        while (index < source.length) {
            if (source[index] == '}' && depth == 0) {
                index++
                return tokens
            }

            val token = next() ?: continue
            depth += BRACES[token.text.takeIf { token.type == TokenType.SYMBOL }] ?: 0
            tokens += token
        }

        throw SourceSyntaxException(STRING_NOT_CLOSED, start)
    }

    /** Reads what is at [index] and returns its token. Returns null for white space and comments, which are skipped. */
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
            isNumberStart(c) -> number()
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

    /**
     * Skips a block comment, together with any block comments nested in it.
     *
     * A documentation comment is kept for the next token. The empty comment `/**/` is not a documentation comment.
     */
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

    /** Moves past one character of a comment or string, and counts the line when the character is a line break. */
    private fun skipCharacter() {
        if (source[index] == '\n') {
            line++
        }

        index++
    }

    /** Reads a `$` outside a string. It is part of the prefix of a multi-dollar string, or else a symbol by itself. */
    private fun dollars(): Token {
        val run = run('$', index)
        return if (source.getOrNull(index + run) == '"') string(dollars = run) else symbol()
    }

    /**
     * Reads the plain or raw string literal at [index], which starts with a prefix of [dollars] `$` signs.
     *
     * The prefix sets how many `$` signs start a template in the string. Fewer signs than that are plain text. Without
     * a prefix, one `$` starts a template.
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
     * Checks whether the string ends at [index], and moves past the closing quotes if so.
     *
     * A raw string can end in more than three quotes. The last three then close the string and the quotes before them
     * are text.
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

    /** Collects the texts and templates of the string that is being read. */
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
     * Reads the `$` signs at [index] in a string where [dollars] signs start a template.
     *
     * The signs start a template when there are enough of them and a name or `{` follows. The template is then `$name`
     * or `${…}`, and any extra signs before it are text. In all other cases, all signs are text.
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
                parts.add(StringPart.Template(templateTokens()))
            }
            '`' -> {
                parts.add(StringPart.Template(listOf(quotedName())))
            }
            else -> {
                parts.add(StringPart.Template(listOf(name())))
            }
        }
    }

    /**
     * Checks whether a name starts at [at], where the character is [c]. A backtick only starts a name when it is
     * closed.
     */
    private fun startsName(
        c: Char,
        at: Int,
    ): Boolean = isNameStart(c) || closingBacktick(at) != null

    /**
     * Returns the index of the backtick that closes the name in backticks at [from].
     *
     * Returns null when there is no backtick at [from], or when no other backtick follows on the same line.
     */
    private fun closingBacktick(from: Int): Int? {
        if (source.getOrNull(from) != '`') {
            return null
        }

        val end = source.indexOf('`', from + 1)
        val newline = source.indexOf('\n', from + 1)
        return end.takeIf { it >= 0 && newline !in 0..<it }
    }

    /**
     * Reads the escape at [index] and returns the character that it stands for.
     *
     * A valid escape is a simple one, such as `\n` or `\$`, or a unicode escape `\uXXXX`.
     *
     * @throws SourceSyntaxException when the escape is not valid
     */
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
        if (end == index + 1) {
            throw SourceSyntaxException("A name in backticks is empty", line)
        }

        val token = Token(TokenType.IDENTIFIER, source.substring(index + 1, end), line, quoted = true)
        index = end + 1
        return token
    }

    /** Checks whether a number starts at [index] with the character [c], a digit or a `.` before a digit. */
    private fun isNumberStart(c: Char): Boolean {
        val first = if (c == '.') source.getOrNull(index + 1) else c
        return first?.isDigit() == true
    }

    /** Reads a number literal and keeps it as written, such as `80`, `1_000L`, `0xFF`, `0b101`, `1.5e-3` or `.5f`. */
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
     * Checks whether the character at [index] continues the number [read] so far.
     *
     * - A letter, a digit or `_` always does.
     * - The first `.` does when a digit follows, but not in a [prefixed] number such as `0xFF`.
     * - A sign does right after an `e`, but not in a [prefixed] number.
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

    /**
     * Reads the longest symbol at [index], such as `->` or `?.`. A character that starts no known symbol is a symbol by
     * itself.
     */
    private fun symbol(): Token {
        val symbol = SYMBOLS.firstOrNull { source.startsWith(it, index) } ?: codePoint(source, index)
        val attached = symbol == "@" && endsName(index - 1)
        index += symbol.length
        return Token(TokenType.SYMBOL, symbol, line, attached = attached)
    }

    /** Checks whether the character at [at] can be the last one of a name, which may be in backticks. */
    private fun endsName(at: Int): Boolean = source.getOrNull(at)?.let { it == '`' || isNamePart(it) } ?: false

    /** Returns the number of times that [c] occurs in a row from index [from]. */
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

        /** The length of a unicode escape, which is a backslash, a `u` and four hexadecimal digits. */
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

        /** The symbols of more than one character, with the longest first. */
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
