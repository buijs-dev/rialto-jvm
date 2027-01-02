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

package dev.buijs.rialto.core.document

import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.diagnostics.api.valueOrFail
import dev.buijs.rialto.core.document.api.LocatedDocument
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Tests loading a document with positions, and the steps before the checks.
 *
 * Those steps report `RIALTO-K001`, `RIALTO-K002` and `RIALTO-K003`. This class also tests how diagnostics, locations
 * and outcomes behave and print.
 */
class LoadingTest {
    @TempDir
    lateinit var work: Path

    private fun write(
        name: String,
        text: String,
    ): Path = work.resolve(name).also { it.writeText(text) }

    private fun validate(
        name: String,
        text: String,
    ) = ContractValidator.validate(write(name, text))

    @Test
    fun `YAML keeps the line and column of every key and list element`() {
        // given
        val file = Path.of("doc.yaml")

        // when
        val document = LocatedDocument.parse(file, "a:\n  b: [x, y]\n  \"c/d~e\": 1\n")

        // then
        assertThat(document.existing("/a/b/1").asString()).isEqualTo("y")
        assertThat(document.positions[""]).isEqualTo(Position(file, 1, 1))
        assertThat(document.positions["/a"]).isEqualTo(Position(file, 1, 1))
        assertThat(document.positions["/a/b"]).isEqualTo(Position(file, 2, 3))
        assertThat(document.positions["/a/b/1"]).isEqualTo(Position(file, 2, 10))
        assertThat(document.positions["/a/c~1d~0e"]).isEqualTo(Position(file, 3, 3))
    }

    @Test
    fun `JSON is read by its extension, with positions and every kind of value`() {
        // given
        val file =
            write(
                "doc.JSON",
                "{\n  \"types\": {\n    \"A\": {\"kind\": \"enum\", \"members\": [\"a\"]}\n  },\n" +
                    "  \"n\": 12345678901234567890, \"f\": 1.5, \"t\": true, \"no\": false, \"z\": null\n}\n",
            )

        // when
        val document = LocatedDocument.read(file)

        // then
        assertThat(document.existing("/types/A/members/0").asString()).isEqualTo("a")
        assertThat(document.locate("/types/A").line).isEqualTo(3)
        assertThat(document.locate("/types/A").column).isEqualTo(5)
        assertThat(document.existing("/n").bigIntegerValue().toString()).isEqualTo("12345678901234567890")
        assertThat(document.existing("/f").decimalValue().toString()).isEqualTo("1.5")
        assertThat(document.existing("/t").booleanValue()).isTrue()
        assertThat(document.existing("/no").booleanValue()).isFalse()
        assertThat(document.existing("/z").isNull).isTrue()
        assertThat(document.at("/missing")).isNull()
        assertThat(document.at("types/A")).isNull()
        assertThat(document.at("")).isEqualTo(document.root)
    }

    @Test
    fun `YAML is read as YAML 1_2 with the core schema`() {
        // when
        val document =
            LocatedDocument.parse(
                Path.of("doc.yaml"),
                "tilde: ~\nnull: Null\nyes: yes\nno: no\ntrue: True\n" +
                    "zero: 0444\noctal: 0o14\nhex: 0x1F\nunder: 1_000\nplus: +12\nquoted: '~'\n",
            )

        // then
        assertThat(document.existing("/tilde").isNull).isTrue()
        assertThat(document.existing("/null").isNull).isTrue()
        assertThat(document.existing("/yes").stringValue()).isEqualTo("yes")
        assertThat(document.existing("/no").stringValue()).isEqualTo("no")
        assertThat(document.existing("/true").booleanValue()).isTrue()
        assertThat(document.existing("/zero").intValue()).isEqualTo(444)
        assertThat(document.existing("/octal").intValue()).isEqualTo(12)
        assertThat(document.existing("/hex").intValue()).isEqualTo(31)
        assertThat(document.existing("/under").stringValue()).isEqualTo("1_000")
        assertThat(document.existing("/plus").intValue()).isEqualTo(12)
        assertThat(document.existing("/quoted").stringValue()).isEqualTo("~")
    }

