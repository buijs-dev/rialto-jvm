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
 * Tests that [JavaLexer] follows the lexical grammar of Java, for the parts that the exporter reads
 * (docs/annotations.md).
 */
class JavaLexerTest {
    @Test
    fun `a source splits into names, keywords and symbols, without line breaks`() {
        // expect
        assertThat(texts($$"int _x = a$b -> c :: d ... e <<= f << g <= h\ni != j && k || l == m ++ n -- o"))
            .containsExactly(
                "int",
                "_x",
                "=",
                $$"a$b",
                "->",
                "c",
                "::",
                "d",
                "...",
                "e",
                "<<=",
                "f",
                "<<",
                "g",
                "<=",
                "h",
                "i",
                "!=",
                "j",
                "&&",
                "k",
                "||",
                "l",
                "==",
                "m",
                "++",
                "n",
                "--",
                "o",
            )
    }

    @Test
    fun `a closing angle bracket is always a symbol of its own, so nested type arguments close`() {
        // expect
        assertThat(texts("List<List<String>> a >>= b >= c"))
            .containsExactly("List", "<", "List", "<", "String", ">", ">", "a", ">", ">", "=", "b", ">", "=", "c")
    }

    @Test
    fun `a name may hold letters of any script, also beyond the basic plane`() {
        // when
        val tokens = JavaLexer("äb \uD835\uDC651 c").lex().tokens

        // then
        assertThat(tokens.map { "${it.type} ${it.text}" })
            .containsExactly("IDENTIFIER äb", "IDENTIFIER \uD835\uDC651", "IDENTIFIER c")
    }

    @Test
    fun `every line break counts, whichever the operating system writes`() {
        // when
        val tokens = JavaLexer("a\r\nb\rc\nd\t\u000Ce").lex().tokens

        // then
        assertThat(tokens.map { "${it.text}${it.line}" }).containsExactly("a1", "b2", "c3", "d4", "e4")
    }

    @Test
    fun `comments are read past, block comments do not nest, and a documentation comment is kept for the next token`() {
        // when
        val lexed = JavaLexer("/** Doc. */\n\na /* b /* c */ d /**/ e /*\n*/ f // g\nh /** Last. */").lex()

        // then
        assertThat(lexed.tokens.map { "${it.text}${it.line}" }).containsExactly("a3", "d3", "e3", "f4", "h5")
        assertThat(lexed.docs).containsExactly(entry(0, "/** Doc. */"), entry(5, "/** Last. */"))
        assertThat(texts("a // to the end")).containsExactly("a")
    }

    @Test
    fun `the lines of a Markdown documentation comment stay together, and the last comment before a token is its own`() {
        // when
        val lexed = JavaLexer("/// Gone.\n\n/// One.\n    ///   Two.\na /** Block. */ /// Last.\nb").lex()

        // then
        assertThat(lexed.tokens.map { it.text }).containsExactly("a", "b")
        assertThat(lexed.docs).containsExactly(entry(0, "/// One.\n///   Two."), entry(1, "/// Last."))
    }

    @Test
    fun `a string holds its value with its escapes read, octal ones too`() {
        // expect
        assertThat(values("\"a\\tb\\\\\\\"\\'\" \"\\101\\7\\08\\377\\400\\0123\\s\" \"\""))
            .containsExactly("a\tb\\\"'", "A\u0007\u00008ÿ 0\n3 ", "")
    }

    @Test
    fun `a string that is never closed fails, also after an octal escape at the end`() {
        // expect
        assertThat(failure("\"\\0")).isEqualTo("1 A string literal is not closed")
    }

    @Test
    fun `a text block holds its content without its incidental white space, then with its escapes read`() {
        // given
        val source =
            listOf(
                "x = $Q  ",
                "    a",
                "      b\\tc",
                "    d \\s",
                "    e\\",
                "    f",
                "    $Q; y",
            ).joinToString("\n")

        // when
        val tokens = JavaLexer(source).lex().tokens

        // then
        assertThat(tokens.map { "${it.type} ${it.line}" })
            .containsExactly("IDENTIFIER 1", "SYMBOL 1", "STRING 1", "SYMBOL 7", "IDENTIFIER 7")
        assertThat(value(tokens[2])).isEqualTo("a\n  b\tc\nd  \nef\n")
        assertThat(tokens[2].text).startsWith(Q).endsWith(Q)
    }

