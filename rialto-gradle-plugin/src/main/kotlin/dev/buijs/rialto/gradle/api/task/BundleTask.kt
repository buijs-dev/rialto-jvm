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

import dev.buijs.rialto.core.api.ContractValidator
import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.io.api.relativePath
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

/**
 * Writes the bundled form of the contract as one document (`rialtoBundle`), also for one over several files (K5).
 *
 * It validates the contract first, as `rialto bundle` does: with an error it writes nothing and fails.
 */
@CacheableTask
public abstract class BundleTask : AbstractContractTask() {
    @get:OutputFile
    public abstract val output: RegularFileProperty

    /** Whether [output] is written as JSON, as its name says; an input because Gradle ignores an output's name. */
    @get:Input
    public val json: Provider<Boolean>
        get() = output.locationOnly.map { LocatedDocument.isJson(it.asFile.toPath()) }

    /**
     * The path of [contract] relative to the directory of [output].
     *
     * The bundle rewrites the local source paths relative to [output], so this layout belongs in the cache key;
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
        val contract = rootOf(contract)
        val output = output.get().asFile.toPath()
        report(ContractValidator.bundle(contract, output, remoteMode()), contract)
    }
}