    @Test
    fun `a pointer without a position is located at its nearest ancestor, or at the file`() {
        // given
        val file = Path.of("doc.yaml")

        // when
        val location = LocatedDocument.parse(file, "a:\n  b: 1\n").locate("/a/b/missing/deeper")
        val empty = LocatedDocument.parse(file, "")

        // then
        assertThat(location).isEqualTo(Location(file, 2, 3, "/a/b/missing/deeper"))
        assertThat(empty.root.isObject).isTrue()
        assertThat(empty.locate("/x")).isEqualTo(Location(file, pointer = "/x"))
    }

    @Test
    fun `a key that is used twice in one mapping is RIALTO-K001, in YAML and in JSON`() {
        // when
        val yaml =
            validate(
                "c.yaml",
                "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\nrialto: '2.0.0'\n",
            )
        val json =
            validate(
                "c.json",
                """{"types": {"A": {"kind": "value"}, "A": {"kind": "value"}}}""",
            )

        // then
        assertThat(yaml.diagnostics.single().code).isEqualTo(Code.UNREADABLE)
        assertThat(yaml.diagnostics.single().message).isEqualTo("Duplicate key 'rialto'")
        assertThat(
            yaml.diagnostics
                .single()
                .location.line,
        ).isEqualTo(3)
        assertThat(
            yaml.diagnostics
                .single()
                .location.column,
        ).isEqualTo(1)
        assertThat(json.diagnostics.single().code).isEqualTo(Code.UNREADABLE)
        assertThat(json.diagnostics.single().message).isEqualTo("Duplicate key 'A'")
        assertThat(
            json.diagnostics
                .single()
                .location.line,
        ).isEqualTo(1)
    }

    @Test
    fun `a file with more than one document is RIALTO-K001`() {
        // given
        val contract = "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n"

        // when
        val second = validate("c.yaml", "$contract---\nb: 2\n")
        val trailing = validate("c.json", """{"rialto": "1.0.0"} {"more": 1}""")
        // A document start or end marker alone is no second document.
        val markers = validate("c.yaml", "---\n$contract...\n# done\n")

        // then
        assertThat(second.diagnostics.single().code).isEqualTo(Code.UNREADABLE)
        assertThat(second.diagnostics.single().message).isEqualTo("Only one document is expected, but more follows")
        assertThat(
            second.diagnostics
                .single()
                .location.line,
        ).isNotNull()
        assertThat(trailing.diagnostics.single().code).isEqualTo(Code.UNREADABLE)
        assertThat(markers.diagnostics).isEmpty()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreadableDocuments")
    fun `a document that cannot be parsed or is no mapping is RIALTO-K001, where the parser stops`(
        name: String,
        text: String,
        found: String,
    ) {
        // when
        val diagnostic = validate(name, text).diagnostics.single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.UNREADABLE)
        assertThat("${diagnostic.location} ${diagnostic.message}").isEqualTo(found)
    }

    @ParameterizedTest
    @ValueSource(strings = ["c.yaml", "c.json"])
    fun `a byte order mark at the start is no part of the document`(name: String) {
        // when
        val document = LocatedDocument.readMapping(write(name, "\uFEFF{\"a\": {\"b\": 1}}")).valueOrFail()

        // then
        assertThat(document.at("/a/b")?.intValue()).isEqualTo(1)
        assertThat(document.locate("/a")).isEqualTo(Location(work.resolve(name), 1, 2, "/a"))
    }

    @Test
    fun `the copy of a remote source is JSON when its text starts with a brace, else YAML`() {
        // given: YAML does not read a tab before a key on a line of its own
        val json = "{\n\t\"a\": [\n\t\t1\n\t]\n}"

        // expect
        listOf(json, " $json", "\uFEFF$json", "{a: [1]}", "a: [1]", "a:\n- 1\n").forEach {
            assertThat(LocatedDocument.readRemote(write("source", it)).at("/a/0")?.intValue()).isEqualTo(1)
        }

        assertThat(LocatedDocument.readRemote(write("source.json", json)).at("/a/0")?.intValue()).isEqualTo(1)
        assertThatThrownBy { LocatedDocument.readRemote(write("source", "{\"a\": 1, \"a\": 2}")) }
            .hasMessageStartingWith("Duplicate key 'a'")
    }

