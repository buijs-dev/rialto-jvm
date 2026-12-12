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
 * A parsed documentation comment, KDoc or Javadoc, also in Markdown (`///`): its main [description] and the text of
 * `@property`/`@param` tags by name. Other block tags (`@see`, `@throws`, ...) are left out of both. A code block
 * between fences, ` ``` ` or `~~~`, is kept as written, and a line in it that starts with `@` is no tag.
 */
internal data class DocComment(
    val description: String,
    val properties: Map<String, String>,
) {
    /** A line of a comment, and whether it belongs to a code block, its fences included. */
    private data class Line(
        val text: String,
        val code: Boolean,
    )

    /** Reads the lines of a comment in order, each into the main description or into the tag it is under. */
    private class Reader {
        val main = mutableListOf<Line>()
        val properties = linkedMapOf<String, MutableList<Line>>()

        /** Where the next line goes: the main description, a `@property`, or nowhere, under another tag. */
        private var current: MutableList<Line>? = main

        /** The fence of the code block the lines are in, or null outside one. */
        private var fence: String? = null

        fun read(text: String) {
            val trimmed = text.trim()
            val tag = TAG.find(trimmed)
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

        /** The lines of the `@property` or `@param` [tag] names, with its first; null for another tag. */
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

        /** The name and text of a `@property` or `@param` tag: `name text`, `[name] text`, also after a tab. */
        private val NAMED = Regex("""^\[?(\w+)]?\s*(.*)$""")

        /** A line that holds no more than white space, which ends a paragraph. */
        private val BLANK_LINE = Regex("\n\\s*\n")

        private val FENCES = listOf("```", "~~~")
        private const val MARKDOWN = "///"

        fun parse(comment: String): DocComment {
            val reader = Reader()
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
         * The lines of [comment] without what delimits it: `/**`, `*/` and the `*` that starts a line, or in Markdown
         * the `///` that starts a line and the indentation all its lines share.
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

        /** [lines] as text: paragraphs, and code blocks as written, apart by a blank line. */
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

        /** Lines of text as paragraphs: the lines of one joined by a space, the blank lines between them left out. */
        private fun paragraphs(lines: List<String>): List<String> =
            lines
                .joinToString("\n")
                .split(BLANK_LINE)
                .map { paragraph -> paragraph.lines().joinToString(" ") { it.trim() }.trim() }
                .filter { it.isNotEmpty() }
    }
}
