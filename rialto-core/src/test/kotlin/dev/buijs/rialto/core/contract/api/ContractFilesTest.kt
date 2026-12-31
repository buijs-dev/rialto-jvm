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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.valueOrFail
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.sources.api.RemoteSources
import dev.buijs.rialto.core.utilities.Glob
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Tests `include`, the merge of fragments and the bundled form of a contract over several files (K5). */
class ContractFilesTest {
    @TempDir
    lateinit var work: Path

    private val contract: Path get() = work.resolve("contract.rialto.yaml")

    /** Writes [text] to the root, and the [files] by their path relative to the directory of the root. */
    private fun write(
        text: String,
        files: Map<String, String> = emptyMap(),
    ) {
        contract.writeText(text)
        files.forEach { (name, content) ->
            work.resolve(name).also { it.parent.createDirectories() }.writeText(content)
        }
    }

    private fun validate() = ContractValidator.validate(contract).diagnostics

    /** Validates the contract and returns the code, file (relative to [work]), pointer and line of each finding. */
    private fun findings() =
        validate().map {
            listOf(
                it.code.id,
                work.relativize(it.location.file).joinToString("/"),
                it.location.pointer,
                it.location.line,
            )
        }

    @Test
    fun `merges keyed sections and mappings from every fragment, in path order`() {
        // given
        write(
            "${ROOT}include: [\"parts/**/*.rialto.yaml\"]\n",
            mapOf(
                "parts/a.rialto.yaml" to "$FRAGMENT$THING",
                "parts/deeper/b.rialto.yaml" to
                    "${FRAGMENT}types:\n  Size: {kind: enum, members: [small]}\n" +
                    "mappings:\n  - {source: Thing, target: Thing, direction: toTarget, properties: {id: {source: id}}}\n",
                "parts/c.rialto.yaml" to
                    "${FRAGMENT}mappings:\n  - {source: Thing, target: Thing, direction: both, properties: {id: {source: id}}}\n",
                "parts/ignored.yaml" to "not: [a fragment\n",
            ),
        )

        // when
        val read = ContractFiles.read(contract)

        // then
        assertThat(read.diagnostics).isEmpty()
        val document = read.valueOrFail()
        val sections =
            document.root
                .propertyNames()
                .asSequence()
                .toList()
        assertThat(sections).containsExactly("rialto", "info", "types", "mappings")
        val types =
            document.root
                .path("types")
                .propertyNames()
                .asSequence()
                .toList()
        assertThat(types).containsExactly("Thing", "Size")
        // parts/c sorts before parts/deeper/b.
        val directions =
            document.root
                .path("mappings")
                .values()
                .map { it.path("direction").asString() }
        assertThat(directions).containsExactly("both", "toTarget")
        val mapping = document.locate("/mappings/1/direction")
        assertThat(mapping.file.fileName.toString()).isEqualTo("b.rialto.yaml")
        assertThat(mapping.line).isEqualTo(5)
        assertThat(document.locate("/types/Size").file).hasFileName("b.rialto.yaml")
        assertThat(document.locate("/info").file).isEqualTo(contract)
        assertThat(ContractValidator.validate(contract)).isInstanceOf(Outcome.Ok::class.java)
    }

    @Test
    fun `lists its fragments for build tools, and none without include or when the root cannot be read`() {
        // given
        write(
            "${ROOT}include: [parts/*.yaml]\n",
            mapOf(
                "parts/b.yaml" to FRAGMENT,
                "parts/a.yaml" to FRAGMENT,
            ),
        )

        // when
        val fragments = ContractFiles.fragments(contract).map { it.fileName.toString() }

        // then
        assertThat(fragments).containsExactly("a.yaml", "b.yaml")

        // given
        write(ROOT)

        // expect
        assertThat(ContractFiles.fragments(contract)).isEmpty()

        // given
        write("include: [")

        // expect
        assertThat(ContractFiles.fragments(contract)).isEmpty()
    }

    @Test
    fun `a root without include is read as it is`() {
        // given
        write("$ROOT$THING")

        // when
        val document = ContractFiles.read(contract).valueOrFail()

        // then
        assertThat(document.locate("/types/Thing").line).isEqualTo(4)
        assertThat(document.locate("/types/Thing").column).isEqualTo(3)
    }

