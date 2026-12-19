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

package dev.buijs.rialto.gradle.api.task

import dev.buijs.rialto.core.api.lock.RialtoLock
import dev.buijs.rialto.export.api.ContractExporter
import dev.buijs.rialto.export.api.RemoteReads
import dev.buijs.rialto.io.api.relativePath
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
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
 * Exports the contract from annotated Kotlin or Java sources, merged into the base, and validates it (`rialtoExport`).
 *
 * Without export sources the task is skipped. Sources without a Kotlin or Java file, such as an empty directory,
 * export the base alone, so the tasks that read the exported contract still find it (C8.1).
 */
@CacheableTask
public abstract class ExportTask : AbstractRialtoTask() {
    init {
        onlyIf("export sources are set") { !sources.isEmpty }
        cacheWhenPinned { base }
    }

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val sources: ConfigurableFileCollection

    @get:Internal
    public abstract val base: RegularFileProperty

    /**
     * Every file the base depends on: the base, its lock, its fragments and its local sources.
     *
     * The export pins a remote source of the base in that lock when it is not pinned yet (K4), as `rialtoValidate`
     * does in the lock of the contract it validates. So it is the run after the first that stays up to date and is
     * cached.
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val baseInputs: ConfigurableFileCollection

    /** The path of each of [baseInputs] relative to the base; see [pathsFrom]. */
    @get:Input
    @get:Optional
    public val basePaths: Provider<List<String>>
        get() = pathsFrom(base, baseInputs)

    @get:OutputFile
    public abstract val output: RegularFileProperty

    /** The file name of [output], which decides its format and is named in its lock (K4.7). */
    @get:Input
    public val outputName: Provider<String>
        get() = output.locationOnly.map { it.asFile.name }

    /**
     * The path of [base] relative to the directory of [output].
     *
     * The export rewrites the local source paths of [base] relative to [output], so this layout belongs in the cache
     * key; [baseInputs] only covers the names of the files.
     */
    @get:Input
    @get:Optional
    public val baseLocation: Provider<String>
        get() =
            base.zip(output.locationOnly) { base, output ->
                relativePath(output.asFile.parentFile.toPath(), base.asFile.toPath())
            }

    /**
     * The type index next to [output]: per type and shape that the annotations export, the class that declares it, and
     * per enum member its constant ([ContractExporter.typeIndexOf]).
     */
    @get:OutputFile
    public val typeIndex: Provider<File>
        get() = output.locationOnly.map { ContractExporter.typeIndexOf(it.asFile.toPath()).toFile() }

    /** The lock of [output], into which the export copies the pins of the base (K4). */
    @get:OutputFile
    public val outputLock: Provider<File>
        get() = output.locationOnly.map { RialtoLock.of(it.asFile.toPath()).file.toFile() }

    @TaskAction
    public fun export() {
        val outcome =
            ContractExporter.export(
                sources = sources.files.map(File::toPath),
                base = base.orNull?.asFile?.toPath(),
                output = output.get().asFile.toPath(),
                remote = RemoteReads(mode = remoteMode()),
            )

        report(outcome)
    }
}
