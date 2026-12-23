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

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Registers the Rialto tasks.
 *
 * - `rialtoValidate` validates the contract of the `rialto` extension.
 * - `rialtoBundle` validates that contract and writes it as one document.
 * - `rialtoSourcesUpdate` fetches the remote sources again and pins their new hashes.
 * - `rialtoExport` exports a contract from annotated code.
 *
 * **Export.** With export sources, `rialtoValidate` and `rialtoBundle` read the contract that `rialtoExport` wrote.
 * `rialtoSourcesUpdate` then updates the base contract of the export.
 *
 * Setting both a contract and export sources is an error, unless the contract is the file that the export writes.
 *
 * **Command line.** The first three tasks do the same as `rialto validate`, `rialto bundle` and
 * `rialto sources update`. A project can therefore check its contract without installing the command line. The export
 * has no command.
 *
 * **Rules.** All rules live in rialto-core. It also says which files a result depends on
 * ([dev.buijs.rialto.core.contract.api.ContractFiles.inputs]).
 *
 * **Up to date.** Except for `rialtoSourcesUpdate`, each task gives those files to Gradle as inputs when it runs
 * ([ContractInputs]). Until an input changes, the task is up to date or its result comes from the build cache. This
 * also holds for a build from the configuration cache.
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

        // The contract that the export writes may be named as the contract too: that is the same one.
        val ambiguous =
            project.provider {
                exporting.get() && extension.contract.get().asFile != extension.exportOutput.get().asFile
            }

        project.tasks.withType(AbstractRialtoTask::class.java).configureEach { task ->
            task.offline.convention(project.gradle.startParameter.isOffline)
        }

        val update =
            project.tasks.register("rialtoSourcesUpdate", SourcesUpdateTask::class.java) { task ->
                task.description =
                    "Fetches the remote sources of the contract again and locks their new versions."
                task.exporting.set(exporting)
                task.ambiguous.set(ambiguous)
                // An exported contract takes its sources, and their lock, from the base (K4).
                task.contract.set(exporting.flatMap { if (it) extension.exportBase else extension.contract })
            }

        val export =
            project.tasks.register("rialtoExport", ExportTask::class.java) { task ->
                task.description = "Exports the Rialto contract from annotated Kotlin or Java sources."
                task.sources.from(extension.exportSources)
                task.ambiguous.set(ambiguous)
                task.base.set(extension.exportBase)
                task.output.set(extension.exportOutput)
                // It copies the lock of the base, which rialtoSourcesUpdate writes.
                task.mustRunAfter(update)
            }

        project.tasks.withType(AbstractContractTask::class.java).configureEach { task ->
            task.contract.set(extension.contract)
            // rialtoExport refuses it too, but a build can leave that task out with -x.
            task.ambiguous.set(ambiguous)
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
}
