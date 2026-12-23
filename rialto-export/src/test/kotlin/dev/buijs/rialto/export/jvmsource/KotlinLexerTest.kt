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
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test

/**
 * Tests that [KotlinLexer] follows the lexical grammar of Kotlin, for the parts that the exporter reads
 * (docs/annotations.md).
 */
class KotlinLexerTest {
    @Test
    fun `a source splits into names, keywords, symbols and line breaks`() {
        // expect
        assertThat(texts("val _x = a_b?.c ?: d..<e === f !== g -> h :: i $ j\nk"))
            .containsExactly(
                "val",
                "_x",
                "=",
                "a_b",
                "?.",
                "c",
                "?:",
                "d",
                "..<",
                "e",
                "===",
                "f",
                "!==",
                "g",
                "->",
                "h",
                "::",
                "i",
                "$",
                "j",
                NEWLINE,
                "k",
            )
    }

    @Test
    fun `a dollar sign outside a string is a symbol, also at the end`() {
        // expect
        assertThat(texts("a $")).containsExactly("a", "$")
    }

    @Test
    fun `every line break counts, whichever the operating system writes`() {
        // when
        val tokens = KotlinLexer("a\r\nb\rc\nd").lex().tokens.filter { it.type == TokenType.IDENTIFIER }

        // then
        assertThat(tokens.map { "${it.text}${it.line}" }).containsExactly("a1", "b2", "c3", "d4")
    }

    @Test
    fun `a shebang line is read past`() {
        // expect
        assertThat(texts("#!/usr/bin/env kotlin\nval x")).containsExactly(NEWLINE, "val", "x")
    }

    @Test
    fun `a byte order mark is read past at the start, as Kotlin reads it, and is a symbol anywhere else`() {
        // expect
        assertThat(texts("\uFEFFval x\uFEFF")).containsExactly("val", "x", "\uFEFF")
    }

    @Test
    fun `a character beyond the basic plane is one symbol, never half of one`() {
        // expect
        assertThat(texts("a \uD83D\uDE00")).containsExactly("a", "\uD83D\uDE00")
    }

    @Test
    fun `comments are read past, nested ones too, and a documentation comment is kept for the next token`() {
        // when
        val lexed = KotlinLexer("/** Doc. */\n\na /* b /* c */ d */ e /**/ f /* g */ h // i").lex()

        // then
        assertThat(lexed.tokens.map { it.text }).containsExactly(NEWLINE, NEWLINE, "a", "e", "f", "h")
        assertThat(lexed.docs).containsExactly(entry(2, "/** Doc. */"))
    }

    @Test
    fun `a string reads its escapes as Kotlin does`() {
        // expect
        assertThat(parts($$"\"a\\tb\\\\c\\$d\\'e\\\"f\\" + "u0041\\b\\n\\r\""))
            .containsExactly("text " + $$"a\tb\\c$d'e\"fA\b\n\r")
    }

    @Test
    fun `a string holds templates, by name or as an expression in braces`() {
        // expect
        assertThat(parts($$$"\"x$name y${a + \"}\"}z$ $$w${f { 1 }}\""))
            .containsExactly(
                "text x",
                "template name",
                "text  y",
                "template a + \"}\"",
                "text z$ $",
                "template w",
                "template f { 1 }",
            )
    }

    @Test
    fun `a name in backticks after a dollar is a template, when it is closed on its line`() {
        // expect
        assertThat(parts($$"\"^.{1,$`max len`}$\"")).containsExactly("text ^.{1,", "template max len", $$"text }$")
        assertThat(parts($$"\"a$`b\"")).containsExactly($$"text a$`b")
        assertThat(parts(Q + $$"$`b\nc`" + Q)).containsExactly($$"text $`b\nc`")
    }

    @Test
    fun `a raw string ends at the last three quotes of its closing quotes and reads no escapes`() {
        // when
        val tokens = KotlinLexer("$Q a\"b\\n\n$Q$Q x").lex().tokens

        // then
        assertThat(tokens.first().parts).containsExactly(StringPart.Text(" a\"b\\n\n$Q"))
        assertThat(tokens.last().line).isEqualTo(2)
    }

    @Test
    fun `a string with more than one dollar before it takes that many for a template`() {
        // expect
        assertThat(parts(D + D + "\"" + D + "x " + D + D + "{y}\""))
            .containsExactly("text " + D + "x ", "template y")
        assertThat(
            KotlinLexer(D + D + Q + D + D + "z" + Q)
                .lex()
                .tokens
                .single()
                .parts,
        ).containsExactly(StringPart.Template(listOf(Token(TokenType.IDENTIFIER, "z", 1))))
    }

