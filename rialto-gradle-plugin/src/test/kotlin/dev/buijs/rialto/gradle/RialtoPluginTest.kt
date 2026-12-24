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

package dev.buijs.rialto.gradle

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.gradle.AbstractRialtoTask.Companion.isPinned
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

/** Tests the tasks of the plugin, their inputs and their actions in this JVM, without running a Gradle build. */
class RialtoPluginTest {
    @TempDir
    lateinit var temporary: File

    /** The project directory, with symbolic links resolved as Gradle resolves them. */
    private val dir: File
        get() = temporary.canonicalFile

    /**
     * The test contracts of this module, which are copies of some test contracts of the specification (see
     * [testContracts]).
     */
    private val contracts = testContracts()

    private fun project(contract: String? = null): Project =
        ProjectBuilder.builder().withProjectDir(dir).build().also { project ->
            project.pluginManager.apply(RialtoPlugin::class.java)
            if (contract != null) {
                project.extensions
                    .getByType(RialtoExtension::class.java)
                    .contract
                    .set(project.file(contract))
            }
        }

    private fun write(
        name: String,
        text: String,
    ) = dir.resolve(name).also { it.parentFile.mkdirs() }.writeText(text)

    private inline fun <reified T> Project.task(name: String): T = tasks.getByName(name) as T

    @Test
    fun `registers validate, bundle and sources update in the rialto group`() {
        // when
        val project = project("contract.rialto.yaml")

        // then
        val validate = project.task<ValidateTask>("rialtoValidate")
        val bundle = project.task<BundleTask>("rialtoBundle")
        val update = project.task<SourcesUpdateTask>("rialtoSourcesUpdate")
        assertThat(update.group).isEqualTo("rialto")
        assertThat(update.description).isNotBlank()
        assertThat(validate.group).isEqualTo("rialto")
        assertThat(validate.description).isNotBlank()
        assertThat(validate.offline.get()).isFalse()
        assertThat(validate.mustRunAfter.getDependencies(validate)).contains(update)
        assertThat(bundle.group).isEqualTo("rialto")
        assertThat(bundle.description).isNotBlank()
        assertThat(bundle.output.get().asFile).isEqualTo(dir.resolve("build/rialto/bundled.rialto.yaml"))
        assertThat(bundle.contractLocation.get()).isEqualTo("../../contract.rialto.yaml")
        assertThat(bundle.contractContents.get().keys).containsExactly("contract.rialto.yaml")
        assertThat(bundle.outputName.get()).isEqualTo("bundled.rialto.yaml")
        assertThat(bundle.outputLock.get()).isEqualTo(dir.resolve("build/rialto/bundled.rialto.lock"))
    }

    @Test
    fun `tracks the contract, its lock, its fragments and its local sources, but no remote one`() {
        // given
        write(
            "contract.rialto.yaml",
            "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n" +
                "include: [parts/*.yaml]\nsources:\n" +
                "  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}\n" +
                "  db: {kind: sql, path: 'db/*.sql', dialect: postgresql}\n" +
                "  remote: {kind: openapi, path: 'https://x.example/api.json', version: 1.0.0, status: current}\n",
        )
        write("parts/a.yaml", "rialto: '1.0.0'\n")
        write("db/V2__b.sql", "")
        write("db/V1__a.sql", "")

        // when
        val task = project("contract.rialto.yaml").task<ValidateTask>("rialtoValidate")
        val inputs = task.contractInputs.files

        // then
        val paths =
            listOf(
                "contract.rialto.yaml",
                "contract.rialto.lock",
                "parts/a.yaml",
                "api.json",
                "db/V1__a.sql",
                "db/V2__b.sql",
            )
        assertThat(inputs.map { it.relativeTo(dir).invariantSeparatorsPath }).containsExactlyElementsOf(paths)
        assertThat(task.contractContents.get().keys).containsExactlyElementsOf(paths)
        // The lock and the OpenAPI document do not exist.
        val missing = task.contractContents.get().filterValues(String::isEmpty)
        assertThat(missing.keys).containsExactly("contract.rialto.lock", "api.json")
    }

    @Test
    fun `a contract that does not exist is its only input`() {
        // when
        val inputs = project("missing.rialto.yaml").task<BundleTask>("rialtoBundle").contractInputs.files

        // then
        assertThat(inputs).containsExactly(dir.resolve("missing.rialto.yaml"))
    }

