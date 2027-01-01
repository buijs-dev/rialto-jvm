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

package dev.buijs.rialto.core.contract.api

import dev.buijs.rialto.core.bundledSchema
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.diagnostics.api.valueOrFail
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.resourcePath
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ContractValidatorTest {
    @TempDir
    lateinit var work: Path

    /** Writes the contract [name] to [work], with [sections] after its `rialto` and `info`. */
    private fun contractFile(
        name: String,
        sections: String,
    ): Path {
        val file = work.resolve("$name.rialto.yaml")
        file.toFile().writeText("rialto: '1.0.0'\ninfo: {name: $name, version: 1.0.0}\n$sections")
        return file
    }

    private val spec = resourcePath("/rialto-spec")
    private val contracts = spec.resolve("examples/contracts")

    /** The Shipment example, a contract that uses the whole format, with its sources and its split form. */
    private val shipment = resourcePath("/shipment")

    /** Returns the test contracts in [directory], which are single files and roots of contracts over several files. */
    private fun testContracts(directory: String): List<Path> {
        val dir = contracts.resolve(directory)
        val roots =
            dir
                .listDirectoryEntries()
                .filter { it.isDirectory() }
                .map { it.resolve("contract.rialto.yaml") }

        return (dir.listDirectoryEntries("*.yaml") + roots.filter { it.exists() }).sorted()
    }

    @TestFactory
    fun `valid test contracts have no errors`() =
        testContracts("valid").map { file ->
            DynamicTest.dynamicTest(file.parent.name + "/" + file.name) {
                // when
                val result = ContractValidator.validate(file)

                // then
                assertThat(result.diagnostics).isEmpty()
                assertThat(result).isInstanceOf(Outcome.Ok::class.java)
            }
        }

    @TestFactory
    fun `invalid test contracts produce their expected code`() =
        testContracts("invalid").map { file ->
            DynamicTest.dynamicTest(file.parent.name + "/" + file.name) {
                // given: every leading `# expect: <code>` line names a code the contract must produce.
                val expected =
                    file
                        .readLines()
                        .takeWhile { it.startsWith("#") }
                        .filter { it.startsWith("# expect:") }
                        .map { it.substringAfter("# expect:").trim() }
                assertThat(expected).isNotEmpty()

                // when
                val result = ContractValidator.validate(file)

                // then
                assertThat(result).isInstanceOf(Outcome.Nok::class.java)
                assertThat(result.diagnostics.map { it.code.id }).containsAll(expected)
            }
        }

    @TestFactory
    fun `a contract that breaks one requirement gets one error, which names that requirement`(): List<DynamicTest> =
        requirementExamples().map { example ->
            DynamicTest.dynamicTest("${example.requirement}: ${example.problem}") {
                // when
                val findings = ContractValidator.validate(example.broken).diagnostics

                // then
                assertThat(findings.map { it.code.id to it.requirement })
                    .containsExactly(example.expectedCode to example.requirement)
            }
        }

    @TestFactory
    fun `the same contract is valid once it is repaired`(): List<DynamicTest> =
        requirementExamples().map { example ->
            DynamicTest.dynamicTest("${example.requirement}: ${example.solution}") {
                // when
                val findings = ContractValidator.validate(example.repaired).diagnostics

                // then
                assertThat(findings).isEmpty()
            }
        }

    @Test
    fun `the Shipment example is valid`() {
        // when
        val result = ContractValidator.validate(shipment.resolve("shipment.rialto.yaml"))

        // then
        assertThat(result.diagnostics).isEmpty()
        assertThat(result.valueOrFail().contract.operations).containsKey("approveShipment")
    }

    @Test
    fun `the split Shipment bundles to the single file`() {
        // given
        val split = shipment.resolve("split/shipment.rialto.yaml")
        assertThat(ContractValidator.validate(split).diagnostics).isEmpty()

        // when
        val bundled =
            ContractFiles.read(split).valueOrFail().root.deepCopy().apply {
                remove("sources")
            }

        // then
        val single =
            LocatedDocument
                .read(shipment.resolve("shipment.rialto.yaml"))
                .root
                .deepCopy()
                .apply { remove("sources") }
        assertThat(bundled).isEqualTo(single)
    }

    @Test
    fun `the bundled form written elsewhere keeps its sources`(
        @TempDir
        work: Path,
    ) {
        // given
        val output = work.resolve("out/shipment.rialto.yaml")

        // when
        val written = ContractFiles.bundle(shipment.resolve("split/shipment.rialto.yaml"), output)

        // then
        assertThat(written).isEqualTo(Outcome.Ok(output))
        assertThat(ContractValidator.validate(output).diagnostics).isEmpty()
    }

    @Test
    fun `a written contract keeps its extensions and leaves custom false out`(
        @TempDir
        work: Path,
    ) {
        // given
        val contract =
            ContractMapper.json.readValue(
                """{"rialto": "1.0.0", "info": {"name": "x", "version": "1.0.0"}, "x-acme-csv": {"Thing": {"columns": {"a": "b"}}},
                 "mappings": [{"source": "A", "target": "B", "direction": "both", "properties": {"a": {"source": "b"}}}]}""",
                Contract::class.java,
            )
        val file = work.resolve("x.rialto.yaml")

        // when
        ContractWriter.write(contract, file)

        // then
        val written = file.toFile().readText()
        val reread = ContractMapper.json.treeToValue(LocatedDocument.read(file).root, Contract::class.java)
        assertThat(written).contains("x-acme-csv").doesNotContain("custom")
        assertThat(reread.extensions).containsKey("x-acme-csv")
    }

    @Test
    fun `a diagnostic in a fragment names the fragment`() {
        // when
        val result = ContractValidator.validate(contracts.resolve("invalid/fragment-duplicate/contract.rialto.yaml"))

        // then
        val location = result.diagnostics.single().location
        assertThat(location.file).endsWithRaw(Path.of("parts", "b.rialto.yaml"))
        assertThat(location.pointer).isEqualTo("/types/Thing")
        assertThat(location.line).isEqualTo(3)
    }

    @Test
    fun `diagnostics carry line, column and pointer`() {
        // when
        val result = ContractValidator.validate(contracts.resolve("invalid/unknown-type.yaml"))

        // then
        val diagnostic = result.diagnostics.single()
        assertThat(diagnostic.location.pointer).isEqualTo("/types/Thing/properties/owner/type")
        assertThat(diagnostic.location.line).isEqualTo(11)
        assertThat(diagnostic.toString()).startsWith("error[RIALTO-K004] unknown-type.yaml:11:")
    }

    @Test
    fun `the codes are those of the standard table, each with one of its requirements`() {
        // given: | `RIALTO-K001` | Document is not valid YAML or JSON, or is not a mapping | K1.7 |
        val row = Regex("""^\| `(RIALTO-[A-Z]\d{3})` \|.*\| ([^|]+) \|$""")
        val table =
            spec
                .resolve("spec/contract.md")
                .readLines()
                .mapNotNull { row.find(it) }
                .associate { it.groupValues[1] to it.groupValues[2].split(",").map(String::trim) }

        // when
        val codes = Code.entries.filter { it.standard }

        // then
        assertThat(codes.map { it.id }).containsExactlyElementsOf(table.keys)
        codes.forEach { assertThat(table.getValue(it.id)).contains(it.requirement) }
    }

    @Test
    fun `the bundled schema equals the one in the specification`() {
        // given
        val bundled = bundledSchema()
        val specified = spec.resolve("spec/contract-1.0.0.schema.json").readText()

        // expect: also where a checkout ends its lines with CRLF, as Git may on Windows
        assertThat(bundled).isEqualToNormalizingNewlines(specified)
    }

    @Test
    fun `a written contract reads back to the same model and stays valid`(
        @TempDir
        work: Path,
    ) {
        // given
        val original = ContractValidator.validate(shipment.resolve("shipment.rialto.yaml")).valueOrFail().contract
        listOf("openapi.json", "openapi-v1.json", "asyncapi.json", "schema.sql").forEach {
            java.nio.file.Files
                .copy(shipment.resolve(it), work.resolve(it))
        }

        val written = work.resolve("shipment.rialto.yaml")

        // when
        ContractWriter.write(original, written)
        val reread = ContractValidator.validate(written)

        // then
        assertThat(reread.diagnostics).isEmpty()
        assertThat(reread.valueOrFail().contract).isEqualTo(original)
    }

    @Test
    fun `bundle writes a valid contract, and nothing for one with errors`(
        @TempDir
        work: Path,
    ) {
        // given
        val valid = work.resolve("valid.rialto.yaml")
        valid.writeText("rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n")
        val unknown = work.resolve("unknown.rialto.yaml")
        unknown.writeText(valid.readText() + "types:\n  V: {kind: value, properties: {a: {type: Nope}}}\n")
        val output = work.resolve("out/bundled.rialto.yaml")

        // when
        val rejected = ContractValidator.bundle(unknown, output)

        // then
        assertThat(rejected.diagnostics.map { it.id }).containsExactly("RIALTO-K004")
        assertThat(output.exists()).isFalse()

        // expect
        assertThat(ContractValidator.bundle(valid, output).valueOrFail()).isEqualTo(output)
        assertThat(ContractValidator.validate(output).diagnostics).isEmpty()
    }

    @Test
    fun `the document of a contract writes as the contract does, and a document keeps every key it holds`(
        @TempDir
        work: Path,
    ) {
        // given: an extension key in a type, which the model does not hold
        val contract = ContractValidator.validate(shipment.resolve("shipment.rialto.yaml")).valueOrFail().contract
        val fromModel = work.resolve("model/shipment.rialto.yaml")
        val fromDocument = work.resolve("document/shipment.rialto.yaml")
        val document = ContractWriter.document(contract)
        val type = document.path("types").properties().first()
        (type.value as tools.jackson.databind.node.ObjectNode).put("x-acme-table", "t")

        // when
        ContractWriter.write(contract, fromModel)
        assertThat(fromModel.readText()).isEqualTo(ContractWriter.write(contract))
        ContractWriter.write(ContractWriter.document(contract), fromDocument)
        val before = fromDocument.readText()
        ContractWriter.write(document, fromDocument)

        // then
        assertThat(before).isEqualTo(fromModel.readText())
        assertThat(fromDocument.readText().lines().filterNot { "x-acme-table: t" in it })
            .containsExactlyElementsOf(before.lines())
        assertThat(fromDocument.readText()).contains("  ${type.key}:\n", "x-acme-table: t")
    }

    @Test
    fun `no profile is checked after a format error, and the mapping and REST profiles wait for the sources`() {
        // given: an identity that is no property (P001) and a list without a maximum (P033), with an unknown type (K004)
        // or an unreadable source (S001)
        val entity =
            "types: {Thing: {kind: entity, identity: [code], properties: {id: {type: %s}}}}\n" +
                "operations: {things: {output: list<Thing>}}\n"
        val format = contractFile(name = "unknown", sections = entity.format("Nope"))
        val sources =
            contractFile(
                name = "source",
                sections = entity.format("uuid") + "sources: {db: {kind: sql, path: none.sql, dialect: postgresql}}\n",
            )
        val profile = contractFile(name = "profile", sections = entity.format("uuid"))

        // when
        val codes =
            listOf(format, sources, profile).map { file ->
                ContractValidator.validate(file).diagnostics.map { it.code }
            }

        // then
        assertThat(codes).containsExactly(
            listOf(Code.UNRESOLVED_REFERENCE),
            listOf(Code.SOURCE_UNREADABLE, Code.MISSING_IDENTITY),
            listOf(Code.MISSING_IDENTITY, Code.LIST_OUTPUT),
        )
    }

    @Test
    fun `a type of a known kind gets only the schema findings of its kind, one of an unknown kind those of every kind`() {
        // given: a value that wraps a type name, and a type of a kind that does not exist
        val known = contractFile(name = "known", sections = "types: {Money: {kind: value, wraps: Other}}\n")
        val unknown = contractFile(name = "unknown", sections = "types: {Money: {kind: money, wraps: string}}\n")

        // when
        val knownFindings = ContractValidator.validate(known).diagnostics
        val unknownFindings = ContractValidator.validate(unknown).diagnostics

        // then
        assertThat(knownFindings.map { it.location.pointer }).containsExactly("/types/Money/wraps")
        assertThat(unknownFindings.map { it.message })
            .contains("must be valid to one and only one schema, but 0 are valid")
            .anyMatch { it.contains("'entity'") }
            .anyMatch { it.contains("'union'") }
    }

    @Test
    fun `the mapping profile is not checked when a source cannot be read`() {
        // given: a mapping onto a property the target lacks (P025), with and without a source that cannot be read
        val mapping =
            "types: {A: {kind: value, properties: {x: {type: string}}}, " +
                "B: {kind: value, properties: {x: {type: string}}}}\n" +
                "mappings: [{source: A, target: B, direction: toTarget, " +
                "properties: {x: {source: x}, nope: {source: x}}}]\n"
        val unreadable = "sources: {db: {kind: sql, path: none.sql, dialect: postgresql}}\n"

        // when
        val codes =
            listOf(
                contractFile(
                    name = "readable",
                    sections = mapping,
                ),
                contractFile(
                    name = "unreadable",
                    sections = mapping + unreadable,
                ),
            ).map { file ->
                ContractValidator.validate(file).diagnostics.map { it.code }
            }

        // then
        assertThat(codes).containsExactly(listOf(Code.MAPPING_COVERAGE), listOf(Code.SOURCE_UNREADABLE))
    }

    @Test
    fun `a contract the model rejects after the JSON Schema stops before its sources are read`() {
        mockkObject(ContractValidator)
        try {
            // given
            val misfit = Diagnostic(Severity.ERROR, Code.SCHEMA, "misfit", Location(Path.of("c.yaml")))
            every { ContractValidator.model(any()) } returns Outcome.Nok(listOf(misfit))

            // when
            val result = ContractValidator.validate(shipment.resolve("shipment.rialto.yaml"))

            // then
            assertThat(result).isEqualTo(Outcome.Nok(listOf(misfit)))
        } finally {
            unmockkObject(ContractValidator)
        }
    }

    @Test
    fun `a misfit names the path into lists, and the key a contract misses at the top`() {
        // given
        val file = Path.of("c.yaml")
        val list = LocatedDocument.parse(file, "rialto: x\ninfo: {name: x, version: x}\nmappings: [{}]\n")
        val empty = LocatedDocument.parse(file, "")

        // when
        val inList =
            ContractValidator
                .model(list)
                .diagnostics
                .single()
                .message
        val atTop =
            ContractValidator
                .model(empty)
                .diagnostics
                .single()
                .message

        // then
        assertThat(inList).contains("does not fit the contract model at /mappings/0")
        assertThat(atTop)
            .startsWith("the contract passes the JSON Schema but does not fit the contract model at /rialto: ")
    }

    @Test
    fun `reading the model judges the structure alone, not the references`() {
        // given: an unknown type (K004), which validate reports and readModel leaves to a later validation
        val incomplete =
            contractFile(
                name = "incomplete",
                sections = "types: {Thing: {kind: value, properties: {a: {type: Nope}}}}\n",
            )
        val unstructured = contractFile(name = "unstructured", sections = "types: {Money: {kind: money}}\n")

        // when
        val read = ContractValidator.readModel(incomplete)
        val invalid = ContractValidator.readModel(unstructured)
        val missing = ContractValidator.readModel(work.resolve("missing.rialto.yaml"))

        // then
        assertThat(ContractValidator.validate(incomplete).diagnostics.map { it.code })
            .containsExactly(Code.UNRESOLVED_REFERENCE)
        val structured = read.valueOrFail()
        assertThat(structured.contract.types.keys).containsExactly("Thing")
        val kind = structured.document.root.at("/types/Thing/kind")
        assertThat(kind.asString()).isEqualTo("value")
        assertThat(invalid).isInstanceOf(Outcome.Nok::class.java)
        assertThat(invalid.diagnostics.map { it.code }.distinct()).containsExactly(Code.SCHEMA)
        assertThat(missing).isInstanceOf(Outcome.Nok::class.java)
        assertThat(
            missing.diagnostics.map {
                it.location.file.fileName
                    .toString()
            },
        ).containsExactly("missing.rialto.yaml")
    }

    /**
     * Returns the examples of rialto-spec, one for each requirement that has its own directory.
     *
     * @throws IllegalArgumentException when the rialto-spec under test is too old to have them
     */
    private fun requirementExamples(): List<RequirementExample> {
        val examples = spec.resolve("examples/requirements")
        require(examples.exists()) {
            "rialto-spec has no examples/requirements. Test against a newer one, with -Prialto.spec=../rialto-spec"
        }

        return examples
            .listDirectoryEntries()
            .filter { it.isDirectory() && it.name != "support" }
            .sorted()
            .map(::RequirementExample)
    }

    /**
     * A contract that breaks one requirement, and the same contract repaired.
     *
     * The directory has the name of the requirement, such as `M3.5b`. The comments at the top of both contracts explain
     * the example:
     *
     * ```yaml
     * # broken.yaml
     * # expect: RIALTO-P050
     * # LEGACY can come in and has no counterpart.
     *
     * # fixed.yaml
     * # LEGACY becomes standard, like every value that members does not list.
     * ```
     */
    private class RequirementExample(
        directory: Path,
    ) {
        val requirement = directory.name
        val broken: Path = directory.resolve("broken.yaml")
        val repaired: Path = directory.resolve("fixed.yaml")
        val expectedCode = commentsOf(broken)[0].substringAfter("expect:").trim()
        val problem = commentsOf(broken)[1]
        val solution = commentsOf(repaired)[0]

        private fun commentsOf(contract: Path): List<String> =
            contract.readLines().takeWhile { it.startsWith("#") }.map { it.removePrefix("#").trim() }
    }
}
