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

import dev.buijs.rialto.core.lock.api.RialtoLock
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
 * Exports the contract from annotated Kotlin or Java sources, merges it into the base and validates it
 * (`rialtoExport`).
 *
 * Without export sources, the task is skipped. When the sources hold no Kotlin or Java file, the task exports the base
 * alone. The tasks that read the exported contract then still find it (C8.1).
 */
@CacheableTask
public abstract class ExportTask : AbstractRialtoTask() {
    init {
        onlyIf("export sources are set") { !sources.isEmpty }
        cacheWhenPinned { base }
        baseInputs.from(inputsOf(base))
    }

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val sources: ConfigurableFileCollection

    @get:Internal
    public abstract val base: RegularFileProperty

    /**
     * Every file the base depends on, which are the base itself, its lock, its fragments and its local sources.
     *
     * The export pins a remote source of the base in that lock if the lock does not pin it yet (K4). The first run may
     * therefore change its own input. Only the run after it can be up to date and cached.
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val baseInputs: ConfigurableFileCollection

    /** The path and the content of each of [baseInputs] (see [contentsOf]). */
    @get:Input
    @get:Optional
    public val baseContents: Provider<Map<String, String>>
        get() = contentsOf(base, baseInputs)

    @get:OutputFile
    public abstract val output: RegularFileProperty

    /**
     * The file name of [output]. It decides the format of the contract, and the lock of [output] contains it (K4.7).
     */
    @get:Input
    public val outputName: Provider<String>
        get() = output.locationOnly.map { it.asFile.name }

    /**
     * The path of [base] relative to the directory of [output].
     *
     * The export rewrites the local source paths of [base] relative to [output]. The cache key therefore needs this
     * path, because [baseInputs] only covers the names of the files.
     */
    @get:Input
    @get:Optional
    public val baseLocation: Provider<String>
        get() =
            base.zip(output.locationOnly) { base, output ->
                relativePath(output.asFile.parentFile.toPath(), base.asFile.toPath())
            }

    /**
     * The type index, which is written next to [output] ([ContractExporter.typeIndexOf]).
     *
     * It names the class of each type and shape that the annotations export. For an enum, it also names the
     * constant, object or record of each member.
     */
    @get:OutputFile
    public val typeIndex: Provider<File>
        get() = output.locationOnly.map { ContractExporter.typeIndexOf(it.asFile.toPath()).toFile() }

    /** The lock of [output]. The export copies the pins of the base into this lock (K4). */
    @get:OutputFile
    public val outputLock: Provider<File>
        get() = output.locationOnly.map { RialtoLock.of(it.asFile.toPath()).file.toFile() }

    @TaskAction
    public fun export() {
        refuseAmbiguous()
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
