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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DocCommentTest {
    @Test
    fun `parses a KDoc into a description and property texts`() {
        val doc =
            DocComment.parse(
                """
                /**
                 * A shipment from a warehouse
                 * to a destination.
                 *
                 * Second paragraph.
                 *
                 * @property note Free note
                 *   for the driver.
                 * @param id The identity.
                 * @property blank
                 * @see Other
                 */
                """.trimIndent(),
            )
        assertThat(
            doc.description,
        ).isEqualTo("A shipment from a warehouse to a destination.\n\nSecond paragraph.")
        assertThat(doc.properties).containsExactlyInAnyOrderEntriesOf(
            mapOf("note" to "Free note for the driver.", "id" to "The identity."),
        )
    }

    @Test
    fun `in Javadoc a line inside an inline tag such as code is text, also when it starts with an at sign`() {
        // given
        val comment =
            """
            /**
             * Before.
             * <pre>{@code
             * @Entity
             * class A { }
             * }</pre>
             * After {@link A}.
             * @param id The id.
             */
            """.trimIndent()

        // when
        val javadoc = DocComment.parse(comment, javadoc = true)
        val kdoc = DocComment.parse(comment)

        // then
        assertThat(javadoc.description).isEqualTo("Before. <pre>{@code @Entity class A { } }</pre> After {@link A}.")
        assertThat(javadoc.properties).containsExactlyEntriesOf(mapOf("id" to "The id."))
        // KDoc has no inline tags of this form: there the line is a tag, as Dokka reads it.
        assertThat(kdoc.description).isEqualTo("Before. <pre>{@code")
    }

    @Test
    fun `reads the name of a property in brackets or after a tab, and skips a tag without one`() {
        // when
        val doc = DocComment.parse(BRACKETS_AND_TABS)

        // then
        assertThat(doc.description).isEqualTo("Text.")
        assertThat(doc.properties).containsExactlyInAnyOrderEntriesOf(
            mapOf("code" to "The code.", "id" to "The identity."),
        )
    }

    @Test
    fun `a Markdown comment reads as a KDoc, without its slashes and the indentation its lines share`() {
        // when
        val doc = DocComment.parse(MARKDOWN)

        // then
        assertThat(doc.description).isEqualTo("A shipment from a warehouse.\n\n```\n@Entity\n  val x = 1\n```")
        assertThat(doc.properties).containsExactlyEntriesOf(mapOf("id" to "The identity."))
        assertThat(DocComment.parse("///\n///").description).isEmpty()
        assertThat(DocComment.parse("///   More.\n/// Less.").description).isEqualTo("More. Less.")
    }

    @Test
    fun `a code block keeps its lines as written, closes only at its own fence, and holds no tags`() {
        // when
        val doc = DocComment.parse(FENCES)

        // then
        assertThat(doc.description).isEqualTo("Text.\n\n~~~\n```\n@property code not a tag\n~~~\n\nMore text.")
        assertThat(doc.properties).containsExactlyEntriesOf(mapOf("real" to "The real one."))
    }

    @Test
    fun `an inline tag opens in a code block of a classic comment, but not of a Markdown one, as javadoc reads them`() {
        // when
        val classic = DocComment.parse(TAG_IN_FENCE, javadoc = true)
        val markdown = DocComment.parse(MARKDOWN_TAG_IN_FENCE, javadoc = true)
        val fence = DocComment.parse(FENCE_IN_MARKDOWN_TAG, javadoc = true)

        // then
        assertThat(classic.properties).isEmpty()
        assertThat(markdown.properties).containsExactlyEntriesOf(mapOf("id" to "The identity."))
        assertThat(fence.properties).containsExactlyEntriesOf(mapOf("id" to "The identity."))
    }

    private companion object {
        /** A tag that no brace closes. In a classic comment, the javadoc tool of JDK 25 reads it up to the end. */
        val TAG_IN_FENCE =
            """
            /**
             * Text.
             * ```
             * {@code open
             * ```
             * @param id The identity.
             */
            """.trimIndent()

        val MARKDOWN_TAG_IN_FENCE =
            """
            /// Text.
            /// ```
            /// {@code open
            /// ```
            /// @param id The identity.
            """.trimIndent()

        /** An inline tag around the characters of a fence, which then open no code block. */
        val FENCE_IN_MARKDOWN_TAG =
            """
            /// Text {@code
            /// ```
            /// @Entity }
            /// @param id The identity.
            """.trimIndent()

        val MARKDOWN =
            """
            ///  A shipment from
            ///  a warehouse.
            ///
            ///  ```
            ///  @Entity
            ///    val x = 1
            ///  ```
            ///
            ///  @param id The identity.
            """.trimIndent()

        val FENCES =
            """
            /**
             * Text.
             *
             * ~~~
             * ```
             * @property code not a tag
             * ~~~
             *
             * More text.
             * @throws Fault when
             * ```
             * code under another tag
             * ```
             * @property real The real one.
             */
            """.trimIndent()

        val BRACKETS_AND_TABS =
            "/**\n * Text.\n * @property[code] The code.\n * @param\tid\tThe identity.\n * @param <T> the type\n */"
    }
}