    @Test
    fun `a text block closes at the first three quotes that are not escaped, and its last line may hold content`() {
        // expect
        assertThat(values("$Q\n            x \\$Q y\n        z$Q")).containsExactly("    x $Q y\nz")
    }

    @Test
    fun `a Control-Z at the end is read past, also as a unicode escape, and is a symbol anywhere else`() {
        // expect
        assertThat(texts("a;\u001A")).containsExactly("a", ";")
        assertThat(texts("a;\\" + "u001a")).containsExactly("a", ";")
        assertThat(texts("a \u001A b \uD83D\uDE00")).containsExactly("a", "\u001A", "b", "\uD83D\uDE00")
    }

    @Test
    fun `a character holds one character or one escape`() {
        // expect
        assertThat(values("'a' '\\n' '\\'' '\\101' '\"'")).containsExactly("a", "\n", "'", "A", "\"")
    }

    @Test
    fun `a number keeps its text as written, in every form of Java`() {
        // expect
        assertThat(texts("80 1_000L 0x1F 017 0b101 1.5e-3 .5 2f 3.d 0x1.8p+1 1e+5 1e5. 0x1e+5 1.2.3 a.b c."))
            .containsExactly(
                "80",
                "1_000L",
                "0x1F",
                "017",
                "0b101",
                "1.5e-3",
                ".5",
                "2f",
                "3.d",
                "0x1.8p+1",
                "1e+5",
                "1e5",
                ".",
                "0x1e",
                "+",
                "5",
                "1.2",
                ".3",
                "a",
                ".",
                "b",
                "c",
                ".",
            )
    }

    @Test
    fun `a unicode escape is read before anything else, also in names, but not after a backslash`() {
        // when
        val tokens = JavaLexer("\\u0061b \\uuu0063 \"\\\\u0041\" \\u000a d").lex().tokens

        // then
        assertThat(tokens.map { "${it.text}${it.line}" }).containsExactly("ab1", "c1", "\"\\\\u0041\"1", "d2")
        assertThat(value(tokens[2])).isEqualTo("\\u0041")
    }

    @Test
    fun `a backslash that a unicode escape stands for starts no other escape`() {
        // expect
        assertThat(failure("\"\\u005cu0061\"")).isEqualTo("1 '\\u' is not a valid escape")
    }

    @Test
    fun `what does not read as Java is reported at the line where it starts`() {
        // expect
        assertThat(FAILURES.keys.map(::failure)).containsExactlyElementsOf(FAILURES.values)
    }

    /** Returns the text of each token. */
    private fun texts(source: String): List<String> = JavaLexer(source).lex().tokens.map { it.text }

    /** Returns the value of each token, all of which must be string or character literals. */
    private fun values(source: String): List<String> = JavaLexer(source).lex().tokens.map(::value)

    private fun value(token: Token): String = (token.parts.single() as StringPart.Text).value

    /** Returns the line and message of the failure to read [source], or `no failure`. */
    private fun failure(source: String): String =
        try {
            JavaLexer(source).lex()
            "no failure"
        } catch (e: SourceSyntaxException) {
            "${e.line} ${e.message}"
        }

    private companion object {
        /** Three quotes, which open and close a text block. */
        const val Q = "\"\"\""

        /** Sources that cannot be read, each with the line and message of the failure. */
        val FAILURES =
            linkedMapOf(
                "a\n/* open /* nested" to "2 A comment is not closed",
                "\"open\nx\"" to "1 A string literal is not closed",
                "\n\"open" to "2 A string literal is not closed",
                "\"\\q\"" to "1 '\\q' is not a valid escape",
                "\"\\" to "1 '\\' is not a valid escape",
                "\"a\\\nb\"" to "1 '\\' is not a valid escape",
                "$Q x$Q" to "1 A text block starts on the line after its opening quotes",
                Q to "1 A text block starts on the line after its opening quotes",
                "\n$Q\n  open\n" to "2 A text block is not closed",
                "$Q\n\n  \\q$Q" to "3 '\\q' is not a valid escape",
                "''" to "1 A character literal is not closed",
                "'" to "1 A character literal is not closed",
                "'\n'" to "1 A character literal is not closed",
                "'ab'" to "1 A character literal is not closed",
                "'a" to "1 A character literal is not closed",
                "'\\q'" to "1 '\\q' is not a valid escape",
                "\\u12x4" to "1 '\\u' is not a valid unicode escape",
                "a\n\\u" to "2 '\\u' is not a valid unicode escape",
                "\\uuu004" to "1 '\\u' is not a valid unicode escape",
            )
    }
}
