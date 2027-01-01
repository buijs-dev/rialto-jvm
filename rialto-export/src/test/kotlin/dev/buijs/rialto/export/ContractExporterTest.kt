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

package dev.buijs.rialto.export

import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.lock.api.RialtoLock
import dev.buijs.rialto.core.sources.api.RemoteAccess
import dev.buijs.rialto.core.sources.api.RemoteMode
import dev.buijs.rialto.export.ContractExporterTest.Companion.EXTENDED
import dev.buijs.rialto.export.ContractExporterTest.Companion.SMALL_STACK
import dev.buijs.rialto.export.ContractExporterTest.Companion.THING_WITH_SHAPE
import dev.buijs.rialto.export.ContractExporterTest.Companion.URL
import dev.buijs.rialto.export.api.ContractExporter
import dev.buijs.rialto.export.api.RemoteReads
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.net.URI
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.FutureTask
import kotlin.io.path.appendText
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

/**
 * Tests the steps around the scan of the sources (C8.1).
 *
 * These steps read the base, write the output with its lock, and validate it.
 */
class ContractExporterTest {
    @TempDir
    lateinit var work: Path

    @TempDir
    lateinit var cache: Path

    /** The current content of the remote source at [URL], or null when it cannot be reached. */
    private var served: String? = OPENAPI
    private var fetched = 0

    /** Remote access that serves [served] for [URL] without a network, counting each fetch in `fetched`. */
    private val access =
        RemoteAccess(
            fetch = { uri: URI ->
                fetched++
                served?.takeIf { uri.toString() == URL }?.toByteArray() ?: error("unreachable")
            },
        )

    @BeforeEach
    fun setUp() {
        System.setProperty("rialto.cache", cache.toString())
    }

    @AfterEach
    fun tearDown() {
        System.clearProperty("rialto.cache")
    }

    @Test
    fun `the exported contract is written and validated`() {
        // given
        val output = work.resolve("out/thing.rialto.yaml")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base = null, output = output)

