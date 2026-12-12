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

import dev.buijs.rialto.core.files.ContractFiles
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Provider
import java.io.File

/**
 * `rialto { contract = file("contract.rialto.yaml") }`, or for a contract exported from code
 * `rialto { exportSources.from("src/main/kotlin", "src/main/java"); exportBase = file("base.rialto.yaml") }`.
 */
abstract class RialtoExtension {
    /**
     * The contract: a single file, or the root of a contract over several files (K5). By default, the exported
     * contract, [exportOutput], when there are [exportSources].
     */
    abstract val contract: RegularFileProperty

    /** Annotated Kotlin or Java sources to export the contract from (code-first); empty to export nothing. */
    abstract val exportSources: ConfigurableFileCollection

    /** The contract the export is merged into, with what the annotations do not describe: sources, mappings. */
    abstract val exportBase: RegularFileProperty

    /** Where the exported contract is written; by default `build/rialto/contract.rialto.yaml`. */
    abstract val exportOutput: RegularFileProperty
}

/**
 * Registers `rialtoValidate`, `rialtoBundle` and `rialtoSourcesUpdate` for the contract of the `rialto` extension, and
 * `rialtoExport` for a contract exported from annotated code, which the other tasks then read.
 *
 * The plugin brings the commands of the command line into a Gradle build, so a project checks its contract with a
 * task of its own build, without installing the command line; the export is the plugin's own. The rules all live in
 * rialto-core, which also says which files a result depends on ([ContractFiles.inputs]); the plugin hands those to
 * Gradle, so a task is up to date, or comes from the build cache, until one of them changes. It hands them over when
 * a task runs ([ContractInputs]), so that also holds for a build from the configuration cache.
 */
class RialtoPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val extension = project.extensions.create("rialto", RialtoExtension::class.java)
        val exporting = project.provider { !extension.exportSources.isEmpty }
        extension.exportOutput.convention(project.layout.buildDirectory.file("rialto/contract.rialto.yaml"))
        extension.contract.convention(exporting.flatMap { if (it) extension.exportOutput else absent(project) })

        // Every file the result depends on: the contract, its lock, its fragments and its local sources.
        val contractInputs = inputs(project, extension.contract)

        val update =
            project.tasks.register("rialtoSourcesUpdate", SourcesUpdateTask::class.java) { task ->
                task.group = "rialto"
                task.description =
                    "Fetches the remote sources of the contract again and locks their new versions."
                // An exported contract takes its sources, and their lock, from the base (K4).
                task.contract.set(exporting.flatMap { if (it) extension.exportBase else extension.contract })
            }

        val export =
            project.tasks.register("rialtoExport", ExportTask::class.java) { task ->
                task.group = "rialto"
                task.description = "Exports the Rialto contract from annotated Kotlin or Java sources."
                task.offline.set(project.gradle.startParameter.isOffline)
                task.sources.from(extension.exportSources)
                task.base.set(extension.exportBase)
                task.baseInputs.from(inputs(project, extension.exportBase))
                task.output.set(extension.exportOutput)
                // It copies the lock of the base, which rialtoSourcesUpdate writes.
                task.mustRunAfter(update)
            }

        project.tasks.register("rialtoValidate", ValidateTask::class.java) { task ->
            task.group = "rialto"
            task.description = "Validates the Rialto contract."
            task.offline.set(project.gradle.startParameter.isOffline)
            task.contract.set(extension.contract)
            task.contractInputs.from(contractInputs)
            // It reads the lock of the contract, which rialtoSourcesUpdate writes.
            task.mustRunAfter(update)
            task.dependsOn(export)
        }

        project.tasks.register("rialtoBundle", BundleTask::class.java) { task ->
            task.group = "rialto"
            task.description = "Writes the bundled form of a contract over several files (K5)."
            task.contract.set(extension.contract)
            task.contractInputs.from(contractInputs)
            task.output.set(project.layout.buildDirectory.file("rialto/bundled.rialto.yaml"))
            task.dependsOn(export)
        }
    }

    /** Every file a run over [contract] depends on, read when a task needs them ([ContractInputs]). */
    private fun inputs(
        project: Project,
        contract: Provider<RegularFile>,
    ): Provider<List<File>> = project.providers.of(ContractInputs::class.java) { it.parameters.contract.set(contract) }

    /** No file: the contract has no default without export sources. */
    private fun absent(project: Project): Provider<RegularFile> = project.provider { null }
}
