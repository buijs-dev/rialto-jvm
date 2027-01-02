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

package dev.buijs.rialto.core.document.api

import dev.buijs.rialto.core.document.existing
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.core.JacksonException
import java.nio.file.Path
import kotlin.io.path.writeText

/** Tests which parser [LocatedDocument] picks for a file, how it is configured, and how YAML aliases are followed. */
class LocatedDocumentTest {
    @TempDir
    lateinit var work: Path

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["c.json", "c.JSON", "c.Json", "dir.yaml/c.json"])
    fun `a file ending in json is read as strict JSON`(name: String) {
        // when
        val document = LocatedDocument.parse(Path.of(name), """{"a": [1, "x"]}""")

        // then
        assertThat(document.existing("/a/1").stringValue()).isEqualTo("x")
        assertThatThrownBy { LocatedDocument.parse(Path.of(name), "{\"a\": 1 // comment\n}") }
            .isInstanceOf(JacksonException::class.java)
        assertThatThrownBy { LocatedDocument.parse(Path.of(name), "a: 1\n") }
            .isInstanceOf(JacksonException::class.java)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["c.yaml", "c.yml", "c.YAML", "c", "c.txt", "c.json.yaml", "json"])
    fun `any other file is read as YAML`(name: String) {
        // when
        val document = LocatedDocument.parse(Path.of(name), "# comment\na: [1, x]\nyes: no\n")

        // then
        assertThat(document.existing("/a/1").stringValue()).isEqualTo("x")
        assertThat(document.existing("/yes").stringValue()).isEqualTo("no")
    }

    @Test
    fun `JSON in a YAML file is read as YAML, with the core schema`() {
        // when
        val document = LocatedDocument.parse(Path.of("c.yaml"), """{"a": 0444, "b": yes}""")

        // then
        assertThat(document.existing("/a").intValue()).isEqualTo(444)
        assertThat(document.existing("/b").stringValue()).isEqualTo("yes")
    }

    @Test
    fun `JSON keeps numbers that YAML would read differently`() {
        // when
        val document = LocatedDocument.parse(Path.of("c.json"), """{"big": 12345678901234567890, "f": 1e3}""")

        // then
        assertThat(document.existing("/big").bigIntegerValue().toString()).isEqualTo("12345678901234567890")
        assertThat(document.existing("/f").doubleValue()).isEqualTo(1000.0)
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "c.yaml | '- a'           | a list",
            "c.yaml | '~'             | null",
            "c.yaml | 'text'          | a single value",
            "c.json | '[1]'           | a list",
            "c.json | 'null'          | null",
            "c.json | '1'             | a single value",
        ],
    )
    fun `a document that is no mapping throws, saying what it is instead`(
        name: String,
        text: String,
        found: String,
    ) {
        assertThatThrownBy { LocatedDocument.parse(Path.of(name), text) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("The document is not a mapping but $found")
    }

    @ParameterizedTest(name = "[{0}]")
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        value = [
            "{a: &x {b: 1}, c: *x}                       | {'a':{'b':1},'c':{'b':1}}",
            "{a: &x [1, 2], c: [*x, *x]}                 | {'a':[1,2],'c':[[1,2],[1,2]]}",
            "{a: &x text, c: *x}                         | {'a':'text','c':'text'}",
            "{a: &x 5, b: &y true, c: [*x, *y]}          | {'a':5,'b':true,'c':[5,true]}",
            "{a: &x , c: *x}                             | {'a':null,'c':null}",
            "{&x a: 1, c: *x}                            | {'a':1,'c':'a'}",
            "{a: &x 1, b: *x, c: &x 2, d: *x}            | {'a':1,'b':1,'c':2,'d':2}",
            "{a: &x [&x 1, *x], c: *x}                   | {'a':[1,1],'c':1}",
            "{a: &x {b: &y [1]}, c: &z [*x, *y], d: *z}  | {'a':{'b':[1]},'c':[{'b':[1]},[1]],'d':[{'b':[1]},[1]]}",
            "{a: '*x & &x'}                              | {'a':'*x & &x'}",
        ],
    )
    fun `an alias in a source stands for the node of its anchor`(
        yaml: String,
        json: String,
    ) {
        // expect
        assertThat(LocatedDocument.parse(Path.of("api.yaml"), yaml).root.toString()).isEqualTo(json.replace("'", "\""))
    }

    @Test
    fun `an element behind an alias is located at the alias`() {
        // given
        val document = LocatedDocument.parse(Path.of("api.yaml"), "a: &x {b: 1}\nc: *x\n")

        // expect
        assertThat(document.locate("/a/b").line).isEqualTo(1)
        assertThat(document.locate("/c/b").line).isEqualTo(2)
    }

    @ParameterizedTest(name = "[{0}]")
    @CsvSource(
        delimiter = '|',
        value = [
            "a: *x         | The alias '*x' at line 1, column 4 has no anchor before it",
            "a: &x [1, *x] | The alias '*x' at line 1, column 11 is in the node it stands for, which so has no end",
            "a: .inf       | The number '.inf' has no JSON form at line 1, column 4",
        ],
    )
    fun `YAML that stands for no value is refused with its place`(
        text: String,
        message: String,
    ) {
        // expect
        assertThatThrownBy { LocatedDocument.parse(Path.of("api.yaml"), text) }.hasMessage(message)
    }

    @Test
    fun `aliases that repeat too much are refused before they are followed`() {
        // given: each line holds the one before it ten times
        val lines = (1..30).map { "a$it: &a$it [${List(10) { _ -> "*a${it - 1}" }.joinToString()}]" }
        val text = (listOf("a0: &a0 [x]") + lines).joinToString("\n")

        // expect
        assertThatThrownBy { LocatedDocument.parse(Path.of("api.yaml"), text) }
            .hasMessageMatching("The aliases up to line \\d+, column \\d+ repeat more than 1000000 elements")
    }

    @Test
    fun `a YAML document may be larger than 3 MiB, up to 64 MiB`() {
        // given
        val line = "# ${"x".repeat(1021)}\n"
        val file = work.resolve("c.rialto.yaml")

        // expect
        file.writeText(line.repeat(4 * 1024) + "a: 1\n")
        assertThat(LocatedDocument.read(file).at("/a")).isNotNull()
        assertThat(LocatedDocument.readMapping(file).diagnostics).isEmpty()

        // and
        file.writeText(line.repeat(64 * 1024) + "a: 1\n")
        assertThatThrownBy { LocatedDocument.read(file) }.hasMessageContaining("67108864")
    }

    @Test
    fun `an empty document is an empty mapping`() {
        assertThat(LocatedDocument.parse(Path.of("c.yaml"), "").root.isEmpty).isTrue()
    }
}