    @Test
    fun `a document that is no mapping says what it is instead`() {
        // when
        val list = LocatedDocument.readMapping(write("l.yaml", "- a\n"))

        // then
        assertThat(list).isInstanceOf(Outcome.Nok::class.java)
        assertThat(list.diagnostics.single().message).isEqualTo("The document is not a mapping but a list")
    }

    @Test
    fun `a document over a limit of the parser is a finding without a place, not a crash`() {
        // given: Jackson reads numbers of 1000 digits and 500 levels
        val number = "9".repeat(1500)
        val nested = "[".repeat(600) + "]".repeat(600)
        write("number.json", "{\"x-n\": $number}")
        val contract = "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n"
        val source = "sources:\n  s: {kind: jsonschema, path: number.json, version: 1.0.0, status: current}\n"

        // when
        val results =
            listOf(
                validate("number.yaml", "${contract}x-n: $number\n"),
                validate("nested.yaml", "${contract}x-n: $nested\n"),
                validate("source.yaml", contract + source),
            )

        // then
        assertThat(results.map { it.diagnostics.single().code })
            .containsExactly(Code.UNREADABLE, Code.UNREADABLE, Code.SOURCE_UNREADABLE)
        assertThat(
            results
                .first()
                .diagnostics
                .single()
                .location.line,
        ).isNull()
        assertThat(
            results
                .first()
                .diagnostics
                .single()
                .message,
        ).contains("1500")
    }

    @Test
    fun `a contract file that does not exist is RIALTO-K001`() {
        // when
        val result = ContractValidator.validate(work.resolve("missing.yaml"))

        // then
        assertThat(result).isInstanceOf(Outcome.Nok::class.java)
        assertThat(result.diagnostics.single().code).isEqualTo(Code.UNREADABLE)
    }

    @Test
    fun `another or a missing format version is RIALTO-K003 at rialto, with the supported version as hint`() {
        // when
        val other =
            validate(
                "c.yaml",
                "rialto: '2.0.0'\ninfo: {name: x, version: 1.0.0}\n",
            ).diagnostics.single()
        val missing = validate("m.yaml", "info: {name: x, version: 1.0.0}\n").diagnostics.single()

        // then
        assertThat(other.code).isEqualTo(Code.UNSUPPORTED_VERSION)
        assertThat(other.location.pointer).isEqualTo("/rialto")
        assertThat(other.location.line).isEqualTo(1)
        assertThat(other.hint).isEqualTo("This tool reads format 1.0.0")
        assertThat(other.toString()).endsWith("(K1.1)\n  hint: This tool reads format 1.0.0")
        assertThat(missing.code).isEqualTo(Code.UNSUPPORTED_VERSION)
        assertThat(missing.message).isEqualTo("Contract format '' is not supported")
    }

    @Test
    fun `a JSON Schema finding is RIALTO-K002 at its pointer, and at the root for a missing key`() {
        // when
        val unknown =
            validate(
                "c.yaml",
                "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\ntypes:\n  A: {kind: other}\n",
            ).diagnostics
        val root = validate("r.yaml", "rialto: '1.0.0'\n").diagnostics.single()

        // then
        assertThat(unknown).isNotEmpty().allMatch { it.code == Code.SCHEMA }
        assertThat(unknown.map { it.location.pointer }).contains("/types/A")
        assertThat(root.code).isEqualTo(Code.SCHEMA)
        assertThat(root.location.pointer).isEmpty()
        assertThat(root.message).contains("info")
    }

    @Test
    fun `a pattern that is refused says why, and any other the message of the validator`() {
        // given
        val contract =
            """
            rialto: '1.0.0'
            info: {name: x, version: 1.0.0}
            types:
              A:
                kind: value
                properties:
                  flags: {type: string, pattern: '(?i)a'}
                  number: {type: string, pattern: '(a)\1'}
                  open: {type: string, pattern: '('}
            """.trimIndent()

        // when
        val messages = validate("c.yaml", contract).diagnostics.map { it.message }

        // then
        assertThat(messages).hasSize(3)
        assertThat(messages[0]).startsWith("'(?i)a' is no ECMA-262 regular expression: a group (?")
        assertThat(messages[1]).startsWith("'(a)\\1' has a back reference by number")
        assertThat(messages[2]).contains("must be a valid ECMA-262 regular expression")
    }

