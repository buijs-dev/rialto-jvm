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
 * A parsed KDoc or Javadoc comment, block or Markdown (`///`): its main [description] and its [properties].
 *
 * [properties] holds the text of each `@property` and `@param` tag by name. Other block tags (`@see`, `@throws`, ...)
 * and their text are left out of both. A code block between fences, ` ``` ` or `~~~`, is kept as written, and a line in
 * it that starts with `@` is not a tag. In Javadoc, neither is such a line inside an inline tag, such as
 * `<pre>{@code …}</pre>`.
 */
internal data class DocComment(
    val description: String,
    val properties: Map<String, String>,
) {
    /** A line of a comment, and whether it belongs to a fenced code block, the fence lines included. */
    private data class Line(
        val text: String,
        val code: Boolean,
    )

    /** Sorts the lines of a comment, in order, into the main description or the tag they are under. */
    private class Reader(
        private val javadoc: Boolean,
    ) {
        val main = mutableListOf<Line>()
        val properties = linkedMapOf<String, MutableList<Line>>()

        /** Where the next line goes: the main description, a `@property` or `@param`, or nowhere (another tag). */
        private var current: MutableList<Line>? = main

        /** The fence of the code block the lines are in, or null outside one. */
        private var fence: String? = null

        /** In Javadoc, the brace depth inside an inline tag such as `{@code …}`; 0 outside one. */
        private var inline = 0

        fun read(text: String) {
            val trimmed = text.trim()
            // In an inline tag a line that starts with @ is text, as the javadoc tool reads it.
            val tag = TAG.find(trimmed).takeIf { inline == 0 }
            if (javadoc) {
                inline = inlineDepth(inline, trimmed)
            }

            val open = fence
            when {
                open != null -> {
                    current?.add(Line(text, code = true))
                    fence = open.takeUnless { trimmed.startsWith(it) }
                }
                tag != null -> {
                    current = under(tag)
                }
                else -> {
                    fence = FENCES.firstOrNull { trimmed.startsWith(it) }
                    current?.add(Line(text, code = fence != null))
                }
            }
        }

        /**
         * Returns the inline tag depth after [line], given the [depth] before it.
         *
         * Inside an inline tag every `{` and `}` counts, so the tag ends only at the brace that balances its `{@`.
         */
        private fun inlineDepth(
            depth: Int,
            line: String,
        ): Int {
            var open = depth
            var at = 0
            while (at < line.length) {
                if (open == 0) {
                    open = if (line.startsWith("{@", at)) 1 else 0
                } else {
                    open += BRACES[line[at]] ?: 0
                }

                at++
            }

            return open
        }

        /**
         * Returns the line list of the property that a `@property` or `@param` [tag] names, with the tag's own text
         * added; null for any other tag or one without a name.
         */
        private fun under(tag: MatchResult): MutableList<Line>? {
            val (name, rest) = tag.destructured
            if (name != "property" && name != "param") {
                return null
            }

            val (property, text) = NAMED.find(rest)?.destructured ?: return null
            return properties.getOrPut(property) { mutableListOf() }.also { it += Line(text, code = false) }
        }
    }

    companion object {
        private val TAG = Regex("""^@(\w+)\s*(.*)$""")

        /** The name and text of a `@property` or `@param` tag: `name text` or `[name] text`, tabs allowed. */
        private val NAMED = Regex("""^\[?(\w+)]?\s*(.*)$""")

        /** A blank line (white space only), which ends a paragraph. */
        private val BLANK_LINE = Regex("\n\\s*\n")

        private val FENCES = listOf("```", "~~~")
        private val BRACES = mapOf('{' to 1, '}' to -1)
        private const val MARKDOWN = "///"

        fun parse(
            comment: String,
            javadoc: Boolean = false,
        ): DocComment {
            val reader = Reader(javadoc)
            lines(comment).forEach(reader::read)
            return DocComment(
                description = blocks(reader.main),
                properties =
                    reader.properties
                        .mapValues { (_, lines) -> blocks(lines) }
                        .filterValues { it.isNotEmpty() },
            )
        }

        /**
         * Returns the lines of [comment] without its delimiters.
         *
         * For a block comment these are `/**`, `*/` and the leading `*` of each line; for Markdown, the leading `///`
         * of each line and the indentation all non-blank lines share.
         */
        private fun lines(comment: String): List<String> {
            if (!comment.startsWith(MARKDOWN)) {
                return comment
                    .removePrefix("/**")
                    .removeSuffix("*/")
                    .lines()
                    .map {
                        it
                            .trim()
                            .removePrefix("*")
                            .removePrefix(" ")
                            .trimEnd()
                    }
            }

            val lines = comment.lines().map { it.trim().removePrefix(MARKDOWN).trimEnd() }
            val indent = lines.filter { it.isNotBlank() }.minOfOrNull { it.length - it.trimStart().length } ?: 0
            return lines.map { it.drop(indent) }
        }

        /** Joins [lines] into text: paragraphs and code blocks (as written), separated by a blank line. */
        private fun blocks(lines: List<Line>): String {
            val blocks = mutableListOf<String>()
            var start = 0
            while (start < lines.size) {
                val code = lines[start].code
                var end = start + 1
                while (end < lines.size && lines[end].code == code) {
                    end++
                }

                val texts = lines.subList(start, end).map(Line::text)
                blocks += if (code) listOf(texts.joinToString("\n")) else paragraphs(texts)
                start = end
            }

            return blocks.joinToString("\n\n")
        }

        /** Splits [lines] into paragraphs at blank lines, each with its lines trimmed and joined by a space. */
        private fun paragraphs(lines: List<String>): List<String> =
            lines
                .joinToString("\n")
                .split(BLANK_LINE)
                .map { paragraph -> paragraph.lines().joinToString(" ") { it.trim() }.trim() }
                .filter { it.isNotEmpty() }
    }
}
