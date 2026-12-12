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

import dev.buijs.rialto.core.diagnostics.Outcome
import dev.buijs.rialto.core.files.ContractWriter
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.DefaultPhase
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.sources.RemoteMode
import dev.buijs.rialto.core.validation.ContractValidator
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Kotlin and Java sources written into a directory of the test, and what [ContractExporter.build] exports from them. */
abstract class ExportTestBase {
    @TempDir
    lateinit var work: Path

    /** Every contract a test built without a finding. */
    private val built = mutableListOf<Contract>()

    /**
     * Holds every contract the test built without a finding against the format: what the export takes from sources
     * it accepts, the format accepts too, so no test can expect a contract that validation would refuse. The rules of
     * the profiles (`RIALTO-P`) are left to the validation after the export, and so are the sources of a base.
     */
    @AfterEach
    fun everyBuiltContractFitsTheFormat() {
        built.forEachIndexed { index, contract ->
            val file = work.resolve("built/$index.rialto.yaml")
            ContractWriter.write(contract, file)
            val format =
                ContractValidator
                    .validate(file, RemoteMode.OFFLINE)
                    .diagnostics
                    .filter { it.id.startsWith("RIALTO-K") }

            assertThat(format).describedAs(ContractWriter.write(contract)).isEmpty()
        }
    }

    /** Exports `Types.kt` (and `Other.kt` with [other]), each [HEADER] followed by the given Kotlin. */
    protected fun build(
        kotlin: String,
        base: Contract? = null,
        other: String? = null,
    ): Outcome<Contract> {
        val files = mutableMapOf("Types.kt" to HEADER + kotlin.trimIndent())
        other?.let { files["Other.kt"] = HEADER + it.trimIndent() }
        return buildFiles(files, base)
    }

    /** Exports `Types.java`, [JAVA_HEADER] followed by the given Java, and `Other.kt` with [kotlin] after [HEADER]. */
    protected fun buildJava(
        java: String,
        kotlin: String? = null,
    ): Outcome<Contract> {
        val files = mutableMapOf("Types.java" to JAVA_HEADER + java.trimIndent())
        kotlin?.let { files["Other.kt"] = HEADER + it.trimIndent() }
        return buildFiles(files)
    }

    /**
     * Exports [files], by name, exactly as given: without [HEADER]; each export from a directory of its own. A name
     * may hold directories, such as `q/Limits.java`.
     */
    protected fun buildFiles(
        files: Map<String, String>,
        base: Contract? = null,
    ): Outcome<Contract> {
        val directory = createTempDirectory(work, "src")
        files.forEach { (name, text) -> directory.resolve(name).also { it.parent.createDirectories() }.writeText(text) }
        val outcome = ContractExporter.build(listOf(directory), base)
        (outcome as? Outcome.Ok)?.let { built += it.value }
        return outcome
    }

    protected fun types(kotlin: String): Map<String, TypeDecl> = build(kotlin).valueOrFail().types

    protected fun findings(kotlin: String): List<String> = build(kotlin).diagnostics.map { "${it.id} ${it.message}" }

    protected fun javaTypes(java: String): Map<String, TypeDecl> = buildJava(java).valueOrFail().types

    /** The example of docs/annotations.md in [language], `kotlin` or `java`: its code block, as the docs show it. */
    protected fun docsExample(language: String): String {
        val docs = DOCS.readText().replace("\r\n", "\n")
        val example = docs.substringAfter("\n## Example\n").substringBefore("\n## ")
        return example.substringAfter("```$language\n").substringBefore("\n```")
    }

    /** The phase of the default of each property of the value [type], in order. */
    protected fun phases(type: TypeDecl): List<DefaultPhase?> =
        (type as TypeDecl.Value).properties.values.map { it.default?.phase }

    protected fun javaFindings(java: String): List<String> =
        buildJava(java).diagnostics.map { "${it.id} ${it.message}" }

    companion object {
        /** The docs, from the directory of this module, where Gradle runs its tests. */
        val DOCS: Path = Path.of("../docs/annotations.md")

        /** A package and imports: 14 lines, so the first declaration is on line 15. */
        val HEADER =
            """
            package example

            import dev.buijs.rialto.annotations.*
            import java.math.BigDecimal
            import java.time.LocalDate
            import java.util.UUID
            import tools.jackson.databind.JsonNode
            import dev.buijs.rialto.annotations.Enum
            // 9
            // 10
            // 11
            // 12

            """.trimIndent() + "\n"

        /** A package and imports for Java: 14 lines, so the first declaration is on line 15. */
        val JAVA_HEADER =
            """
            package example;

            import dev.buijs.rialto.annotations.*;
            import dev.buijs.rialto.annotations.Enum;
            import java.math.BigDecimal;
            import java.time.LocalDate;
            import java.util.List;
            import java.util.Map;
            import java.util.Set;
            import java.util.UUID;
            import org.jspecify.annotations.Nullable;
            import tools.jackson.databind.JsonNode;

            """.trimIndent() + "\n"
    }
}
