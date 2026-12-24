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

import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.lock.api.RialtoLock
import dev.buijs.rialto.io.api.relativePath
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Writes the contract as one document, also when it consists of several files (`rialtoBundle`, K5).
 *
 * The task validates the contract first, as `rialto bundle` does. If the contract has an error, the task writes nothing
 * and fails.
 */
@CacheableTask
public abstract class BundleTask : AbstractContractTask() {
    @get:OutputFile
    public abstract val output: RegularFileProperty

    /** The lock of [output]. The bundle copies the pins of the contract into this lock (K4). */
    @get:OutputFile
    public val outputLock: Provider<File>
        get() = output.locationOnly.map { RialtoLock.of(it.asFile.toPath()).file.toFile() }

    /**
     * The file name of [output]. It decides the format of the bundle, and the lock of [output] contains it (K4.7).
     *
     * This is a separate input, because Gradle ignores the name of an output file.
     */
    @get:Input
    public val outputName: Provider<String>
        get() = output.locationOnly.map { it.asFile.name }

    /**
     * The path of [contract] relative to the directory of [output].
     *
     * The bundle rewrites local source paths relative to [output]. The cache key therefore needs this path, because
     * [contractInputs] only covers the names of the files.
     */
    @get:Input
    @get:Optional
    public val contractLocation: Provider<String>
        get() =
            contract.zip(output.locationOnly) { contract, output ->
                relativePath(output.asFile.parentFile.toPath(), contract.asFile.toPath())
            }

    @TaskAction
    public fun bundle() {
        refuseAmbiguous()
        val contract = rootOf(contract)
        val output = output.get().asFile.toPath()
        report(ContractValidator.bundle(contract, output, remoteMode()), contract)
    }
}