    @Test
    fun `a contract that is no valid YAML is an input with its lock, and validate reports it`() {
        // given
        write("broken.rialto.yaml", "rialto: [unclosed\n")
        val project = project("broken.rialto.yaml")

        // when
        val inputs = project.task<BundleTask>("rialtoBundle").contractInputs.files

        // then
        assertThat(inputs).containsExactly(dir.resolve("broken.rialto.yaml"), dir.resolve("broken.rialto.lock"))

        // given
        val validate = project.task<ValidateTask>("rialtoValidate")

        // expect
        assertThatThrownBy { validate.validate() }.isInstanceOf(GradleException::class.java)
    }

    @Test
    fun `validate marks a valid contract and fails on an invalid one with the count of errors`() {
        // given
        contracts.resolve("valid/minimal.yaml").copyTo(dir.resolve("valid.yaml"))
        val valid = project("valid.yaml").task<ValidateTask>("rialtoValidate")
        // Gradle creates the output directory before the action runs.
        valid.marker
            .get()
            .asFile
            .mkdirs()

        // when
        valid.validate()

        // then
        assertThat(dir.resolve("build/rialto/validate/valid").readText()).isEqualTo("ok\n")

        // given
        contracts.resolve("invalid/unknown-type.yaml").copyTo(dir.resolve("invalid.yaml"))
        val invalid = project("invalid.yaml").task<ValidateTask>("rialtoValidate")

        // expect
        assertThatThrownBy { invalid.validate() }
            .isInstanceOf(GradleException::class.java)
            .hasMessage("Rialto found 1 error(s); see the messages above.")
    }

    @Test
    fun `validate offline reads remote sources from the cache only`() {
        // given
        write(
            "contract.rialto.yaml",
            "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\nsources:\n" +
                "  remote: {kind: openapi, path: 'https://x.example/api.json', version: 1.0.0, status: current}\n",
        )
        System.setProperty("rialto.cache", dir.resolve("cache").path)
        try {
            val task = project("contract.rialto.yaml").task<ValidateTask>("rialtoValidate")
            task.offline.set(true)

            // expect
            assertThatThrownBy { task.validate() }.hasMessage("Rialto found 1 error(s); see the messages above.")
            assertThat(dir.resolve("contract.rialto.lock")).doesNotExist()
        } finally {
            System.clearProperty("rialto.cache")
        }
    }

    @Test
    fun `bundle writes the bundled form, and fails on a contract with errors`() {
        // given
        contracts.resolve("valid/fragments").copyRecursively(dir.resolve("fragments"))

        // when
        project("fragments/contract.rialto.yaml").task<BundleTask>("rialtoBundle").bundle()

        // then
        val bundled = dir.resolve("build/rialto/bundled.rialto.yaml").readText()
        assertThat(bundled).contains("rialto:").doesNotContain("include")

        // given
        write("broken.rialto.yaml", "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\ninclude: [none/*.yaml]\n")
        val broken = project("broken.rialto.yaml").task<BundleTask>("rialtoBundle")

        // expect
        assertThatThrownBy { broken.bundle() }.isInstanceOf(GradleException::class.java)
    }

    @Test
    fun `bundle fails on a contract that is not valid, also when the JSON Schema accepts it, and writes nothing`() {
        // given
        contracts.resolve("invalid/unknown-type.yaml").copyTo(dir.resolve("unknown.yaml"))
        val task = project("unknown.yaml").task<BundleTask>("rialtoBundle")

        // expect
        assertThatThrownBy { task.bundle() }.hasMessage("Rialto found 1 error(s); see the messages above.")
        assertThat(dir.resolve("build/rialto/bundled.rialto.yaml")).doesNotExist()
    }

    @Test
    fun `sources update locks nothing for a contract without remote sources, and fails on one that cannot be read`() {
        // given
        contracts.resolve("valid/minimal.yaml").copyTo(dir.resolve("minimal.yaml"))

        // when
        project("minimal.yaml").task<SourcesUpdateTask>("rialtoSourcesUpdate").update()

        // then
        assertThat(dir.resolve("minimal.rialto.lock")).doesNotExist()

        // given
        write("list.yaml", "- a\n")
        val unreadable = project("list.yaml").task<SourcesUpdateTask>("rialtoSourcesUpdate")

        // expect
        assertThatThrownBy { unreadable.update() }.isInstanceOf(GradleException::class.java)
    }