    @ParameterizedTest(name = "include: {0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "\"parts/*.yaml\"   | /include",
            "[]                | /include",
            "[42]              | /include/0",
            "[a.yaml, a.yaml]  | /include",
        ],
    )
    fun `an include that does not conform to the JSON Schema is RIALTO-K002`(
        include: String,
        pointer: String,
    ) {
        // given
        write("${ROOT}include: $include\n", mapOf("a.yaml" to "$FRAGMENT$THING"))

        // expect
        assertThat(findings().map { it[0] to it[2] }).containsExactly("RIALTO-K002" to pointer)
    }

    @Test
    fun `a path that matches no file is RIALTO-K007, at its entry`() {
        // given
        write(
            "${ROOT}include: [parts/*.yaml, missing/*.yaml, \"**/none.yaml\"]\n",
            mapOf("parts/a.yaml" to "$FRAGMENT$THING"),
        )

        // expect
        assertThat(findings()).containsExactly(
            listOf("RIALTO-K007", "contract.rialto.yaml", "/include/1", 3),
            listOf("RIALTO-K007", "contract.rialto.yaml", "/include/2", 3),
        )
    }

    @Test
    fun `an include reads no directory its patterns cannot match, and one it cannot read is RIALTO-K007`() {
        // given
        write(
            "${ROOT}include: [a.yaml, parts/*.yaml, \"n*/parts/*.yaml\"]\n",
            mapOf(
                "a.yaml" to "$FRAGMENT$THING",
                "parts/b.yaml" to FRAGMENT,
                "nested/parts/c.yaml" to FRAGMENT,
                "parts/private/d.yaml" to FRAGMENT,
                "private/e.yaml" to FRAGMENT,
            ),
        )
        val directories = listOf("parts/private", "private").map { work.resolve(it).toFile() }
        try {
            directories.forEach { assumeTrue(it.setReadable(false) && !it.canRead()) }

            // expect
            assertThat(findings()).isEmpty()

            // given
            write("${ROOT}include: [a.yaml, \"parts/**/*.yaml\"]\n")

            // when
            val finding = validate().single()

            // then
            assertThat(finding.code).isEqualTo(Code.INCLUDE_NO_MATCH)
            assertThat(finding.location.pointer).isEqualTo("/include/1")
            assertThat(finding.message)
                .isEqualTo("include 'parts/**/*.yaml' cannot be read: parts/private: Permission denied")
            assertThat(ContractFiles.fragments(contract).map { it.fileName.toString() }).containsExactly("a.yaml")
        } finally {
            directories.forEach { it.setReadable(true) }
        }
    }

    @Test
    fun `an include or a source that is no path on this file system is a finding, and no input`() {
        // given
        write(
            "${ROOT}sources:\n" +
                "  api: {kind: openapi, path: \"a\\0.json\", version: 1.0.0, status: current}\n" +
                "  db: {kind: sql, path: \"a\\0/*.sql\", dialect: postgresql}\n",
        )

        // expect
        assertThat(validate().map { "${it.code.id} ${it.location.pointer} ${it.message}" }).containsExactly(
            "RIALTO-S001 /sources/api/path Source 'api' cannot be read: $NUL",
            "RIALTO-S001 /sources/db/path Source 'db' cannot be read: $NUL",
        )
        assertThat(ContractFiles.inputs(contract).map { it.fileName.toString() })
            .containsExactly("contract.rialto.yaml", "contract.rialto.lock")

        // when: bundling without validation leaves such a path as it is written
        val output = work.resolve("out/bundled.json")
        val bundled = ContractFiles.bundle(contract, output)

        // then
        assertThat(bundled.diagnostics).isEmpty()
        assertThat(LocatedDocument.read(output).at("/sources/api/path")?.asString()).isEqualTo("a\u0000.json")

        // given
        write("${ROOT}include: [\"a\\0.yaml\", \"*/a\\0.yaml\"]\n", mapOf("parts/a.yaml" to FRAGMENT))

        // expect
        assertThat(validate().map { "${it.code.id} ${it.location.pointer}" })
            .containsExactly("RIALTO-K007 /include/0", "RIALTO-K007 /include/1")
        assertThat(validate()).allMatch { it.message.endsWith("cannot be read: $NUL") }
        assertThat(ContractFiles.fragments(contract)).isEmpty()
    }

    @Test
    fun `a file that two patterns write differently is read once`() {
        // given
        write(
            "${ROOT}include: [./parts/a.yaml, parts/../parts/*.yaml, \"parts/**\"]\n",
            mapOf("parts/a.yaml" to "$FRAGMENT$THING"),
        )

        // expect
        assertThat(findings()).isEmpty()
        assertThat(ContractFiles.fragments(contract)).containsExactly(work.resolve("parts/a.yaml"))
    }

    @Test
    fun `a final double star includes every file below its directory`() {
        // given
        write(
            "${ROOT}include: [\"parts/**\"]\n",
            mapOf(
                "parts/a.yaml" to "$FRAGMENT$THING",
                "parts/x/b.yaml" to "${FRAGMENT}navigation: {home: Home}\n",
            ),
        )

        // when
        val fragments = ContractFiles.fragments(contract).map { work.relativize(it).joinToString("/") }

        // then
        assertThat(fragments).containsExactly("parts/a.yaml", "parts/x/b.yaml")
    }

    @Test
    fun `the root never includes itself`() {
        // given
        write("${ROOT}include: [\"*.yaml\"]\n")

        // expect
        assertThat(findings().map { it[0] }).containsExactly("RIALTO-K007")
    }

    @Test
    fun `a fragment that declares info, sources or include is RIALTO-K008, once per key`() {
        // given
        write(
            "${ROOT}include: [parts/*.yaml]\n",
            mapOf(
                "parts/a.yaml" to
                    "${FRAGMENT}info: {name: y, version: 1.0.0}\n" +
                    "sources:\n  api: {kind: openapi, path: api.json}\n" +
                    "include: [other.yaml]\n$THING",
            ),
        )

        // expect
        assertThat(findings()).containsExactly(
            listOf("RIALTO-K008", "parts/a.yaml", "/info", 2),
            listOf("RIALTO-K008", "parts/a.yaml", "/sources", 3),
            listOf("RIALTO-K008", "parts/a.yaml", "/include", 5),
        )
    }

    @Test
    fun `a bundle that include matches is RIALTO-K008, with where to write it instead`() {
        // given
        write(
            "${ROOT}include: ['**/*.rialto.yaml']\n",
            mapOf("build/bundled.rialto.yaml" to ROOT + THING, "a.rialto.yaml" to "${FRAGMENT}sources: {}\n"),
        )

        // when
        val hints = validate().associate { it.location.pointer to it.hint }

        // then
        assertThat(hints).containsOnlyKeys("/sources", "/info")
        assertThat(hints["/sources"]).isNull()
        assertThat(hints["/info"]).contains("write it where include does not match it")
    }

    @Test
    fun `a fragment or the root under a second name is read once`() {
        // given
        write(
            "${ROOT}include: ['*.yaml']\n",
            mapOf("a.yaml" to "$FRAGMENT$THING"),
        )
        Files.createSymbolicLink(work.resolve("b.yaml"), work.resolve("a.yaml"))
        Files.createSymbolicLink(work.resolve("c.yaml"), contract)

        // expect
        assertThat(findings()).isEmpty()
        assertThat(ContractFiles.fragments(contract)).containsExactly(work.resolve("a.yaml"))
    }

    @Test
    @Timeout(5)
    fun `a segment with many stars is matched at once`() {
        // given
        write("${ROOT}include: ['*a*a*a*a*a*a*c*b.yaml']\n", mapOf("a".repeat(180) + "b.yaml" to "$FRAGMENT$THING"))

        // expect
        assertThat(findings().map { it[0] }).containsExactly("RIALTO-K007")
    }

    @Test
    @Timeout(5)
    fun `a pattern with many double stars reads each directory a few times, not once per combination`() {
        // given: a fragment that is 18 directories deep
        val deep = (1..18).joinToString("/") { "d$it" }

        listOf("**/", "**/*/").map { it.repeat(8) }.forEach { stars ->
            write(
                "${ROOT}include: ['${stars}a.yaml', '${stars}missing.yaml']\n",
                mapOf("$deep/a.yaml" to "$FRAGMENT$THING"),
            )

            // expect
            assertThat(findings().map { "${it[0]} ${it[2]}" }).containsExactly("RIALTO-K007 /include/1")
        }
    }

    @Test
    fun `a section of the root with the wrong type is still reported, also when a fragment has that section`() {
        // given
        val mapping = "mappings:\n- {source: Thing, target: Thing, direction: both}\n"
        write(
            "${ROOT}types: 42\nmappings: none\ninclude: [parts/*.yaml]\n",
            mapOf("parts/a.yaml" to "$FRAGMENT$THING$mapping"),
        )

        // expect
        assertThat(findings()).containsExactly(
            listOf("RIALTO-K002", "contract.rialto.yaml", "/mappings", 4),
            listOf("RIALTO-K002", "contract.rialto.yaml", "/types", 3),
        )
    }

    @Test
    fun `a section that belongs in one file appears in two - RIALTO-K009, naming the first file`() {
        // given
        val navigation = "navigation: {home: Home}\n"
        write(
            "${ROOT}include: [parts/*.yaml]\n",
            mapOf(
                "parts/a.yaml" to "$FRAGMENT$navigation",
                "parts/b.yaml" to "$FRAGMENT$navigation",
            ),
        )

        // when
        val diagnostic = validate().single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.SECTION_TWICE)
        assertThat(diagnostic.message).contains("parts/a.yaml")
        assertThat(diagnostic.location.file).hasFileName("b.yaml")
        assertThat(diagnostic.location.pointer).isEqualTo("/navigation")

        // given
        write("$ROOT${navigation}include: [parts/a.yaml]\n")

        // expect
        assertThat(validate().single().message).contains("contract.rialto.yaml")
    }

    @Test
    fun `a name declared in two files is RIALTO-K005, in the later file`() {
        // given
        write("$ROOT${THING}include: [parts/*.yaml]\n", mapOf("parts/a.yaml" to "$FRAGMENT$THING"))

        // when
        val diagnostic = validate().single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.DUPLICATE_NAME)
        assertThat(diagnostic.message).isEqualTo("'Thing' is already declared under types in contract.rialto.yaml")
        assertThat(diagnostic.location.file).hasFileName("a.yaml")
        assertThat(diagnostic.location.pointer).isEqualTo("/types/Thing")
    }

    @Test
    fun `a fragment of another format version is RIALTO-K003, and one without a version too`() {
        // given
        write(
            "${ROOT}include: [parts/*.yaml]\n",
            mapOf("parts/a.yaml" to "rialto: \"2.0.0\"\n$THING", "parts/b.yaml" to THING),
        )

        // expect
        assertThat(findings()).containsExactly(
            listOf("RIALTO-K003", "parts/a.yaml", "/rialto", 1),
            listOf("RIALTO-K003", "parts/b.yaml", "/rialto", 1),
        )
        assertThat(validate().first().message).isEqualTo("Fragment has format '2.0.0', the root '1.0.0'")
    }

    @Test
    fun `a root of another format version is one RIALTO-K003, and its fragments are not checked`() {
        // given
        write(
            "rialto: \"2.0.0\"\ninfo: {name: test, version: 1.0.0}\ninclude: [parts/*.yaml]\n",
            mapOf("parts/a.yaml" to "rialto: \"2.0.0\"\nother: {}\n"),
        )

        // expect
        assertThat(findings()).containsExactly(listOf("RIALTO-K003", "contract.rialto.yaml", "/rialto", 1))
    }

    @Test
    fun `a fragment that does not conform to the JSON Schema is RIALTO-K002, in the fragment`() {
        // given
        write(
            "${ROOT}include: [parts/*.yaml]\n",
            mapOf("parts/a.yaml" to "${FRAGMENT}types:\n  Size: {kind: enum}\n"),
        )

        // expect
        assertThat(findings()).containsExactly(listOf("RIALTO-K002", "parts/a.yaml", "/types/Size", 3))
    }

    @Test
    fun `a fragment that cannot be read or is no mapping is RIALTO-K001`() {
        // given
        write(
            "${ROOT}include: [parts/*.yaml]\n",
            mapOf(
                "parts/a.yaml" to "types: [\n",
                "parts/b.yaml" to "- a\n",
            ),
        )

        // expect
        assertThat(findings().map { it[0] to it[1] }).containsExactly(
            "RIALTO-K001" to "parts/a.yaml",
            "RIALTO-K001" to "parts/b.yaml",
        )
    }

    @Test
    fun `a finding of a later check names the fragment it is in (K5_5)`() {
        // given
        write(
            "${ROOT}include: [parts/*.yaml]\n",
            mapOf(
                "parts/a.yaml" to
                    "${FRAGMENT}types:\n  A: {kind: value, properties: {b: {type: Missing}}}\n",
            ),
        )

        // expect
        assertThat(findings()).containsExactly(listOf("RIALTO-K004", "parts/a.yaml", "/types/A/properties/b/type", 3))
    }

    @Test
    fun `bundle writes the bundled form, with local source paths relative to the new place`() {
        // given
        work.resolve("api.json").writeText("""{"openapi": "3.1.0", "components": {"schemas": {}}}""")
        write(
            ROOT +
                "sources:\n" +
                "  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}\n" +
                "  remote: {kind: openapi, path: \"https://x.example/api.json\",\n" +
                "    version: 1.0.0, status: current}\n" +
                "include: [parts/*.yaml]\n",
            mapOf("parts/a.yaml" to "$FRAGMENT$THING"),
        )
        val output = work.resolve("out/deeper/bundled.rialto.yaml")

        // when
        val outcome = ContractFiles.bundle(contract, output)

        // then
        assertThat(outcome).isEqualTo(Outcome.Ok(output))
        val bundled = LocatedDocument.read(output).root
        assertThat(bundled.has("include")).isFalse()
        val types =
            bundled
                .path("types")
                .propertyNames()
                .asSequence()
                .toList()
        assertThat(types).containsExactly("Thing")
        assertThat(bundled.at("/sources/api/path").asString()).isEqualTo("../../api.json")
        assertThat(bundled.at("/sources/remote/path").asString()).isEqualTo("https://x.example/api.json")
    }

    @Test
    fun `bundle writes JSON to a file whose name ends in json, so it reads back the same`() {
        // given
        write("$ROOT$THING")
        val output = work.resolve("copy.rialto.json")

        // when
        val outcome = ContractFiles.bundle(contract, output)

        // then
        assertThat(outcome).isEqualTo(Outcome.Ok(output))
        assertThat(output.readText()).startsWith("{")
        assertThat(LocatedDocument.read(output).root).isEqualTo(LocatedDocument.read(contract).root)
        assertThat(ContractValidator.validate(output)).isInstanceOf(Outcome.Ok::class.java)
    }

    @Test
    fun `bundle keeps a text that YAML would read as a number (K5_1)`() {
        // given: the bundle of an earlier run, which is replaced
        work.resolve("copy.rialto.yaml").writeText("rialto: old\n")
        write("${ROOT}types:\n  Code: {kind: enum, members: ['0x1F', '0o14', '.Inf', '.NaN', a]}\n")
        val output = work.resolve("copy.rialto.yaml")

        // when
        val outcome = ContractFiles.bundle(contract, output)

        // then
        assertThat(outcome).isEqualTo(Outcome.Ok(output))
        assertThat(LocatedDocument.read(output).root).isEqualTo(LocatedDocument.read(contract).root)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "contract.rialto.yaml",
            "parts/../contract.rialto.yaml",
            "parts/a.yaml",
            "api.json",
            "link.yaml",
        ],
    )
    fun `bundle does not write over the contract or a file it is made of`(name: String) {
        // given
        work.resolve("api.json").writeText("""{"openapi": "3.1.0", "components": {"schemas": {}}}""")
        write(
            "$ROOT# A comment.\nsources: {api: {kind: openapi, path: api.json, version: 1.0.0, status: current}}\n" +
                "include: [parts/*.yaml]\n",
            mapOf("parts/a.yaml" to "$FRAGMENT$THING"),
        )
        Files.createSymbolicLink(work.resolve("link.yaml"), contract)
        val output = work.resolve(name)
        val before = output.readText()

        // expect
        assertThatThrownBy { ContractFiles.bundle(contract, output) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("is read for this contract")
        assertThat(output.readText()).isEqualTo(before)
    }

    @Test
    fun `two outputs that are the same file are refused, and two others are not`() {
        // given
        val output = work.resolve("out.yaml")
        val link = Files.createSymbolicLink(work.resolve("link.yaml"), output)

        // expect: also with an input that is a link to itself, which no output can be
        val loop = Files.createSymbolicLink(work.resolve("loop"), Path.of("loop"))
        ContractFiles.refuseInput(files = listOf(loop), outputs = listOf(output, work.resolve("missing/out.yaml")))
        assertThatThrownBy { ContractFiles.refuseInput(files = emptyList(), outputs = listOf(output, link)) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("link.yaml is the same file as out.yaml")
    }

    @Test
    fun `bundle does not write a lock over a source, also through a link`() {
        listOf("out.rialto.lock", "schema.sql").forEach { name ->
            // given: the lock of out.yaml is out.rialto.lock, which is the source or a link to it
            val lock = work.resolve("out.rialto.lock").apply { deleteIfExists() }
            val source = work.resolve(name).apply { writeText("CREATE TABLE parcel (id INT);") }
            write(ROOT + "sources: {db: {kind: sql, path: $name, dialect: postgresql}}\n")
            if (lock != source) {
                Files.createSymbolicLink(lock, source)
            }

            // expect
            assertThatThrownBy { ContractFiles.bundle(contract, work.resolve("out.yaml")) }
                .isInstanceOf(FileSystemException::class.java)
                .hasMessageContaining("out.rialto.lock is read for this contract")
            assertThat(source.readText()).isEqualTo("CREATE TABLE parcel (id INT);")
            assertThat(lock.exists()).isTrue()
            assertThat(work.resolve("out.yaml").exists()).isFalse()
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["contract.rialto.yaml", "parts/a.yaml", "api.json"])
    fun `bundle does not write over its input through more links than the system follows`(name: String) {
        // given: macOS follows 32 links, a write 40
        work.resolve("api.json").writeText("""{"openapi": "3.1.0", "components": {"schemas": {}}}""")
        write(
            "$ROOT# A comment.\nsources: {api: {kind: openapi, path: api.json, version: 1.0.0, status: current}}\n" +
                "include: [parts/*.yaml]\n",
            mapOf("parts/a.yaml" to "$FRAGMENT$THING"),
        )
        val input = work.resolve(name)
        val before = input.readText()

        // expect
        assertThatThrownBy { ContractFiles.bundle(contract, chain(links = 40, target = input)) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("is read for this contract")
        assertThat(input.readText()).isEqualTo(before)
    }

    @Test
    fun `bundle writes nothing through too many links, and writes the new file a link names`() {
        // given
        write("$ROOT$THING")
        val target = work.resolve("bundled.rialto.yaml")
        val tooLong = chain(links = 41, target = target)

        // expect
        assertThatThrownBy { ContractFiles.bundle(contract, tooLong) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("Too many levels of symbolic links")
        assertThat(target.exists()).isFalse()

        // when: a link to a file that does not exist yet
        val outcome = ContractFiles.bundle(contract, work.resolve("link1.yaml"))

        // then
        assertThat(outcome).isInstanceOf(Outcome.Ok::class.java)
        assertThat(LocatedDocument.read(target).root).isEqualTo(LocatedDocument.read(contract).root)
    }

    @Test
    fun `bundle keeps the path of a source that is its own directory valid (K5_6)`() {
        // given
        write("${ROOT}sources: {db: {kind: sql, path: ., dialect: postgresql}}\n$THING")
        val output = work.resolve("bundled.rialto.yaml")

        // when
        ContractFiles.bundle(contract, output)

        // then: the schema refuses an empty path, and bundle checks it before it writes
        val path = LocatedDocument.read(output).root.at("/sources/db/path")
        assertThat(path.asString()).isEqualTo(".")
        assertThat(ContractFiles.bundle(output, work.resolve("again.rialto.yaml"))).isInstanceOf(Outcome.Ok::class.java)
    }

    @Test
    fun `a bundle among the migrations it reads gives them the same order (K5_1)`() {
        // given: from db/a, z.sql is ../z.sql, which sorts before b.sql
        write(
            "${ROOT}sources: {db: {kind: sql, path: 'db/**/*.sql', dialect: postgresql}}\n$THING" +
                "storage:\n  Thing: {table: 'db#thing', columns: {id: public_id}}\n",
            mapOf(
                "db/a/b.sql" to "CREATE TABLE thing (id UUID PRIMARY KEY);",
                "db/z.sql" to "ALTER TABLE thing RENAME COLUMN id TO public_id;",
            ),
        )
        val output = work.resolve("db/a/bundled.rialto.yaml")

        // when
        val outcome = ContractValidator.bundle(contract, output)

        // then
        assertThat(outcome.diagnostics).isEmpty()
        assertThat(ContractValidator.validate(output).diagnostics).isEmpty()
    }

    @Test
    fun `bundle writes a contract without sources or include as it is`() {
        // given
        write("$ROOT$THING")
        val output = work.resolve("copy.rialto.yaml")

        // when
        val outcome = ContractFiles.bundle(contract, output)

        // then
        assertThat(outcome).isEqualTo(Outcome.Ok(output))
        assertThat(LocatedDocument.read(output).root).isEqualTo(LocatedDocument.read(contract).root)
    }

    @Test
    fun `bundle writes nothing for a bundled form of another version or not valid against the schema (K5_6)`() {
        // given
        val output = work.resolve("out.rialto.yaml")

        // when
        write("$ROOT${THING}bogus: 1\n")
        val invalid = ContractFiles.bundle(contract, output)
        write("$ROOT$THING".replace("rialto: \"1.0.0\"", "rialto: \"0.9.0\""))
        val version = ContractFiles.bundle(contract, output)

        // then
        assertThat(invalid).isInstanceOf(Outcome.Nok::class.java)
        assertThat(invalid.diagnostics.map { it.code }).containsExactly(Code.SCHEMA)
        assertThat(version).isInstanceOf(Outcome.Nok::class.java)
        assertThat(version.diagnostics.map { it.code }).containsExactly(Code.UNSUPPORTED_VERSION)
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `bundle writes nothing when it would share the lock of the contract (K4_7)`() {
        // given: contract.yaml and contract.rialto.yaml both have the lock contract.rialto.lock
        val lock = "contract: contract.rialto.yaml\nsources:\n  \"https://x.example/api.json\": \"${"0".repeat(64)}\"\n"
        write("$ROOT$THING", mapOf("contract.rialto.lock" to lock))
        val output = work.resolve("contract.yaml")

        // when
        val outcome = ContractFiles.bundle(contract, output)

        // then
        assertThat(outcome).isInstanceOf(Outcome.Nok::class.java)
        assertThat(outcome.diagnostics.map { it.code }).containsExactly(Code.LOCK_UNUSABLE)
        assertThat(output.exists()).isFalse()
        assertThat(work.resolve("contract.rialto.lock").readText()).isEqualTo(lock)
    }

    @Test
    fun `bundle writes nothing when the contract has errors or cannot be read`() {
        // given
        val output = work.resolve("out.rialto.yaml")
        write("${ROOT}include: [missing/*.yaml]\n")

        // when
        val noMatch = ContractFiles.bundle(contract, output)
        val unreadable = ContractFiles.bundle(work.resolve("missing.yaml"), output)

        // then
        assertThat(noMatch).isInstanceOf(Outcome.Nok::class.java)
        assertThat(noMatch.diagnostics.single().code).isEqualTo(Code.INCLUDE_NO_MATCH)
        assertThat(unreadable).isInstanceOf(Outcome.Nok::class.java)
        assertThat(unreadable.diagnostics.single().code).isEqualTo(Code.UNREADABLE)
        assertThat(output.exists()).isFalse()
    }

    @ParameterizedTest(name = "{0} matches {1}: {2}")
    @CsvSource(
        delimiter = '|',
        value = [
            "*.yaml         | a.yaml       | true",
            "*.yaml         | x/a.yaml     | false",
            "**/a.yaml      | a.yaml       | true",
            "**/a.yaml      | x/y/a.yaml   | true",
            "x/**           | x/a.yaml     | true",
            "x/**           | x/a/b.yaml   | true",
            "x/**           | y/a.yaml     | false",
            "**             | a/b.yaml     | true",
            "a/**/b/*.yaml  | a/b/c.yaml   | true",
            "x*             | x/a.yaml     | false",
            "a/*/c.yaml     | a/b/c.yaml   | true",
            "a/*/c.yaml     | a/c.yaml     | false",
            "**/b/**/c.yaml | a/b/b/c.yaml | true",
            "./a.yaml       | a.yaml       | true",
            "./x/./*.yaml   | x/a.yaml     | true",
            "x/../a.yaml    | a.yaml       | true",
            "*/./a.yaml     | x/a.yaml     | true",
            "*/../a.yaml    | a.yaml       | false",
            "x//a.yaml      | x/a.yaml     | true",
            "x/**/          | x/a.yaml     | false",
            "/*.yaml        | a.yaml       | false",
            "a.b.yaml       | aXb.yaml     | false",
            "a*b*c.yaml     | aXbYc.yaml   | true",
            "a*b*c.yaml     | abc.yaml     | true",
            "a*b*c.yaml     | aXbYb.yaml   | false",
            "a*b*c.yaml     | aXYc.yaml    | false",
            "*b*b.yaml      | ab.yaml      | false",
            "a*a.yaml       | a.yaml       | false",
            "a+b(c).yaml    | a+b(c).yaml  | true",
            "[ab].yaml      | a.yaml       | false",
        ],
    )
    fun `include patterns - star within a segment, double star over any number of segments, the rest literal`(
        pattern: String,
        path: String,
        matches: Boolean,
    ) {
        // given
        val file = work.resolve(path).also { it.parent.createDirectories() }
        file.writeText("")

        // expect
        assertThat(Glob.files(work, pattern)).isEqualTo(if (matches) listOf(file) else emptyList<Path>())
        assertThat(Glob.below(work, pattern)).isEqualTo(Glob.files(work, pattern))
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `a question mark is literal, and matches no other character`() {
        // given
        work.resolve("ab.yaml").writeText("")

        // expect
        assertThat(Glob.files(work, "a?.yaml")).isEmpty()
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a question mark is no path on Windows`() {
        // expect
        assertThatThrownBy { Glob.files(work, "a?.yaml") }.isInstanceOf(IOException::class.java)
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a backslash in a pattern does not lead back up on Windows`() {
        // given
        work.resolve("a.yaml").writeText("")
        val base = work.resolve("base")
        base.resolve("x").createDirectories()

        // expect
        assertThat(Glob.files(base, "*/..\\..\\a.yaml")).isEmpty()
        assertThat(Glob.below(base, "..\\a.yaml")).isEmpty()
    }

    @Test
    fun `the inputs of a build are the root, its lock, its fragments and its local sources`() {
        // given
        write(
            ROOT +
                "sources:\n" +
                "  api: {kind: openapi, path: api.json}\n" +
                "  remote: {kind: openapi, path: \"https://x.example/api.json\"}\n" +
                "  db: {kind: sql, path: \"db/*.sql\"}\n" +
                "  odd: {kind: sql}\n" +
                "include: [parts/*.yaml]\n",
            mapOf(
                "parts/a.yaml" to FRAGMENT,
                "api.json" to "{}",
                "db/V2__b.sql" to "",
                "db/V1__a.sql" to "",
            ),
        )

        // when
        val inputs = ContractFiles.inputs(contract).map { work.relativize(it.toAbsolutePath()).joinToString("/") }

        // then
        assertThat(inputs).containsExactly(
            "contract.rialto.yaml",
            "contract.rialto.lock",
            "parts/a.yaml",
            "api.json",
            "db/V1__a.sql",
            "db/V2__b.sql",
        )
    }

    @Test
    fun `what is no text in the sources or the include is no input, and a finding of an update and the validation`() {
        // given
        write(
            "${ROOT}sources: {api: {kind: openapi, path: 123}, db: {path: [a]}, x: 1}\ninclude: [42, parts/*.yaml]\n",
            mapOf("parts/a.yaml" to FRAGMENT),
        )

        // when
        val inputs = ContractFiles.inputs(contract).map { it.fileName.toString() }
        val changes = RemoteSources.update(contract)
        val codes = ContractValidator.validate(contract).diagnostics.map { it.code }

        // then
        assertThat(inputs).containsExactly("contract.rialto.yaml", "contract.rialto.lock", "a.yaml")
        assertThat(changes.diagnostics.map { it.code }).containsOnly(Code.SCHEMA)
        assertThat(codes).containsOnly(Code.SCHEMA)
    }

    @Test
    fun `a root that does not exist is its only input, and one that cannot be read comes with its lock`() {
        // expect
        assertThat(ContractFiles.inputs(contract)).containsExactly(contract)

        // given
        write("- a list\n")

        // expect
        assertThat(ContractFiles.inputs(contract)).containsExactly(contract, work.resolve("contract.rialto.lock"))
    }

    @Test
    fun `an include never reaches outside the root's directory`() {
        // given
        val root = work.resolve("root").createDirectories().resolve("contract.rialto.yaml")
        root.writeText("${ROOT}include: [../outside/*.yaml, ../outside/a.yaml, \"../**\", \"parts/*/../../../**\"]\n")
        root.resolveSibling("parts/x").createDirectories()
        val outside = work.resolve("outside").createDirectories()
        outside.resolve("a.yaml").writeText("$FRAGMENT$THING")
        val unread = outside.resolve("unread").createDirectories().toFile()
        try {
            assumeTrue(unread.setReadable(false) && !unread.canRead())

            // when
            val diagnostics = ContractValidator.validate(root).diagnostics

            // then: it does not search there either, or it would report the directory it cannot read
            assertThat(diagnostics).hasSize(4).allMatch { it.code == Code.INCLUDE_NO_MATCH }
            assertThat(diagnostics).allMatch { it.message.endsWith("matches no file") }
        } finally {
            unread.setReadable(true)
        }
    }

    @Test
    fun `mappings of the root come first, then those of the fragments`() {
        // given
        val mapping = "mappings:\n- {source: Thing, target: Thing, direction: both}\n"
        write(
            "$ROOT$THING${mapping}include: [parts/*.yaml]\n",
            mapOf("parts/a.yaml" to "$FRAGMENT$mapping"),
        )

        // when
        val read = ContractFiles.read(contract)

        // then
        assertThat(read.diagnostics).isEmpty()
        val document = read.valueOrFail()
        assertThat(document.root.path("mappings").size()).isEqualTo(2)
        assertThat(document.locate("/mappings/1").file).isEqualTo(work.resolve("parts/a.yaml"))
    }

    /** Returns the first of a chain of [links] symbolic links that ends at [target]. */
    private fun chain(
        links: Int,
        target: Path,
    ): Path =
        (1..links).fold(target) { next, number ->
            Files.createSymbolicLink(work.resolve("link$number.yaml"), next)
        }

    private companion object {
        /** The reason this platform gives for refusing a path with a NUL character, or empty when it accepts one. */
        val NUL: String =
            try {
                Path.of("a\u0000")
                ""
            } catch (e: InvalidPathException) {
                e.reason
            }

        const val ROOT = "rialto: \"1.0.0\"\ninfo: {name: x, version: 1.0.0}\n"
        const val FRAGMENT = "rialto: \"1.0.0\"\n"
        const val THING =
            "types:\n  Thing: {kind: entity, identity: [id], properties: {id: {type: uuid}}}\n"
    }
}