    @Test
    fun `an integer beyond 32 bits is RIALTO-K002 from the JSON Schema, at its pointer`() {
        // when
        val diagnostics =
            validate(
                "c.yaml",
                "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n" +
                    "types:\n  T:\n    kind: value\n    properties:\n      a: {type: string, maxLength: 99999999999999}\n",
            ).diagnostics

        // then
        assertThat(diagnostics).isNotEmpty().allMatch { it.code == Code.SCHEMA }
        assertThat(diagnostics.map { it.location.pointer }).contains("/types/T/properties/a/maxLength")
    }

    @Test
    fun `a document that does not fit the model is RIALTO-K002 at the element it rejects, not a crash`() {
        // given
        // The JSON Schema rejects this document; the model step guards a gap between the schema and the model.
        val file = work.resolve("c.yaml")
        val document =
            LocatedDocument.parse(
                file,
                "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n" +
                    "types:\n  T:\n    kind: value\n    properties:\n      a: {type: string, maxLength: 99999999999999}\n",
            )

        // when
        val outcome = ContractValidator.model(document)

        // then
        assertThat(outcome).isInstanceOf(Outcome.Nok::class.java)
        val diagnostic = outcome.diagnostics.single()
        assertThat(diagnostic.code).isEqualTo(Code.SCHEMA)
        assertThat(diagnostic.location).isEqualTo(Location(file, 7, 25, "/types/T/properties/a/maxLength"))
        assertThat(diagnostic.message)
            .isEqualTo(
                "the contract passes the JSON Schema but does not fit the contract model at " +
                    "/types/T/properties/a/maxLength: Numeric value (99999999999999) out of range of `int` " +
                    "(-2147483648 - 2147483647)",
            )
    }

    @Test
    fun `a contract in JSON is validated like one in YAML`() {
        // when
        val result =
            validate(
                "c.json",
                """{"rialto": "1.0.0", "info": {"name": "x", "version": "1.0.0"}, "types": {"A": {"kind": "value", "properties": {"b": {"type": "Missing"}}}}}""",
            )

        // then
        val diagnostic = result.diagnostics.single()
        assertThat(diagnostic.code).isEqualTo(Code.UNRESOLVED_REFERENCE)
        assertThat(diagnostic.location.line).isEqualTo(1)
        assertThat(result).isInstanceOf(Outcome.Nok::class.java)
    }

    @Test
    fun `a diagnostic prints its severity, code, place, requirement and hint`() {
        // given
        val file = Path.of("dir/c.yaml")
        val diagnostics = Diagnostics()

        // when
        diagnostics.warning(Code.SCHEMA, "careful", Location(file), "look again")
        val errorsAfterWarning = diagnostics.hasErrors
        diagnostics.add(
            Diagnostic(
                Severity.ERROR,
                Code.UNREADABLE,
                "broken",
                Location(file, 3),
                requirementOverride = "K9.9",
            ),
        )

        // then
        assertThat(errorsAfterWarning).isFalse()
        assertThat(diagnostics.hasErrors).isTrue()
        val (warning, error) = diagnostics.all
        assertThat(warning.toString()).isEqualTo("warning[RIALTO-K002] c.yaml: careful (K1.7)\n  hint: look again")
        assertThat(error.toString()).isEqualTo("error[RIALTO-K001] c.yaml:3:1: broken (K9.9)")
        assertThat(error.requirement).isEqualTo("K9.9")
        assertThat(Location(file, 2, 7, "/a").toString()).isEqualTo("c.yaml:2:7 #/a")
    }