        // then
        assertThat(outcome.valueOrFail().types.keys).containsExactly("Thing")
        assertThat(output.readText()).contains("Thing:", "kind: entity")
        assertThat(work.resolve("out/thing.jvm.json").readText()).contains("\"Thing\"", "\"example.Thing\"")
    }

    @Test
    fun `an output whose name ends in json is written as JSON`() {
        // given
        val output = work.resolve("thing.rialto.json")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base = null, output = output)

        // then
        assertThat(outcome.valueOrFail().types.keys).containsExactly("Thing")
        assertThat(output.readText()).startsWith("{")
    }

    @Test
    fun `an output that is the base is refused, and the base stays as it is`() {
        // given
        val base = base("base.rialto.yaml")
        val before = base.readText()

        // expect
        assertThatThrownBy { ContractExporter.export(listOf(sources(THING)), base, base) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("is read for this contract")
        assertThat(base.readText()).isEqualTo(before)
    }

    @Test
    fun `an output that is one of the sources is refused, and the source stays as it is`() {
        // given
        val source = sources(THING)
        val before = source.readText()

        // expect: also under another name
        listOf(source, work.resolve("src/../src/Types.kt")).forEach { output ->
            assertThatThrownBy { ContractExporter.export(listOf(source.parent), base = null, output = output) }
                .isInstanceOf(FileSystemException::class.java)
                .hasMessageContaining("is read for this contract")
        }

        assertThat(source.readText()).isEqualTo(before)
    }

    @Test
    fun `an output whose type index is a source of the base is refused, and the source stays as it is`() {
        // given: the type index of thing.rialto.yaml is thing.jvm.json
        val api = work.resolve("thing.jvm.json").apply { writeText(OPENAPI) }
        val base = base("base.rialto.yaml")
        base.appendText("sources:\n  api: {kind: openapi, path: thing.jvm.json, version: 1.0.0, status: current}\n")
        val output = work.resolve("thing.rialto.yaml")

        // expect
        assertThatThrownBy { ContractExporter.export(listOf(sources(THING)), base, output) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("thing.jvm.json")
        assertThat(api.readText()).isEqualTo(OPENAPI)
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `an output of which a lock is a source of the base is refused, and the source stays as it is`() {
        listOf("thing.rialto.lock", "thing.rejected.rialto.lock").forEach { name ->
            // given: the locks of thing.yaml and of its rejected file
            val source = work.resolve(name).apply { writeText(SQL) }
            val base = base("base.rialto.yaml")
            base.appendText("sources:\n  db: {kind: sql, path: $name, dialect: postgresql}\n")
            val output = work.resolve("thing.yaml")

            // expect
            assertThatThrownBy { ContractExporter.export(listOf(sources(THING)), base, output) }
                .isInstanceOf(FileSystemException::class.java)
                .hasMessageContaining("$name is read for this contract")
            assertThat(source.readText()).isEqualTo(SQL)
            assertThat(output.exists()).isFalse()
        }
    }

    @Test
    fun `an output whose rejected file is a missing source of the base is refused`() {
        // given: else the export would write the source that its own validation reads
        val base = base("base.rialto.yaml")
        base.appendText("sources:\n  db: {kind: sql, path: thing.rejected.yaml, dialect: postgresql}\n")
        val output = work.resolve("thing.yaml")

        // expect
        assertThatThrownBy { ContractExporter.export(listOf(sources(THING)), base, output) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("thing.rejected.yaml is read for this contract")
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `an output that is a link to the missing lock of the base is refused before a source is fetched`() {
        // given
        val base = remoteBase()
        val lock = RialtoLock.of(base).file
        val output = Files.createSymbolicLink(work.resolve("thing.yaml"), lock)
        val remote = RemoteReads(access = access)

        // expect
        assertThatThrownBy { ContractExporter.export(listOf(sources(THING)), base, output, remote) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("thing.yaml is read for this contract")
        assertThat(fetched).isZero()
        assertThat(lock.exists()).isFalse()
    }

    @Test
    fun `an output that is the same file as its rejected file is refused, and stays as it is`() {
        // given: thing.rejected.yaml is a link to thing.yaml, which does not exist at first
        val output = work.resolve("thing.yaml")
        Files.createSymbolicLink(work.resolve("thing.rejected.yaml"), output)
        val refused = { ContractExporter.export(listOf(sources(MIXED)), base = null, output = output) }

        // expect
        assertThatThrownBy { refused() }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("thing.rejected.yaml is the same file as thing.yaml")
        assertThat(output.exists()).isFalse()

        // given
        output.writeText("# valid\n")

        // expect
        assertThatThrownBy { refused() }.isInstanceOf(FileSystemException::class.java)
        assertThat(output.readText()).isEqualTo("# valid\n")
    }

    @Test
    fun `an output that is the base through more links than the system follows is refused`() {
        // given: macOS follows 32 links, a write 40
        val base = base("base.rialto.yaml")
        val before = base.readText()
        val output =
            (1..40).fold(base) { next, number ->
                Files.createSymbolicLink(work.resolve("link$number.yaml"), next)
            }

        // expect
        assertThatThrownBy { ContractExporter.export(listOf(sources(THING)), base, output) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("is read for this contract")
        assertThat(base.readText()).isEqualTo(before)
    }

    @Test
    fun `a contract the validation rejects is reported in a file of its own, and leaves an earlier output as it is`() {
        // given: an earlier export, and then a union of an entity and a value (P002)
        val output = work.resolve("thing.rialto.yaml")
        val rejected = work.resolve("thing.rejected.rialto.yaml")
        ContractExporter.export(listOf(sources(THING)), null, output)
        val before = output.readText()

        // when
        val outcome = ContractExporter.export(listOf(sources(MIXED)), null, output)

        // then: the finding is at the class that exports the union, and the result is in a file of its own
        val finding = outcome.diagnostics.single()
        val location = finding.location
        assertThat(finding.id).isEqualTo("RIALTO-P002")
        assertThat(lineAt(location)).isEqualTo("sealed interface Mix")
        assertThat(rejected.readText()).contains("Mix:")
        assertThat(output.readText()).isEqualTo(before)
        assertThat(ContractExporter.typeIndexOf(output).readText()).doesNotContain("Mix")

        // when: the mistake is gone
        ContractExporter.export(listOf(sources(THING)), null, output).valueOrFail()

        // then
        assertThat(work.listDirectoryEntries("thing*"))
            .containsExactlyInAnyOrder(output, ContractExporter.typeIndexOf(output))
    }

    @Test
    fun `a finding of the validation is at the property that exports it, and at the rejected file for the base`() {
        // given: bounds that no value fits, on a property of its own, an inherited one, one of a shape and one of the base
        val base = work.resolve("base.rialto.yaml")
        base.writeText(
            """
            rialto: '1.0.0'
            info: {name: base, version: 1.0.0}
            types:
              Old:
                kind: value
                properties: {code: {type: string, minLength: 5, maxLength: 2}}
            """.trimIndent(),
        )
        val sources =
            sources(
                """
                abstract class Base(
                    @Length(minLength = 5, maxLength = 2) val inherited: String,
                )

                @ValueObject
                data class Bounds(
                    @Length(minLength = 5, maxLength = 2) val own: String,
                ) : Base("")

                @Shape(source = Bounds::class)
                data class Input(
                    @Length(minLength = 5, maxLength = 2)
                    val own: String,
                )
                """.trimIndent(),
            )

        // when
        val diagnostics = ContractExporter.export(listOf(sources), base, work.resolve("out.rialto.yaml")).diagnostics

        // then
        val lines =
            diagnostics.map {
                val location = it.location
                "${location.file.fileName} ${lineAt(location).trim()}"
            }

        assertThat(diagnostics).allMatch { it.id.startsWith("RIALTO-P") }
        assertThat(lines).contains(
            "Types.kt @Length(minLength = 5, maxLength = 2) val inherited: String,",
            "Types.kt @Length(minLength = 5, maxLength = 2) val own: String,",
            "Types.kt val own: String,",
        )
        assertThat(lines.filter { it.startsWith("out.rejected.rialto.yaml") }).hasSize(1)
    }

    @Test
    fun `a finding of the validation about another section of the base is at the rejected file`() {
        // given
        val base = work.resolve("base.rialto.yaml")
        base.writeText(
            """
            rialto: '1.0.0'
            info: {name: base, version: 1.0.0}
            sources: {api: {kind: openapi, path: missing.yaml, version: 1.0.0, status: current}}
            """.trimIndent(),
        )

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base, work.resolve("out.rialto.yaml"))

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location.file.fileName}" }.distinct())
            .containsExactly("RIALTO-S001 out.rejected.rialto.yaml")
    }

    @Test
    fun `a first export the validation rejects writes no output and no lock`() {
        // given
        val base = remoteBase()
        val output = work.resolve("out/thing.yaml")

        // when
        val outcome = ContractExporter.export(listOf(sources(MIXED)), base, output, RemoteReads(access = access))

        // then
        assertThat(outcome.diagnostics.map { it.id }).containsExactly("RIALTO-P002")
        assertThat(output.parent.listDirectoryEntries()).containsExactly(work.resolve("out/thing.rejected.yaml"))
    }

    @Test
    fun `a mistake in the annotations writes nothing`() {
        // given
        val output = work.resolve("thing.rialto.yaml")

        // when
        val outcome =
            ContractExporter.export(
                listOf(sources("@ValueObject\ndata class Odd(val t: Thread)")),
                null,
                output,
            )

        // then
        assertThat(outcome.diagnostics.map { it.id }).containsExactly("RIALTO-E001")
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `a source directory that does not exist is a warning, and the rest is exported`() {
        // given
        val output = work.resolve("thing.rialto.yaml")
        val sources = listOf(sources(THING), work.resolve("src/main/java"))

        // when
        val outcome = ContractExporter.export(sources, null, output)

        // then
        assertThat(outcome).isInstanceOf(Outcome.Ok::class.java)
        assertThat(outcome.diagnostics.map { "${it.severity} ${it.id} ${it.location} ${it.hint}" }).containsExactly(
            "WARNING RIALTO-E005 java Give a directory that exists, or leave it out",
        )
        assertThat(outcome.diagnostics.single().message)
            .isEqualTo("The source directory ${work.resolve("src/main/java")} does not exist, so it adds no sources")
        assertThat(output.exists()).isTrue()
    }

    @Test
    fun `a source that cannot be read is reported, and nothing is written`() {
        // given
        val output = work.resolve("thing.rialto.yaml")
        val sources = listOf(sources(THING), work.resolve("src/Missing.kt"))

        // when
        val outcome = ContractExporter.export(sources, null, output)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location} ${it.message}" }).containsExactly(
            "RIALTO-E005 Missing.kt The source cannot be read: No such file or directory",
        )
        assertThat(outcome.diagnostics.single().hint).isEqualTo("Give a source that exists and may be read")
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `a source that nests too deeply to read is reported, not thrown`() {
        // given: more parentheses in one another than the parser descends into
        val nested = "(".repeat(DEEP) + "1" + ")".repeat(DEEP)

        // when
        val outcome = ContractExporter.build(listOf(sources("const val DEEP = $nested")), base = null)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location} ${it.message}" }).containsExactly(
            "RIALTO-E005 Types.kt The source nests too deeply to read",
        )
        assertThat(outcome.diagnostics.single().hint)
            .isEqualTo("Nest its expressions, types and declarations less deeply")
    }

    @Test
    fun `an argument that nests too deeply to compute is reported, not thrown, and not shown whole`() {
        // given: more operands than the computation descends into, which the parser reads one after another
        val long = List(OPERANDS) { "\"a\"" }.joinToString(" + ")
        val sources = listOf(sources("@ValueObject\ndata class Deep(@Pattern($long) val text: String)"))

        // when
        val outcome = onSmallStack { ContractExporter.build(sources, base = null) }

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E003 Deep.text: @Pattern(value = …) nests too deeply to compute",
        )
    }

    @Test
    fun `a source that is not UTF-8 is reported at the line of its first byte that is not, and nothing is written`() {
        // given: café in ISO-8859-1, where é is the one byte 0xE9
        val output = work.resolve("thing.rialto.yaml")
        val latin = work.resolve("src/Latin.kt")
        latin.parent.createDirectories()
        latin.writeBytes(
            "@ValueObject\ndata class Latin(\n    @Pattern(\"caf\u00E9\") val x: String,\n)\n".toByteArray(
                Charsets.ISO_8859_1,
            ),
        )

        // when
        val outcome = ContractExporter.export(listOf(latin), null, output)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location} ${it.message}" }).containsExactly(
            "RIALTO-E005 Latin.kt:3:1 The source is not UTF-8: the byte 0xE9 is no part of a character",
        )
        assertThat(outcome.diagnostics.single().hint).isEqualTo("Save it as UTF-8, which Kotlin reads by default")
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `a linked directory is read like any other, also when it links back, and each file once`() {
        // given
        val shared = work.resolve("shared").createDirectories()
        shared.resolve("Shared.kt").writeText(
            "package example\n\nimport dev.buijs.rialto.annotations.*\n\n" +
                "@ValueObject\ndata class Shared(val code: String)\n",
        )
        val root = sources(THING).parent
        Files.createSymbolicLink(root.resolve("linked"), shared)
        Files.createSymbolicLink(root.resolve("twice"), shared)
        Files.createSymbolicLink(shared.resolve("loop"), root)

        // when
        val outcome = ContractExporter.build(listOf(root), base = null)

        // then
        assertThat(outcome.diagnostics).isEmpty()
        assertThat(
            outcome
                .valueOrFail()
                .contract.types.keys,
        ).containsExactlyInAnyOrder("Thing", "Shared")
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `directories that cannot be read are reported in the order of their paths`() {
        // given
        val names = ('a'..'l').map { it.toString() }
        val closed = names.reversed().map { work.resolve("closed/$it").createDirectories() }
        closed.forEach { it.setPosixFilePermissions(emptySet()) }

        // when
        val outcome =
            try {
                ContractExporter.build(listOf(work.resolve("closed")), base = null)
            } finally {
                closed.forEach { it.setPosixFilePermissions(PosixFilePermissions.fromString("rwx------")) }
            }

        // then
        assertThat(outcome.diagnostics.map { it.location.file.name }).isEqualTo(names)
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `a directory that cannot be read is reported, not thrown, and nothing is exported`() {
        // given
        val closed = work.resolve("closed").createDirectories()
        closed.setPosixFilePermissions(emptySet())

        // when
        val outcome =
            try {
                ContractExporter.build(listOf(sources(THING), work), base = null)
            } finally {
                closed.setPosixFilePermissions(PosixFilePermissions.fromString("rwx------"))
            }

        // then
        assertThat(outcome).isInstanceOf(Outcome.Nok::class.java)
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location} ${it.message}" }).containsExactly(
            "RIALTO-E005 closed The directory cannot be read: Permission denied",
        )
    }

    @Test
    fun `sources that overlap give each file once`() {
        // given
        val file = sources(THING)
        val sources = listOf(file.parent, file, work.resolve("src/../src/Types.kt"))

        // when
        val outcome = ContractExporter.export(sources, null, work.resolve("thing.rialto.yaml"))

        // then
        assertThat(outcome.diagnostics).isEmpty()
        assertThat(outcome.valueOrFail().types.keys).containsExactly("Thing")
    }

    @Test
    fun `the types follow the files in the order of their paths as text, a capital before a small letter`() {
        // given
        val directory = work.resolve("ordered").createDirectories()
        directory.resolve("a.kt").writeText("$IMPORT@ValueObject\ndata class Second(val x: Int)\n")
        directory.resolve("B.kt").writeText("$IMPORT@ValueObject\ndata class First(val x: Int)\n")

        // when
        val outcome = ContractExporter.build(listOf(directory), base = null)

        // then
        assertThat(
            outcome
                .valueOrFail()
                .contract.types.keys,
        ).containsExactly("First", "Second")
    }

    @Test
    fun `a base that cannot be read or does not fit the schema stops the export`() {
        // given
        val missing = work.resolve("missing.rialto.yaml")
        val invalid = work.resolve("invalid.rialto.yaml").apply { writeText("rialto: '1.0.0'\n") }

        // when
        val unread = ContractExporter.export(listOf(sources(THING)), missing, work.resolve("a.rialto.yaml"))
        val unfit = ContractExporter.export(listOf(sources(THING)), invalid, work.resolve("b.rialto.yaml"))

        // then
        assertThat(unread.diagnostics.map { it.id }).containsExactly("RIALTO-K001")
        assertThat(unfit.diagnostics.map { it.id }).containsExactly("RIALTO-K002")
        assertThat(work.resolve("a.rialto.yaml").exists()).isFalse()
    }

    @Test
    fun `a projection of a type of the base whose source is unknown is left to the validation`() {
        // given: the base is judged after the export, so its projection may name a source that no one declares
        val base = base("base.rialto.yaml")
        base.appendText("types:\n  Broken: {kind: projection, source: Missing, properties: [x]}\n")
        val view = "@Projection(source = Broken::class)\ndata class BrokenView(val x: Int)"

        // when
        val outcome = ContractExporter.export(listOf(sources(view)), base, work.resolve("out.rialto.yaml"))

        // then: the export cannot tell the properties of the projection, and reports nothing about them itself
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message}" })
            .containsExactly("RIALTO-K004 Unknown type 'Missing'")
    }

    @Test
    fun `the base is kept as it is written, with its extension keys at every depth and its keys in their order`() {
        // given: extension keys in `info`, a type and a property, which the model does not hold (K1.8)
        val base = work.resolve("base.rialto.yaml")
        base.writeText(EXTENDED)
        val output = work.resolve("out/shipment.rialto.yaml")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING_WITH_SHAPE)), base, output)

        // then: the exported type joins those of the base, and the shapes come where the model writes them
        assertThat(outcome.diagnostics).isEmpty()
        assertThat(output.readText()).isEqualTo(EXTENDED_EXPORT)
        assertThat(ContractValidator.validate(output).valueOrFail().contract).isEqualTo(outcome.valueOrFail())
    }

    @Test
    fun `a section the base lacks comes after what the model writes before it`() {
        // given: a base without types, with an extension key at the end
        val base = base("base.rialto.yaml")
        base.appendText("x-acme-last: true\n")
        val output = work.resolve("out/shipment.rialto.yaml")

        // when
        ContractExporter.export(listOf(sources(THING)), base, output)

        // then
        assertThat(output.readLines().filterNot { it.startsWith(" ") })
            .containsExactly("rialto: 1.0.0", "info:", "types:", "x-acme-last: true")
    }

    @Test
    fun `the pins of the base go into the lock of the output, which names the output (K4)`() {
        // given
        val base = base("base/base.rialto.yaml")
        pin(base)
        val output = work.resolve("out/shipment.rialto.yaml")

        // when: offline, so the validation leaves the lock as the export wrote it
        ContractExporter.export(listOf(sources(THING)), base, output, RemoteReads(RemoteMode.OFFLINE))

        // then: the lock reads as the output's own
        assertThat(RialtoLock.of(output).read().sources).containsEntry(URL, HASH)
    }

    @Test
    fun `an output that would share the lock of the base is refused, and the lock stays that of the base (K4_7)`() {
        // given: the names of the output and the base differ in their extension only, so both have one lock
        val base = base("base.rialto.yaml")
        val output = work.resolve("base.rialto.json")
        pin(base)

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base, output, RemoteReads(RemoteMode.OFFLINE))

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it is the lock of base.rialto.yaml",
        )
        assertThat(RialtoLock.of(base).read().sources).containsEntry(URL, HASH)
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `the lock of another contract next to the output is left alone (K4_7)`() {
        // given: shipment.yaml and shipment.rialto.yaml both have the lock shipment.rialto.lock
        val neighbour = work.resolve("shipment.rialto.yaml")
        pin(neighbour)
        val output = work.resolve("shipment.yaml")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base = null, output)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it belongs to shipment.rialto.yaml",
        )
        assertThat(RialtoLock.of(neighbour).read().sources).containsEntry(URL, HASH)
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `the lock of another contract next to the rejected file is left alone, and nothing is written (K4_7)`() {
        // given: the rejected file of thing.rialto.yaml has the lock of thing.rejected.json
        val neighbour = work.resolve("thing.rejected.json")
        pin(neighbour)
        val output = work.resolve("thing.rialto.yaml")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base = null, output)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it belongs to thing.rejected.json",
        )
        assertThat(RialtoLock.of(neighbour).read().sources).containsEntry(URL, HASH)
        assertThat(output.exists()).isFalse()
        assertThat(work.resolve("thing.rejected.rialto.yaml").exists()).isFalse()
    }

    @Test
    fun `a lock next to the rejected file that names no contract is reported, and stays (K4_7)`() {
        // given: it may be the lock of thing.rejected.json
        val lock = work.resolve("thing.rejected.rialto.lock").apply { writeText("sources:\n  '$URL': '$HASH'\n") }
        val output = work.resolve("thing.yaml")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base = null, output)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it names no contract",
        )
        assertThat(lock.exists()).isTrue()
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `an output that shares an empty lock that names the base is reported, as it could not read that lock (K4_7)`() {
        // given
        val base = base("base.rialto.yaml")
        RialtoLock.of(base).file.writeText("contract: base.rialto.yaml\nsources: {}\n")
        val output = work.resolve("base.rialto.json")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base, output)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it belongs to base.rialto.yaml",
        )
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `a lock without pins that the base shares with the rejected file stays`() {
        // given: thing.rejected.json and the rejected file of thing.yaml both have the lock thing.rejected.rialto.lock
        val base = work.resolve("thing.rejected.json")
        base.writeText("""{"rialto": "1.0.0", "info": {"name": "thing", "version": "1.0.0"}}""")
        val lock = RialtoLock.of(base).file.apply { writeText("sources: {}\n") }

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base, work.resolve("thing.yaml"))

        // then
        assertThat(outcome.diagnostics).isEmpty()
        assertThat(lock.exists()).isTrue()
    }

    @Test
    fun `a lock of a newer version next to the rejected file stays`() {
        // given: it pins what the export pins, which is nothing, so nothing has to be written
        val output = work.resolve("thing.yaml")
        val lock = work.resolve("thing.rejected.rialto.lock")
        val content = "contract: thing.rejected.yaml\nsources: {}\ngenerators: {jvm: 1.0.0}\n"
        lock.writeText(content)

        // when
        ContractExporter.export(listOf(sources(THING)), base = null, output).valueOrFail()

        // then
        assertThat(lock.readText()).isEqualTo(content)
    }

    @Test
    fun `an output that would share an empty lock with the base needs none`() {
        // given
        val base = base("base.rialto.yaml")
        val output = work.resolve("base.rialto.json")

        // when
        ContractExporter.export(listOf(sources(THING)), base, output).valueOrFail()

        // then
        assertThat(work.listDirectoryEntries("base*"))
            .containsExactlyInAnyOrder(base, output, ContractExporter.typeIndexOf(output))
    }

    @Test
    fun `a lock of the base that cannot be read is reported`() {
        // given
        val base = base("base/base.rialto.yaml")
        RialtoLock.of(base).file.writeText("- not a mapping\n")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base, work.resolve("out/x.rialto.yaml"))

        // then: at the base, before anything is written
        val lock = RialtoLock.of(base).file
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location.file.fileName} ${it.message}" })
            .containsExactly("RIALTO-K010 base.rialto.yaml Cannot read the lock $lock: not a mapping")
        assertThat(work.resolve("out/x.rialto.yaml").exists()).isFalse()
    }

    @Test
    fun `a lock next to the output that cannot be read is reported, and it and the earlier output stay`() {
        // given
        val base = base("base/base.rialto.yaml")
        pin(base)
        val output = work.resolve("out/shipment.rialto.yaml")
        output.parent.createDirectories()
        val lock = RialtoLock.of(output).file.apply { writeText("- not a mapping\n") }
        output.writeText("# earlier\n")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base, output, RemoteReads(RemoteMode.OFFLINE))

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: not a mapping",
        )
        assertThat(lock.readText()).isEqualTo("- not a mapping\n")
        assertThat(output.readText()).isEqualTo("# earlier\n")
    }

    @Test
    fun `without a base, the lock an earlier export left next to the output is removed`() {
        // given
        val output = work.resolve("out/shipment.rialto.yaml")
        output.parent.createDirectories()
        pin(output)

        // when: offline, so the validation does not rewrite the lock itself
        ContractExporter.export(
            sources = listOf(sources(THING)),
            base = null,
            output = output,
            remote = RemoteReads(RemoteMode.OFFLINE),
        )

        // then
        assertThat(RialtoLock.of(output).file.exists()).isFalse()
    }

    @Test
    fun `a lock next to the output that cannot be written is reported at that lock`() {
        // given: a directory where the lock of the output goes
        val output = work.resolve("out/shipment.rialto.yaml")
        RialtoLock.of(output).file.createDirectories()

        // when
        val outcome =
            ContractExporter.export(
                sources = listOf(sources(THING)),
                base = null,
                output = output,
                remote = RemoteReads(RemoteMode.OFFLINE),
            )

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message} ${it.location.file.fileName}" })
            .contains("RIALTO-K010 The lock of the output cannot be written: it is a directory shipment.rialto.lock")
    }

    @Test
    fun `a remote source of the base is pinned in the lock of the base, and the output takes that pin (K4)`() {
        // given: a base with a remote source and no lock
        val base = remoteBase()
        val output = work.resolve("out/shipment.rialto.yaml")

        // when
        val outcome = ContractExporter.export(listOf(sources(THING)), base, output, RemoteReads(access = access))

        // then: fetched once, for the base; the output reads what the base pins
        assertThat(outcome.diagnostics.filter { it.severity == Severity.ERROR }).isEmpty()
        assertThat(output.readText()).contains("path: $URL")
        assertThat(RialtoLock.of(base).read()).isNotEqualTo(RialtoLock.Content())
        assertThat(RialtoLock.of(output).read()).isEqualTo(RialtoLock.of(base).read())
        assertThat(fetched).isEqualTo(1)
    }

    @Test
    fun `a second export reads what the first pinned, also when the source has changed, and offline`() {
        // given: a first export, after which the source changes
        val base = remoteBase()
        val output = work.resolve("out/shipment.rialto.yaml")
        ContractExporter.export(listOf(sources(THING)), base, output, RemoteReads(access = access))
        val pinned = RialtoLock.of(base).read()
        served = "$OPENAPI "

        // when
        val again = ContractExporter.export(listOf(sources(THING)), base, output, RemoteReads(access = access))
        served = null
        val offline =
            ContractExporter.export(
                sources = listOf(sources(THING)),
                base = base,
                output = output,
                remote = RemoteReads(RemoteMode.OFFLINE, access),
            )

        // then: nothing is fetched again, and no pin is replaced
        assertThat(again).isInstanceOf(Outcome.Ok::class.java)
        assertThat(offline).isInstanceOf(Outcome.Ok::class.java)
        assertThat(fetched).isEqualTo(1)
        assertThat(RialtoLock.of(base).read()).isEqualTo(pinned)
        assertThat(RialtoLock.of(output).read()).isEqualTo(pinned)
    }

    @Test
    fun `a remote source of the base that cannot be pinned stops the export before anything is written`() {
        // given: an output of an earlier export with its lock, and a base without a pin that cannot fetch one
        val base = remoteBase()
        val output = work.resolve("out/shipment.rialto.yaml")
        output.parent.createDirectories()
        output.writeText("earlier")
        pin(output)

        // when
        val offline =
            ContractExporter.export(
                sources = listOf(sources(THING)),
                base = base,
                output = output,
                remote = RemoteReads(RemoteMode.OFFLINE, access),
            )

        served = null
        val unreachable = ContractExporter.export(listOf(sources(THING)), base, output, RemoteReads(access = access))

        // then: reported at the source of the base
        assertThat(offline.diagnostics.map { "${it.id} ${it.location.file.fileName}:${it.location.line}" })
            .containsExactly("RIALTO-S003 base.rialto.yaml:4")
        assertThat(unreachable.diagnostics.map { it.id }).containsExactly("RIALTO-S003")
        assertThat(output.readText()).isEqualTo("earlier")
        assertThat(RialtoLock.of(output).read().sources).containsEntry(URL, HASH)
        assertThat(RialtoLock.of(base).file.exists()).isFalse()
    }

    @Test
    fun `an update pins what a remote source of the base holds now, and fetches it once`() {
        // given: a first export, after which the source changes
        val base = remoteBase()
        val output = work.resolve("out/shipment.rialto.yaml")
        ContractExporter.export(listOf(sources(THING)), base, output, RemoteReads(access = access))
        val before = RialtoLock.of(base).read()
        served = "$OPENAPI "

        // when
        val outcome =
            ContractExporter.export(
                sources = listOf(sources(THING)),
                base = base,
                output = output,
                remote = RemoteReads(RemoteMode.UPDATE, access),
            )

        // then
        assertThat(outcome).isInstanceOf(Outcome.Ok::class.java)
        assertThat(fetched).isEqualTo(2)
        assertThat(RialtoLock.of(base).read()).isNotEqualTo(before)
        assertThat(RialtoLock.of(output).read()).isEqualTo(RialtoLock.of(base).read())
    }

    /**
     * Runs [block] on a thread with a stack of [SMALL_STACK] bytes and returns its result.
     *
     * The small stack makes a deep descent overflow on any JVM, whatever its default stack size.
     */
    private fun <T> onSmallStack(block: () -> T): T {
        val task = FutureTask(block)
        Thread(null, task, "small-stack", SMALL_STACK).apply { start() }.join()
        return task.get()
    }

    /** Returns the line of the source that [location] points at. */
    private fun lineAt(location: Location): String {
        val line = requireNotNull(location.line) { "$location has no line" }
        return location.file.readLines()[line - 1]
    }

    private fun sources(kotlin: String): Path {
        val file = work.resolve("src/Types.kt")
        file.parent.createDirectories()
        file.writeText("package example\n\nimport dev.buijs.rialto.annotations.*\nimport java.util.UUID\n\n$kotlin\n")
        return file
    }

    /** Writes a base with the remote source [URL] and no lock, and returns its path. */
    private fun remoteBase(): Path {
        val base = base("base/base.rialto.yaml")
        base.appendText("sources:\n  api: {kind: openapi, path: '$URL', version: 1.0.0, status: current}\n")
        return base
    }

    /** Writes a lock for [contract] that pins the remote source [URL] to [HASH]. */
    private fun pin(contract: Path) =
        RialtoLock.of(contract).file.writeText("contract: ${contract.name}\nsources:\n  \"$URL\": \"$HASH\"\n")

    private fun base(name: String): Path {
        val base = work.resolve(name)
        base.parent.createDirectories()
        base.writeText("rialto: '1.0.0'\ninfo: {name: shipment, version: 1.0.0}\n")
        return base
    }

    companion object {
        private const val IMPORT = "package example\n\nimport dev.buijs.rialto.annotations.*\n\n"
        private const val SQL = "CREATE TABLE parcel (id INT);"
        private const val THING = "@Entity\ndata class Thing(@Identity val id: UUID)"

        /** A union of an entity and a value, which the validation rejects (`RIALTO-P002`). */
        private const val MIXED =
            "@Union(\"kind\")\nsealed interface Mix\n$THING : Mix\ndata class Other(val x: String) : Mix"
        private const val NEW_THING = "@Shape(source = Thing::class)\ndata class NewThing(val id: UUID)"
        private const val THING_WITH_SHAPE = "$THING\n\n$NEW_THING"

        /** A base with `x-` extension keys at the top, in `info`, in a type and in a property. */
        private val EXTENDED =
            """
            x-acme-top: {a: 1}
            rialto: '1.0.0'
            info: {name: shipment, version: 1.0.0, x-acme-owner: logistics}
            types:
              Money:
                kind: value
                x-acme-table: money
                properties:
                  amount: {type: int32, x-acme-column: amt}
            x-acme-last: true
            """.trimIndent() + "\n"

        /** The output of exporting [THING_WITH_SHAPE] onto [EXTENDED], with every extension key kept in place. */
        private val EXTENDED_EXPORT =
            """
            x-acme-top:
              a: 1
            rialto: 1.0.0
            info:
              name: shipment
              version: 1.0.0
              x-acme-owner: logistics
            types:
              Money:
                kind: value
                x-acme-table: money
                properties:
                  amount:
                    type: int32
                    x-acme-column: amt
              Thing:
                identity:
                - id
                aggregateRoot: false
                properties:
                  id:
                    type: uuid
                    nullable: false
                kind: entity
            shapes:
              NewThing:
                source: Thing
                partial: false
                properties:
                  id:
                    role: caller
            x-acme-last: true
            """.trimIndent() + "\n"
        private const val URL = "https://example.com/openapi.json"
        private const val HASH = "0000000000000000000000000000000000000000000000000000000000000000"
        private const val OPENAPI_INFO = """{"title": "api", "version": "1.0.0"}"""
        private const val OPENAPI = """{"openapi": "3.0.3", "info": $OPENAPI_INFO, "paths": {}}"""

        /** A nesting depth that overflows the stack of any JVM thread, at a few frames per level. */
        private const val DEEP = 200_000

        /** A number of operands that overflows a stack of [SMALL_STACK] bytes, at a few frames per operand. */
        private const val OPERANDS = 4_000
        private const val SMALL_STACK = 256L * 1024
    }
}
