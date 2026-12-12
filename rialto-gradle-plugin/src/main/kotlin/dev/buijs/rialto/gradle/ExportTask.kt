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

import dev.buijs.rialto.core.diagnostics.Outcome
import dev.buijs.rialto.core.sources.RemoteMode
import dev.buijs.rialto.core.sources.RialtoLock
import dev.buijs.rialto.core.utilities.relativePath
import dev.buijs.rialto.export.ContractExporter
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Exports the contract from annotated Kotlin or Java sources (`rialtoExport`), merged into the base contract, and
 * validates it (C8.1). Without export sources it is skipped; sources without a Kotlin or Java file, such as an empty
 * directory, export the base alone, so the tasks that read the exported contract still find it.
 */
@CacheableTask
abstract class ExportTask : DefaultTask() {
    init {
        onlyIf("export sources are set") { !sources.isEmpty }
    }

    /** Remote sources from the cache only, as with Gradle's `--offline` (K4.3). */
    @get:Internal
    abstract val offline: Property<Boolean>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val base: RegularFileProperty

    /**
     * Every file the base depends on: the base, its lock, its fragments and its local sources. The export pins a
     * remote source of the base in that lock when it is not pinned yet (K4), as `rialtoValidate` does in the lock of
     * the contract it validates: the run after the first is the one that stays up to date.
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val baseInputs: ConfigurableFileCollection

    @get:OutputFile
    abstract val output: RegularFileProperty

    /**
     * Where [base] lies seen from the directory of [output]. The export writes the source paths of [base] relative
     * to [output], so the layout belongs in the cache key; [baseInputs] only covers the names of the files.
     */
    @get:Input
    @get:Optional
    val baseLocation: Provider<String>
        get() =
            base.zip(output.locationOnly) { base, output ->
                relativePath(output.asFile.parentFile.toPath(), base.asFile.toPath())
            }

    /** The lock of [output], into which the export copies the pins of the base (K4). */
    @get:OutputFile
    val outputLock: Provider<File>
        get() = output.locationOnly.map { RialtoLock.of(it.asFile.toPath()).file.toFile() }

    @TaskAction
    fun export() {
        val outcome =
            ContractExporter.export(
                sources = sources.files.map(File::toPath),
                base = base.orNull?.asFile?.toPath(),
                output = output.get().asFile.toPath(),
                remote = if (offline.getOrElse(false)) RemoteMode.OFFLINE else RemoteMode.LOCKED,
            )

        log(this, outcome.diagnostics)
        if (outcome is Outcome.Nok) {
            throw failure(outcome)
        }
    }
}
