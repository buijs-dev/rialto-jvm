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
 * How one SQL dialect writes what [SqlLexer] reads as a whole: comments, texts, quoted names and bodies.
 *
 * These are the settings in which dialects differ, so that one lexer serves them all; only [POSTGRESQL] exists so far.
 */
internal class SqlDialect(
    /** The character around a quoted name; doubled, it stands for itself. */
    val nameQuote: String,
    /** The characters a span can open with, so every other character is passed over at once. */
    val opening: String,
    /** The spans; the first that opens at a place is the one there. */
    val spans: List<SqlSpan>,
    /** Matches a statement whose data follows it in the script itself, such as `COPY ... FROM stdin`. */
    val readsData: Regex,
    /** Matches the line that ends such data. */
    val dataEnd: Regex,
) {
    companion object {
        /** A character of a name without quotes; right after one, `E'` and `$` open nothing. */
        private const val IN_NAME = """[A-Za-z0-9_$\u0080-￿]"""

        private val NESTED = Regex("""/\*|\*/""")

        val POSTGRESQL =
            SqlDialect(
                nameQuote = "\"",
                opening = "-/'\"eE$",
                spans =
                    listOf(
                        SqlSpan("comment", Regex("--"), comment = true) { sql, opened ->
                            sql.indexOf('\n', opened.range.first).takeIf { it >= 0 } ?: sql.length
                        },
                        SqlSpan("comment", Regex("""/\*"""), comment = true) { sql, opened ->
                            nestedEnd(sql, opened.range.first)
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
                            opens = Regex("""(?<!$IN_NAME)\$(?:[A-Za-z_\u0080-￿][A-Za-z0-9_\u0080-￿]*)?\$"""),
                        ) { sql, opened ->
                            val closing = sql.indexOf(opened.value, opened.range.last + 1)
                            if (closing < 0) null else closing + opened.value.length
                        },
                    ),
                readsData = Regex("""(?is)\s*copy\s.*\sfrom\s+stdin\b"""),
                dataEnd = Regex("""(?m)^\\\.$"""),
            )

        /** Returns the end of the comment that opens at [start], with the comments nested in it, or null if none. */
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
         * Returns the end of what [quote] closes, reading [from] just after the opening quote, or null when it does not
         * end.
         *
         * A doubled [quote], or any character after [escape], closes nothing.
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
 * A part of a script that is read as a whole, whatever it holds, such as a comment or a text.
 *
 * It starts where [opens] matches, and [end] tells where it ends, or null when it does not; [what] names it in the
 * error for a span that does not end. A [comment] is replaced by a space in the statements.
 */
internal class SqlSpan(
    val what: String,
    val opens: Regex,
    val comment: Boolean = false,
    val end: (sql: String, opened: MatchResult) -> Int?,
)