    @Test
    fun `a character literal holds one UTF-16 character or escape, as a Char of Kotlin`() {
        // expect
        assertThat(KotlinLexer("'a' '\\n' '\\" + "u0041'").lex().tokens.map { it.parts })
            .containsExactly(
                listOf(StringPart.Text("a")),
                listOf(StringPart.Text("\n")),
                listOf(StringPart.Text("A")),
            )
    }

    @Test
    fun `a name in backticks is one name, never a keyword`() {
        // when
        val tokens = KotlinLexer("`a b`\n`class`").lex().tokens

        // then
        assertThat(tokens.map { "${it.text} ${it.quoted}" }).containsExactly("a b true", "$NEWLINE false", "class true")
    }

    @Test
    fun `a number reads as written, up to what is no part of it`() {
        // expect
        assertThat(texts("80 1_000L 0xFF) 0XfF 0b101 1.5e-3 1E+5 2f 1-2 1..5 2.toString() 1.2.3 3."))
            .containsExactly(
                "80",
                "1_000L",
                "0xFF",
                ")",
                "0XfF",
                "0b101",
                "1.5e-3",
                "1E+5",
                "2f",
                "1",
                "-",
                "2",
                "1",
                "..",
                "5",
                "2",
                ".",
                "toString",
                "(",
                ")",
                "1.2",
                ".3",
                "3",
                ".",
            )
    }

    @Test
    fun `a number may start with a dot before a digit, but not with a range`() {
        // expect
        assertThat(texts(".5 -.5e3 .5f 1...5 a..5 .e .5.5"))
            .containsExactly(".5", "-", ".5e3", ".5f", "1", "..", ".5", "a", "..", "5", ".", "e", ".5", ".5")
    }

    @Test
    fun `what does not read as Kotlin is reported at the line where it starts`() {
        // expect
        assertThat(FAILURES.keys.map(::failure)).containsExactlyElementsOf(FAILURES.values)
    }

    /** Returns the text of each token. A line break has the text [NEWLINE]. */
    private fun texts(source: String): List<String> = KotlinLexer(source).lex().tokens.map { it.text }

    /**
     * Returns the parts of the string that is the first token in [source].
     *
     * Each part is shown as its kind, followed by its text or by the texts of its tokens.
     */
    private fun parts(source: String): List<String> =
        KotlinLexer(source).lex().tokens.first().parts.map { part ->
            when (part) {
                is StringPart.Text -> "text ${part.value}"
                is StringPart.Template -> "template " + part.tokens.joinToString(" ") { it.text }
            }
        }

    /** Returns the line and message of the failure to read [source], or `no failure`. */
    private fun failure(source: String): String =
        try {
            KotlinLexer(source).lex()
            "no failure"
        } catch (e: SourceSyntaxException) {
            "${e.line} ${e.message}"
        }

    private companion object {
        const val NEWLINE = "\n"

        /** Three quotes, which open and close a raw string. */
        const val Q = "\"\"\""

        /** A dollar sign, to build the prefix of a multi-dollar interpolated string. */
        const val D = "$"

        /** Sources that cannot be read, each with the line and message of the failure. */
        val FAILURES =
            linkedMapOf(
                "a\n/* open /* nested */" to "2 A comment is not closed",
                "\"open\nx\"" to "1 A string literal is not closed",
                "\n\"open" to "2 A string literal is not closed",
                "\n$Q open\n" to "2 A string literal is not closed",
                $$"\"${open" to "1 A string literal is not closed",
                "\"a" + D to "1 A string literal is not closed",
                "\"\\q\"" to "1 '\\q' is not a valid escape",
                "\"\\" to "1 '\\' is not a valid escape",
                "\"\\" + "u1" to "1 '\\u' is not a valid escape",
                "\"\\" + "u12x4\"" to "1 '\\u' is not a valid escape",
                "\"\\" + "u+041\"" to "1 '\\u' is not a valid escape",
                "\"\\" + "u-041\"" to "1 '\\u' is not a valid escape",
                "''" to "1 A character literal is not closed",
                "'" to "1 A character literal is not closed",
                "'\n'" to "1 A character literal is not closed",
                "'ab'" to "1 A character literal is not closed",
                "'\uD83D\uDE00'" to "1 A character literal is not closed",
                "'a" to "1 A character literal is not closed",
                "`a" to "1 A name in backticks is not closed",
                "\n``" to "2 A name in backticks is empty",
                "`a\nb`" to "1 A name in backticks is not closed",
            )
    }
}