    @Test
    fun `sources update has nothing to do for an export without a base, and cannot run offline`() {
        // given
        val exporting = project()
        exporting.extensions
            .getByType(RialtoExtension::class.java)
            .exportSources
            .from(exporting.file("src"))

        // expect
        exporting.task<SourcesUpdateTask>("rialtoSourcesUpdate").update()

        // given: a base without remote sources
        write("base.rialto.yaml", BASE)
        exporting.extensions
            .getByType(RialtoExtension::class.java)
            .exportBase
            .set(exporting.file("base.rialto.yaml"))

        // expect
        exporting.task<SourcesUpdateTask>("rialtoSourcesUpdate").update()
        assertThat(dir.resolve("base.rialto.lock")).doesNotExist()

        // given
        contracts.resolve("valid/minimal.yaml").copyTo(dir.resolve("minimal.yaml"))
        val offline = project("minimal.yaml").task<SourcesUpdateTask>("rialtoSourcesUpdate")
        offline.offline.set(true)

        // expect
        assertThatThrownBy { offline.update() }
            .isInstanceOf(GradleException::class.java)
            .hasMessage("rialtoSourcesUpdate fetches the remote sources again, so it cannot run with --offline")
    }

    @Test
    fun `without a contract each task names the settings that give one`() {
        // given
        val project = project()
        val validate = project.task<ValidateTask>("rialtoValidate")
        val bundle = project.task<BundleTask>("rialtoBundle")
        val update = project.task<SourcesUpdateTask>("rialtoSourcesUpdate")

        // expect
        listOf(validate::validate, bundle::bundle, update::update).forEach { action ->
            assertThatThrownBy { action() }
                .isInstanceOf(GradleException::class.java)
                .hasMessage(
                    "No contract is set: set rialto.contract, or rialto.exportSources to export it from annotated code",
                )
        }

        assertThat(validate.contractContents.isPresent).isFalse()
        assertThat(bundle.contractLocation.isPresent).isFalse()
    }

    @Test
    fun `a result is for the cache once the lock pins the remote sources`() {
        // given
        write("contract.rialto.yaml", BASE)
        val task = project("contract.rialto.yaml").task<ValidateTask>("rialtoValidate")

        // expect
        assertThat(isPinned(project().task<ValidateTask>("rialtoValidate").contract)).isTrue()
        assertThat(isPinned(task.contract)).isTrue()

        // given
        val api = "{kind: openapi, path: 'https://x.example/api.json', version: 1.0.0, status: current}"
        write("contract.rialto.yaml", "${BASE}sources: {api: $api}\n")

        // expect
        assertThat(isPinned(task.contract)).isFalse()
    }

    @Test
    fun `without export sources the contract has no default, and sources update reads the contract`() {
        // when
        val project = project()

        // then
        val extension = project.extensions.getByType(RialtoExtension::class.java)
        assertThat(extension.contract.isPresent).isFalse()
        assertThat(extension.exportOutput.get().asFile).isEqualTo(dir.resolve("build/rialto/contract.rialto.yaml"))
        extension.contract.set(project.file("contract.rialto.yaml"))
        val update = project.task<SourcesUpdateTask>("rialtoSourcesUpdate")
        assertThat(update.contract.get().asFile).isEqualTo(dir.resolve("contract.rialto.yaml"))
        val export = project.task<ExportTask>("rialtoExport")
        assertThat(export.onlyIf.isSatisfiedBy(export)).isFalse()
        assertThat(export.baseInputs.files).isEmpty()
    }

    @Test
    fun `with export sources the exported contract is the contract, and the base gives the sources`() {
        // given
        write("base.rialto.yaml", BASE)
        write("src/Thing.kt", THING)
        val project = project()
        val extension = project.extensions.getByType(RialtoExtension::class.java)
        extension.exportSources.from(project.file("src"))
        extension.exportBase.set(project.file("base.rialto.yaml"))

        // when
        val export = project.task<ExportTask>("rialtoExport")

        // then
        val output = dir.resolve("build/rialto/contract.rialto.yaml")
        assertThat(extension.contract.get().asFile).isEqualTo(output)
        assertThat(
            project
                .task<SourcesUpdateTask>("rialtoSourcesUpdate")
                .contract
                .get()
                .asFile,
        ).isEqualTo(dir.resolve("base.rialto.yaml"))
        assertThat(export.group).isEqualTo("rialto")
        assertThat(export.description).isNotBlank()
        assertThat(export.offline.get()).isFalse()
        assertThat(export.baseInputs.files).contains(dir.resolve("base.rialto.yaml"))
        assertThat(export.baseLocation.get()).isEqualTo("../../base.rialto.yaml")
        assertThat(export.baseContents.get().keys).containsExactly("base.rialto.yaml", "base.rialto.lock")
        assertThat(export.outputName.get()).isEqualTo("contract.rialto.yaml")
        assertThat(export.outputLock.get()).isEqualTo(dir.resolve("build/rialto/contract.rialto.lock"))
        assertThat(export.typeIndex.get()).isEqualTo(dir.resolve("build/rialto/contract.jvm.json"))
        assertThat(export.onlyIf.isSatisfiedBy(export)).isTrue()
        assertThat(project.task<ValidateTask>("rialtoValidate").taskDependencies.getDependencies(null)).contains(export)
        assertThat(project.task<BundleTask>("rialtoBundle").taskDependencies.getDependencies(null)).contains(export)

        // when
        export.export()

        // then
        assertThat(output.readText()).contains("name: shipment").contains("Thing:")
        assertThat(export.typeIndex.get().readText()).contains("\"Thing\"")
    }

