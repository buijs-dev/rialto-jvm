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
import dev.buijs.rialto.core.contract.api.ContractWriter
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.index.api.TypeIndex.IndexedClass
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.PropertyDefaultPhase
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.sources.api.RemoteMode
import dev.buijs.rialto.export.api.ContractExporter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Base for tests that write Kotlin and Java sources to a directory and export them with [ContractExporter.build]. */
abstract class ExportTestBase {
    @TempDir
    lateinit var work: Path

    /** Every contract the test built without a finding. */
    private val built = mutableListOf<Contract>()

    /**
     * Checks that every contract the test built without a finding fits the format (`RIALTO-K`).
     *
     * The format must accept whatever the export accepts. With this check, no test can expect a contract that
     * validation would refuse.
     *
     * The check does not cover the rules of the profiles (`RIALTO-P`) or the sources of a base. The validation after
     * the export covers those. The check runs offline.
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

    /**
     * Exports [kotlin] as `Types.kt`, and [other] as `Other.kt` when it is given.
     *
     * Each file starts with [HEADER].
     */
    protected fun build(
        kotlin: String,
        base: Contract? = null,
        other: String? = null,
    ): Outcome<Contract> {
        val files = mutableMapOf("Types.kt" to HEADER + kotlin.trimIndent())
        other?.let { files["Other.kt"] = HEADER + it.trimIndent() }
        return buildFiles(files, base)
    }

    /**
     * Exports [java] as `Types.java`, and [kotlin] as `Other.kt` when it is given.
     *
     * The files start with [JAVA_HEADER] and [HEADER].
     */
    protected fun buildJava(
        java: String,
        kotlin: String? = null,
    ): Outcome<Contract> {
        val files = mutableMapOf("Types.java" to JAVA_HEADER + java.trimIndent())
        kotlin?.let { files["Other.kt"] = HEADER + it.trimIndent() }
        return buildFiles(files)
    }

    /**
     * Exports [files], a map from file name to content, from a new directory for each call.
     *
     * The content is written exactly as given, without [HEADER]. A name may contain directories, such as
     * `q/Limits.java`. A contract built without a finding is kept for [everyBuiltContractFitsTheFormat].
     */
    protected fun buildFiles(
        files: Map<String, String>,
        base: Contract? = null,
    ): Outcome<Contract> {
        val directory = createTempDirectory(work, "src")
        files.forEach { (name, text) -> directory.resolve(name).also { it.parent.createDirectories() }.writeText(text) }
        return when (val outcome = buildIndexed(directory, base)) {
            is Outcome.Nok -> outcome
            is Outcome.Ok -> Outcome.Ok(outcome.value.contract, outcome.diagnostics).also { built += it.value }
        }
    }

    /** Returns the classes of the type index of [files], by section (`types` or `shapes`) and name. */
    internal fun indexed(files: Map<String, String>): Map<String, Map<String, IndexedClass>> {
        val directory = createTempDirectory(work, "src")
        files.forEach { (name, text) -> directory.resolve(name).also { it.parent.createDirectories() }.writeText(text) }
        val built = buildIndexed(directory, null).valueOrFail()
        return mapOf("types" to built.typeClasses, "shapes" to built.shapeClasses)
    }

    private fun buildIndexed(
        directory: Path,
        base: Contract?,
    ): Outcome<ContractExporter.Built> = ContractExporter.build(listOf(directory), base)

    protected fun types(kotlin: String): Map<String, TypeDecl> = build(kotlin).valueOrFail().types

    protected fun findings(kotlin: String): List<String> = build(kotlin).diagnostics.map { "${it.id} ${it.message}" }

    protected fun javaTypes(java: String): Map<String, TypeDecl> = buildJava(java).valueOrFail().types

    /** Returns the code block in [language] (`kotlin` or `java`) of the section "Example" of docs/annotations.md. */
    protected fun docsExample(language: String): String {
        val docs = DOCS.readText().replace("\r\n", "\n")
        val example = docs.substringAfter("\n## Example\n").substringBefore("\n## ")
        return example.substringAfter("```$language\n").substringBefore("\n```")
    }

    /**
     * Returns the phase of the default of each property of the value [type], in order.
     *
     * The phase is null for a property without a default.
     */
    protected fun phases(type: TypeDecl): List<PropertyDefaultPhase?> =
        (type as TypeDecl.Value).properties.values.map { it.default?.phase }

    protected fun javaFindings(java: String): List<String> =
        buildJava(java).diagnostics.map { "${it.id} ${it.message}" }

    companion object {
        /** The path of docs/annotations.md, relative to this module's directory, where Gradle runs its tests. */
        val DOCS: Path = Path.of("../docs/annotations.md")

        /** A package and imports, padded to 13 lines, so the code after it starts on line 14. */
        val HEADER =
            """
            package example

            import dev.buijs.rialto.annotations.*
            import java.math.BigDecimal
            import java.time.LocalDate
            import java.util.UUID
            import tools.jackson.databind.JsonNode
            import dev.buijs.rialto.annotations.Enumeration
            // 9
            // 10
            // 11
            // 12

            """.trimIndent() + "\n"

        /** A package and imports for Java, 13 lines, so the code after it starts on line 14. */
        val JAVA_HEADER =
            """
            package example;

            import dev.buijs.rialto.annotations.*;
            import dev.buijs.rialto.annotations.Enumeration;
            import java.math.BigDecimal;
            import java.time.LocalDate;
            import java.util.List;
            import java.util.Map;
            import java.util.Set;
            import java.util.UUID;
            import org.jspecify.annotations.Nullable;
            import tools.jackson.databind.JsonNode;

            """.trimIndent() + "\n"

        /** The entries of `Phase`, as a finding lists them. [ROLES] holds the entries of `RoleKind`. */
        const val PHASES = "Phase.DECODE, Phase.BUSINESS or Phase.STORAGE"
        const val ROLES = "RoleKind.CALLER, RoleKind.APPLICATION, RoleKind.STORAGE or RoleKind.DERIVED"
    }
}