    @Test
    fun `an outcome is Ok without errors, warnings allowed, and Nok with at least one error`() {
        // given
        val warning = Diagnostic(Severity.WARNING, Code.SCHEMA, "w", Location(Path.of("c.yaml")))
        val error = Diagnostic(Severity.ERROR, Code.SCHEMA, "e", Location(Path.of("c.yaml")))

        // expect
        assertThat(Outcome.Ok("value").diagnostics).isEmpty()
        assertThat(Outcome.Ok("value", listOf(warning)).value).isEqualTo("value")
        assertThat(Outcome.Nok(listOf(warning, error)).diagnostics).containsExactly(warning, error)

        assertThatThrownBy { Outcome.Ok("value", listOf(warning, error)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("An outcome with an error is not Ok")
        assertThatThrownBy { Outcome.Nok(listOf(warning)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("An outcome without an error is not Nok")
    }

    @Test
    fun `an outcome of a value and its findings is Nok as soon as one finding is an error`() {
        // given
        val warning = Diagnostic(Severity.WARNING, Code.SCHEMA, "w", Location(Path.of("c.yaml")))
        val error = Diagnostic(Severity.ERROR, Code.SCHEMA, "e", Location(Path.of("c.yaml")))

        // expect
        assertThat(Outcome.of("value", listOf(warning))).isEqualTo(Outcome.Ok("value", listOf(warning)))
        assertThat(Outcome.of("value", listOf(warning, error))).isEqualTo(Outcome.Nok(listOf(warning, error)))
    }

    @Test
    fun `a warning has no hint unless it is given one`() {
        // given
        val diagnostics = Diagnostics()

        // when
        diagnostics.warning(Code.SCHEMA, "careful", Location(Path.of("a.yaml")))

        // then
        assertThat(diagnostics.all.single()).matches { it.hint == null && it.severity == Severity.WARNING }
        assertThat(diagnostics.hasErrors).isFalse()
        assertThat(diagnostics.all.single().toString()).isEqualTo("warning[RIALTO-K002] a.yaml: careful (K1.7)")
    }

    @Test
    fun `a location shows the line, the column or 1, and the pointer it knows`() {
        // expect
        assertThat(Location(Path.of("/x/a.yaml")).toString()).isEqualTo("a.yaml")
        assertThat(Location(Path.of("a.yaml"), 3).toString()).isEqualTo("a.yaml:3:1")
        assertThat(Location(Path.of("a.yaml"), 3, 7, "/info").toString()).isEqualTo("a.yaml:3:7 #/info")
    }

    @Test
    fun `every code has an id, a requirement and a summary`() {
        // expect
        assertThat(Code.entries).allMatch { it.id.startsWith("RIALTO-") && it.summary.isNotBlank() }
        assertThat(Severity.entries.map { it.label }).containsExactly("error", "warning")
    }

    @Test
    fun `a contract that cannot be read without a reason is reported as one that cannot be read`() {
        // given
        val file = Path.of("a.yaml")
        mockkStatic("kotlin.io.path.PathsKt__PathReadWriteKt")
        try {
            every { file.readText() } throws IllegalStateException()

            // when
            val outcome = LocatedDocument.readMapping(file)

            // then
            assertThat(outcome).isInstanceOf(Outcome.Nok::class.java)
            assertThat(outcome.diagnostics.single().message).isEqualTo("cannot be read")
        } finally {
            unmockkStatic("kotlin.io.path.PathsKt__PathReadWriteKt")
        }
    }

    private companion object {
        @JvmStatic
        fun unreadableDocuments() =
            listOf(
                Arguments.of(
                    "c.yaml",
                    "rialto: [\n",
                    "c.yaml:2:1 while parsing a flow node: expected the node content, but found '<stream end>'",
                ),
                Arguments.of("c.yaml", "a: b: c\n", "c.yaml:1:5 mapping values are not allowed here"),
                Arguments.of(
                    "c.json",
                    "{\n  \"a\": 1,\n}",
                    "c.json:3:1 Unexpected character ('}' (code 125)): " +
                        "was expecting double-quote to start property name",
                ),
                Arguments.of(
                    "c.json",
                    "{\"a\": 1",
                    "c.json:1:8 Unexpected end-of-input: expected close marker for Object",
                ),
                Arguments.of("c.yaml", "- a\n- b\n", "c.yaml The document is not a mapping but a list"),
                Arguments.of("c.yaml", "just text\n", "c.yaml The document is not a mapping but a single value"),
                Arguments.of("c.yaml", "~\n", "c.yaml The document is not a mapping but null"),
            )
    }
}