    @Test
    fun `a contract next to export sources is refused, unless it is the file that the export writes`() {
        // given
        write("src/Thing.kt", THING)
        write("contract.rialto.yaml", BASE)
        val project = project("contract.rialto.yaml")
        val extension = project.extensions.getByType(RialtoExtension::class.java)
        extension.exportSources.from(project.file("src"))
        val export = project.task<ExportTask>("rialtoExport")
        val update = project.task<SourcesUpdateTask>("rialtoSourcesUpdate")
        // Also without rialtoExport, which -x leaves out.
        val validate = project.task<ValidateTask>("rialtoValidate")
        val bundle = project.task<BundleTask>("rialtoBundle")

        // expect
        listOf(export::export, update::update, validate::validate, bundle::bundle).forEach { action ->
            assertThatThrownBy { action() }
                .isInstanceOf(GradleException::class.java)
                .hasMessage(
                    "Both rialto.contract and rialto.exportSources are set: leave out one of them. " +
                        "What the annotations do not describe goes in rialto.exportBase",
                )
        }

        assertThat(extension.exportOutput.get().asFile).doesNotExist()

        // when
        extension.contract.set(extension.exportOutput)
        export.export()

        // then
        assertThat(extension.exportOutput.get().asFile).exists()
    }

    @Test
    fun `export works offline without a base, and fails on an annotation it cannot read`() {
        // given
        write("src/Thing.kt", THING)
        val project = project()
        project.extensions
            .getByType(RialtoExtension::class.java)
            .exportSources
            .from(project.file("src"))
        val export = project.task<ExportTask>("rialtoExport")
        export.offline.set(true)

        // when
        export.export()

        // then
        assertThat(export.baseLocation.isPresent).isFalse()
        assertThat(dir.resolve("build/rialto/contract.rialto.yaml").readText()).contains("name: exported")

        // given
        write("src/Thing.kt", "$IMPORTS@ValueObject\ndata class Odd(@Decimal(scale = 2) val amount: BigDecimal)\n")

        // expect
        assertThatThrownBy { export.export() }.hasMessage("Rialto found 1 error(s); see the messages above.")
    }

    @Test
    fun `a task logs warnings and fails only on errors, with their count`() {
        // given
        val task = project().tasks.register("probe", ProbeTask::class.java).get()
        val at = Location(Path.of("a.yaml"))
        val warning = Diagnostic(Severity.WARNING, Code.SCHEMA, "careful", at)
        val error = Diagnostic(Severity.ERROR, Code.SCHEMA, "wrong", at)

        // expect
        assertThat(task.group).isEqualTo("rialto")
        assertThat(task.probe(Outcome.Ok("value", listOf(warning)))).isEqualTo("value")
        assertThatThrownBy { task.probe(Outcome.Nok(listOf(warning, error, error))) }
            .isInstanceOf(GradleException::class.java)
            .hasMessage("Rialto found 2 error(s); see the messages above.")
    }

    companion object {
        private const val BASE = "rialto: '1.0.0'\ninfo: {name: shipment, version: 1.0.0}\n"

        /** The imports of an annotated source. */
        private const val IMPORTS =
            "import dev.buijs.rialto.annotations.*\nimport java.math.BigDecimal\nimport java.util.UUID\n\n"

        private const val THING = "$IMPORTS@Entity(aggregateRoot = true)\ndata class Thing(@Identity val id: UUID)\n"
    }
}

/** A Rialto task that reports a given outcome, so that a test can call [AbstractRialtoTask.report] directly. */
abstract class ProbeTask : AbstractRialtoTask() {
    fun <T> probe(outcome: Outcome<T>): T = report(outcome)
}
