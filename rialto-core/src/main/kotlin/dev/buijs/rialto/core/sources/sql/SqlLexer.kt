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

/** Cuts SQL of one [dialect] into statements, and cuts those into the parts that [SqlSchema] reads. */
internal class SqlLexer(
    private val dialect: SqlDialect,
) {
    /**
     * Splits [sql] into trimmed statements, without the blank ones.
     *
     * **Separator.** A `;` ends a statement, except inside parentheses, brackets, comments, texts, quoted names and
     * bodies.
     *
     * **Comments.** Each comment is replaced by a space.
     *
     * **Data.** Some statements read data from the script itself, such as `COPY ... FROM stdin`. That data is skipped.
     *
     * @throws SqlUnreadable when a parenthesis, bracket, comment, text, quoted name or body does not end, because it is
     *   then unclear what comes after it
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
                    open.group(sql, index)
                    current.append(sql[index++])
                }
            }
        }

        open.firstOrNull()?.let { throw unendedGroup(sql, it) }
        statements += current.toString()
        return statements.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * Returns the tokens of [text], a part of a statement.
     *
     * Whitespace separates tokens and is left out. There are three kinds of token:
     * - a comma
     * - a parenthesized group as a whole, including its parentheses
     * - a word, which may contain texts, quoted names and brackets, as `ARRAY['a', 'b']` does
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

    /** Splits [text], a part of a statement, on commas outside groups and spans. Blank parts are left out. */
    fun split(text: String): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        var index = 0
        while (index < text.length) {
            if (text[index] == ',') {
                parts += text.substring(start, index)
                start = index + 1
            }

            index = nextWhole(text, index)
        }

        parts += text.substring(start)
        return parts.filter { it.isNotBlank() }
    }

    /**
     * Returns the table or column name in [text], in lower case and without schema or quotes.
     *
     * A quoted name also becomes lower case, so `"Order"` and `order` are the same name.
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
     * Returns the position after the data of [statement], or [start] when it has no data.
     *
     * When the data has no end line, it runs to the end of [sql].
     *
     * @param start the position right after the `;` of [statement]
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

    /** Returns whether [text] is exactly one column name, with or without quotes. */
    fun isName(text: String): Boolean = dialect.name.matches(text)

    /**
     * Adds an opening parenthesis or bracket at [index] of [sql], and removes the last one when it closes.
     *
     * Any other character changes nothing, and neither does a closing character when no group is open.
     *
     * @throws SqlUnreadable when the closing character does not match the last opening one, which then does not end
     */
    private fun ArrayDeque<Int>.group(
        sql: String,
        index: Int,
    ) {
        when (val char = sql[index]) {
            in GROUPS.keys -> {
                addLast(index)
            }
            in GROUPS.values -> {
                val start = removeLastOrNull()
                if (start != null && GROUPS.getValue(sql[start]) != char) {
                    throw unendedGroup(sql, start)
                }
            }
        }
    }

    /**
     * Returns the position after the group that opens at [start].
     *
     * The group always ends, because [statements] already checked that.
     */
    private fun groupEnd(
        text: String,
        start: Int,
    ): Int {
        var depth = 0
        var index = start
        do {
            when (text[index]) {
                in GROUPS.keys -> depth++
                in GROUPS.values -> depth--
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
            index = nextWhole(text, index)
        }

        return index
    }

    private fun endsWord(char: Char): Boolean = char.isWhitespace() || char in "(,"

    /** Returns the position after the whole span at [index], or after one character when no span opens there. */
    private fun next(
        text: String,
        index: Int,
    ): Int = spanAt(text, index)?.end ?: (index + 1)

    /** Returns the position after the whole group at [index], or the result of [next] when no group opens there. */
    private fun nextWhole(
        text: String,
        index: Int,
    ): Int = if (text[index] in GROUPS.keys) groupEnd(text, index) else next(text, index)

    /** A span that was found in the text, which ends just before [end]. */
    private class Found(
        val end: Int,
        val comment: Boolean,
    )

    /**
     * Returns the span that opens at [index] of [sql], or null when none does.
     *
     * @throws SqlUnreadable when the span does not end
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

    private fun unendedGroup(
        sql: String,
        index: Int,
    ): SqlUnreadable = unended(if (sql[index] == '(') "parenthesis" else "bracket", sql, index)

    private fun unended(
        what: String,
        sql: String,
        index: Int,
    ): SqlUnreadable {
        val line = sql.substring(0, index).count { it == '\n' } + 1
        return SqlUnreadable("The $what that opens at line $line does not end")
    }

    private companion object {
        /** Each character that opens a group, with the character that closes it. */
        val GROUPS = mapOf('(' to ')', '[' to ']')
    }
}
