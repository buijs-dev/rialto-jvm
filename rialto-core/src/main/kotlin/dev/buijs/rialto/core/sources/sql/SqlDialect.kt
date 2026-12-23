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

/**
 * The settings that tell [SqlLexer] how one SQL dialect writes comments, texts, quoted names and bodies.
 *
 * One lexer can thus serve every dialect. Only [POSTGRESQL] exists so far.
 */
internal class SqlDialect(
    /** The character around a quoted name. Inside the name it is written twice. */
    val nameQuote: String,
    /** Matches the name of a column, with or without quotes. */
    val name: Regex,
    /** Every character that can open a span. The lexer passes over any other character at once. */
    val opening: String,
    /** The kinds of span. When several can open at the same place, the first one in this list is used. */
    val spans: List<SqlSpan>,
    /** Matches a statement that is followed by its data in the script itself, such as `COPY ... FROM stdin`. */
    val readsData: Regex,
    /** Matches the line that ends such data. */
    val dataEnd: Regex,
) {
    companion object {
        /** A character of a name without quotes. Directly after such a character, `E'` and `$` do not open a span. */
        private const val IN_NAME = """[A-Za-z0-9_$\u0080-\uFFFF]"""

        private val NESTED = Regex("""/\*|\*/""")

        val POSTGRESQL =
            SqlDialect(
                nameQuote = "\"",
                name = Regex("""(?:[A-Za-z_]|[^\x00-\x7F])$IN_NAME*|"(?:[^"]|"")+""""),
                opening = "-/'\"eE$\\",
                spans =
                    listOf(
                        SqlSpan("comment", Regex("--"), comment = true) { sql, opened ->
                            sql.indexOf('\n', opened.range.first).takeIf { it >= 0 } ?: sql.length
                        },
                        SqlSpan("comment", Regex("""/\*"""), comment = true) { sql, opened ->
                            nestedEnd(sql, opened.range.first)
                        },
                        // SQL has no backslash outside a text: it starts a command of psql, which runs to the line end.
                        SqlSpan("command", Regex("""\\"""), comment = true) { sql, opened ->
                            sql.indexOf('\n', opened.range.first).takeIf { it >= 0 } ?: sql.length
                        },
                        SqlSpan("text", Regex("""(?<!$IN_NAME)[eE]'""")) { sql, opened ->
                            quotedEnd(sql, from = opened.range.last + 1, quote = '\'', escape = '\\')
                        },
                        SqlSpan("text", Regex("'")) { sql, opened ->
                            quotedEnd(sql, from = opened.range.last + 1, quote = '\'')
                        },
                        SqlSpan("quoted name", Regex("\"")) { sql, opened ->
                            quotedEnd(sql, from = opened.range.last + 1, quote = '"')
                        },
                        SqlSpan(
                            what = "body",
                            opens = Regex("""(?<!$IN_NAME)\$(?:[A-Za-z_\u0080-\uFFFF][A-Za-z0-9_\u0080-\uFFFF]*)?\$"""),
                        ) { sql, opened ->
                            val closing = sql.indexOf(opened.value, opened.range.last + 1)
                            if (closing < 0) null else closing + opened.value.length
                        },
                    ),
                readsData = Regex("""(?is)\s*copy\s.*\sfrom\s+stdin\b"""),
                dataEnd = Regex("""(?m)^\\\.$"""),
            )

        /**
         * Returns the end of the comment that opens at [start], or null when the comment does not end.
         *
         * Comments can be nested, so the end is where every comment opened inside it is closed too.
         */
        private fun nestedEnd(
            sql: String,
            start: Int,
        ): Int? {
            var depth = 0
            NESTED.findAll(sql, start).forEach { mark ->
                depth += if (mark.value == "/*") 1 else -1
                if (depth == 0) {
                    return mark.range.last + 1
                }
            }

            return null
        }

        /**
         * Returns the position after the closing [quote], or null when there is none.
         *
         * A doubled [quote] does not close the text, and neither does a [quote] right after an [escape].
         *
         * @param from the position right after the opening quote
         */
        private fun quotedEnd(
            sql: String,
            from: Int,
            quote: Char,
            escape: Char? = null,
        ): Int? {
            var index = from
            while (index < sql.length) {
                val char = sql[index]
                val doubled = char == quote && sql.getOrNull(index + 1) == quote
                when {
                    doubled || char == escape -> index += 2
                    char == quote -> return index + 1
                    else -> index++
                }
            }

            return null
        }
    }
}

/**
 * A part of a script that is read as a whole, such as a comment or a text.
 *
 * @property what the name of this kind of span, for the error when one does not end
 * @property opens matches the start of the span
 * @property comment whether the span is a comment, which is replaced by a space in the statements
 * @property end returns the position after the span, or null when the span does not end
 */
internal class SqlSpan(
    val what: String,
    val opens: Regex,
    val comment: Boolean = false,
    val end: (sql: String, opened: MatchResult) -> Int?,
)
