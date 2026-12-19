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

package dev.buijs.rialto.core.sources.sql

/** SQL that cannot be read, such as a text that does not end. */
internal class SqlUnreadable(
    message: String,
) : IllegalArgumentException(message)

/** Cuts SQL of one [dialect] into statements, and those into the parts [SqlSchema] reads. */
internal class SqlLexer(
    private val dialect: SqlDialect,
) {
    /**
     * Splits [sql] into statements on each `;` outside parentheses, comments, texts, quoted names and bodies.
     *
     * Comments are replaced by a space, and the data after a statement that reads it from the script (such as
     * `COPY ... FROM stdin`) is skipped. The statements are trimmed; blank ones are left out.
     *
     * @throws UnreadableSql when one of those spans, or a parenthesis, does not end: what follows it cannot be told
     *   apart from what is in it
     */
    fun statements(sql: String): List<String> {
        val statements = mutableListOf<String>()
        val current = StringBuilder()
        val open = ArrayDeque<Int>()
        var index = 0
        while (index < sql.length) {
            val span = spanAt(sql, index)
            when {
                span != null -> {
                    current.append(if (span.comment) " " else sql.substring(index, span.end))
                    index = span.end
                }
                sql[index] == ';' && open.isEmpty() -> {
                    statements += current.toString()
                    current.clear()
                    index = dataEnd(statements.last(), sql, index + 1)
                }
                else -> {
                    open.parenthesis(sql, index)
                    current.append(sql[index++])
                }
            }
        }

        open.firstOrNull()?.let { throw unended("parenthesis", sql, it) }
        statements += current.toString()
        return statements.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * Returns the tokens of [text], a part of a statement.
     *
     * A token is a word (which may contain texts and quoted names), a comma, or a parenthesized group as a whole,
     * including its parentheses. Whitespace separates tokens and is not one.
     */
    fun tokens(text: String): List<String> {
        val tokens = mutableListOf<String>()
        var index = 0
        while (index < text.length) {
            val char = text[index]
            val end =
                when {
                    char.isWhitespace() || char == ',' -> index + 1
                    char == '(' -> groupEnd(text, index)
                    else -> wordEnd(text, index)
                }

            tokens += text.substring(index, end)
            index = end
        }

        return tokens.filter { it.isNotBlank() }
    }

    /** Splits [text], a part of a statement, on commas outside parentheses and spans; blank parts are left out. */
    fun split(text: String): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        var index = 0
        while (index < text.length) {
            if (text[index] == ',') {
                parts += text.substring(start, index)
                start = index + 1
            }

            index = if (text[index] == '(') groupEnd(text, index) else next(text, index)
        }

        parts += text.substring(start)
        return parts.filter { it.isNotBlank() }
    }

    /**
     * Returns the name of the table or column that [text] writes, in lower case, without schema and quotes.
     *
     * A quoted name is lower-cased as well, so `"Order"` and `order` are the same name.
     */
    fun identifier(text: String): String {
        var start = 0
        var index = 0
        while (index < text.length) {
            if (text[index] == '.') {
                start = index + 1
            }

            index = next(text, index)
        }

        val quote = dialect.nameQuote
        val name = text.substring(start).trim()
        val unquoted = name.removeSurrounding(quote)
        return (if (unquoted == name) name else unquoted.replace(quote + quote, quote)).lowercase()
    }

    /**
     * Returns where the data of [statement], starting at [start], ends: [start] itself for a statement without data,
     * and the end of [sql] when the data has no end line.
     */
    private fun dataEnd(
        statement: String,
        sql: String,
        start: Int,
    ): Int {
        if (!dialect.readsData.matchesAt(statement, 0)) {
            return start
        }

        val end = dialect.dataEnd.find(sql, start) ?: return sql.length
        return end.range.last + 1
    }

    /** Tracks the parenthesis at [index] of [sql], if any: an opening one is pushed, a closing one pops. */
    private fun ArrayDeque<Int>.parenthesis(
        sql: String,
        index: Int,
    ) {
        when (sql[index]) {
            '(' -> addLast(index)
            ')' -> removeLastOrNull()
        }
    }

    /** Returns the end of the parenthesized group that opens at [start]; [statements] already checked that it ends. */
    private fun groupEnd(
        text: String,
        start: Int,
    ): Int {
        var depth = 0
        var index = start
        do {
            when (text[index]) {
                '(' -> depth++
                ')' -> depth--
            }

            index = next(text, index)
        } while (depth > 0)

        return index
    }

    private fun wordEnd(
        text: String,
        start: Int,
    ): Int {
        var index = start
        while (index < text.length && !endsWord(text[index])) {
            index = next(text, index)
        }

        return index
    }

    private fun endsWord(char: Char): Boolean = char.isWhitespace() || char in "(,"

    /** Returns the place after what is at [index]: after a whole span, or else after one character. */
    private fun next(
        text: String,
        index: Int,
    ): Int = spanAt(text, index)?.end ?: (index + 1)

    /** A span that was found, up to its [end]. */
    private class Found(
        val end: Int,
        val comment: Boolean,
    )

    /**
     * Returns the span that opens at [index] of [sql], or null when none does.
     *
     * @throws UnreadableSql when the span does not end
     */
    private fun spanAt(
        sql: String,
        index: Int,
    ): Found? {
        if (sql[index] !in dialect.opening) {
            return null
        }

        return dialect.spans.firstNotNullOfOrNull { span ->
            span.opens.matchAt(sql, index)?.let { opened ->
                Found(span.end(sql, opened) ?: throw unended(span.what, sql, index), span.comment)
            }
        }
    }

    private fun unended(
        what: String,
        sql: String,
        index: Int,
    ): SqlUnreadable {
        val line = sql.substring(0, index).count { it == '\n' } + 1
        return SqlUnreadable("The $what that opens at line $line does not end")
    }
}
