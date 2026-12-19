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

package dev.buijs.rialto.gradle.api

import dev.buijs.rialto.gradle.ContractInputs
import dev.buijs.rialto.gradle.api.task.AbstractContractTask
import dev.buijs.rialto.gradle.api.task.AbstractRialtoTask
import dev.buijs.rialto.gradle.api.task.BundleTask
import dev.buijs.rialto.gradle.api.task.ExportTask
import dev.buijs.rialto.gradle.api.task.SourcesUpdateTask
import dev.buijs.rialto.gradle.api.task.ValidateTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import java.io.File

/**
 * Registers the Rialto tasks: `rialtoValidate`, `rialtoBundle`, `rialtoSourcesUpdate` and `rialtoExport`.
 *
 * The first three work on the contract of the `rialto` extension; `rialtoExport` exports a contract from annotated
 * code, which `rialtoValidate` and `rialtoBundle` then read. The plugin brings the commands of the command line into
 * a Gradle build, so a project checks its contract without installing the command line; the export has no command of
 * its own.
 *
 * The rules all live in rialto-core, which also says which files a result depends on
 * ([dev.buijs.rialto.core.api.ContractFiles.inputs]). The plugin hands those to Gradle when a task runs
 * ([ContractInputs]), so a task is up to date, or comes from the build cache, until one of them changes, also in a
 * build from the configuration cache.
 */
public class RialtoPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val extension = project.extensions.create("rialto", RialtoExtension::class.java)
        val exporting = project.provider { !extension.exportSources.isEmpty }
        extension.exportOutput.convention(project.layout.buildDirectory.file("rialto/contract.rialto.yaml"))
        // Without export sources the contract has no default.
        extension.contract.convention(
            exporting.flatMap { if (it) extension.exportOutput else project.objects.fileProperty() },
        )

        project.tasks.withType(AbstractRialtoTask::class.java).configureEach { task ->
            task.offline.convention(project.gradle.startParameter.isOffline)
        }

        val update =
            project.tasks.register("rialtoSourcesUpdate", SourcesUpdateTask::class.java) { task ->
                task.description =
                    "Fetches the remote sources of the contract again and locks their new versions."
                task.exporting.set(exporting)
                // An exported contract takes its sources, and their lock, from the base (K4).
                task.contract.set(exporting.flatMap { if (it) extension.exportBase else extension.contract })
            }

        val export =
            project.tasks.register("rialtoExport", ExportTask::class.java) { task ->
                task.description = "Exports the Rialto contract from annotated Kotlin or Java sources."
                task.sources.from(extension.exportSources)
                task.base.set(extension.exportBase)
                task.baseInputs.from(inputs(project, extension.exportBase))
                task.output.set(extension.exportOutput)
                // It copies the lock of the base, which rialtoSourcesUpdate writes.
                task.mustRunAfter(update)
            }

        // Every file the result depends on: the contract, its lock, its fragments and its local sources.
        val contractInputs = inputs(project, extension.contract)
        project.tasks.withType(AbstractContractTask::class.java).configureEach { task ->
            task.contract.set(extension.contract)
            task.contractInputs.from(contractInputs)
            // It reads the lock of the contract, which rialtoSourcesUpdate writes.
            task.mustRunAfter(update)
            task.dependsOn(export)
        }

        project.tasks.register("rialtoValidate", ValidateTask::class.java) { task ->
            task.description = "Validates the Rialto contract."
            task.marker.set(project.layout.buildDirectory.dir("rialto/validate"))
        }

        project.tasks.register("rialtoBundle", BundleTask::class.java) { task ->
            task.description = "Validates the contract and writes its bundled form, one document (K5)."
            task.output.set(project.layout.buildDirectory.file("rialto/bundled.rialto.yaml"))
        }
    }

    /** Returns every file a run over [contract] depends on, obtained when a task needs them ([ContractInputs]). */
    private fun inputs(
        project: Project,
        contract: Provider<RegularFile>,
    ): Provider<List<File>> = project.providers.of(ContractInputs::class.java) { it.parameters.contract.set(contract) }
}
