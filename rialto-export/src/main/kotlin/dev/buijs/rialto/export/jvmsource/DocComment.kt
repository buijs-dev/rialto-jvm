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
 * A parsed KDoc or Javadoc comment, split into its main text and its property texts.
 *
 * **Input.** The comment is a block comment or a Markdown comment, whose lines start with `///`.
 *
 * **Tags.** Only `@property` and `@param` tags are kept. Any other block tag, such as `@see` or `@throws`, is left out
 * together with its text.
 *
 * **Code blocks.** A code block between fences, ` ``` ` or `~~~`, is kept as written. A line in it that starts with `@`
 * is not a tag.
 *
 * **Inline tags.** In Javadoc, a line inside an inline tag is not a block tag either, even when it starts with `@`. For
 * example: `<pre>{@code …}</pre>` around several lines of code. A Markdown comment has no inline tags in a code block,
 * and no fences in an inline tag. In any other comment a tag also opens in a code block, as the javadoc tool reads it.
 *
 * @property description the text before the first block tag
 * @property properties the text of each `@property` and `@param` tag that has one, by the name in the tag
 */
internal data class DocComment(
    val description: String,
    val properties: Map<String, String>,
) {
    /**
     * A line of a comment.
     *
     * @property code whether the line belongs to a fenced code block, which includes the fences themselves
     */
    private data class Line(
        val text: String,
        val code: Boolean,
    )

    /** Divides the lines of a comment, in order, over the main description and the tags. */
    private class Reader(
        private val javadoc: Boolean,
        private val markdown: Boolean,
    ) {
        val main = mutableListOf<Line>()
        val properties = linkedMapOf<String, MutableList<Line>>()

        /** The list that receives the next line, or null when the line is under a tag that is left out. */
        private var current: MutableList<Line>? = main

        /** The fence that opened the current code block, or null outside a code block. */
        private var fence: String? = null

        /** The brace depth inside a Javadoc inline tag such as `{@code …}`, or 0 outside one. */
        private var inline = 0

        fun read(text: String) {
            val trimmed = text.trim()
            // In an inline tag a line that starts with @ is text, as the javadoc tool reads it.
            val tag = TAG.find(trimmed).takeIf { inline == 0 }
            val fences = !markdown || inline == 0
            val open = fence
            if (hasInlineTags(inCode = open != null)) {
                inline = inlineDepth(inline, trimmed)
            }

            when {
                open != null -> {
                    current?.add(Line(text, code = true))
                    fence = open.takeUnless { trimmed.startsWith(it) }
                }
                tag != null -> {
                    current = under(tag)
                }
                else -> {
                    fence = FENCES.firstOrNull { fences && trimmed.startsWith(it) }
                    current?.add(Line(text, code = fence != null))
                }
            }
        }

        /** Checks whether `{@` opens an inline tag, given whether the line is [inCode], a code block. */
        private fun hasInlineTags(inCode: Boolean): Boolean {
            val refused = markdown && inCode
            return javadoc && !refused
        }

        /**
         * Returns the inline tag depth after [line], given the [depth] before it.
         *
         * Every `{` and `}` inside an inline tag counts. The tag therefore ends at the brace that balances its `{@`.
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
         * Adds the text of a `@property` or `@param` [tag] to the property that it names, and returns that property's
         * lines.
         *
         * Returns null for any other tag, and for a tag without a name.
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

        /** Matches the name and text after `@property` or `@param`, written as `name text` or `[name] text`. */
        private val NAMED = Regex("""^\[?(\w+)]?\s*(.*)$""")

        /** Matches a blank line, which ends a paragraph. The line may hold white space. */
        private val BLANK_LINE = Regex("\n\\s*\n")

        private val FENCES = listOf("```", "~~~")
        private val BRACES = mapOf('{' to 1, '}' to -1)
        private const val MARKDOWN = "///"

        fun parse(
            comment: String,
            javadoc: Boolean = false,
        ): DocComment {
            val reader = Reader(javadoc, markdown = comment.startsWith(MARKDOWN))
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
         * - In a block comment, the delimiters are `/**`, `*/` and the leading `*` of each line.
         * - In a Markdown comment, they are the leading `///` of each line and the indentation that all non-blank lines
         *   share.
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

        /**
         * Joins [lines] into one text, with a blank line between paragraphs and code blocks.
         *
         * Code blocks keep their line breaks and indentation.
         */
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

        /** Splits [lines] into paragraphs at the blank lines, and joins the lines of each paragraph with a space. */
        private fun paragraphs(lines: List<String>): List<String> =
            lines
                .joinToString("\n")
                .split(BLANK_LINE)
                .map { paragraph -> paragraph.lines().joinToString(" ") { it.trim() }.trim() }
                .filter { it.isNotEmpty() }
    }
}
