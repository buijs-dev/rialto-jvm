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
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import java.io.File
import java.nio.file.Path

/**
 * Every file a run over the contract depends on ([ContractFiles.inputs]): the contract, its lock, its fragments and
 * its local sources, a pattern as each file it matches. None without a contract.
 *
 * Gradle reads it when a task needs its inputs, not while it configures the build. So the configuration cache keeps
 * the contract, not the files a pattern matched then: a file that a pattern matches later is an input of the next
 * run. And a task reads the inputs of the contract that the tasks before it wrote, such as the exported one.
 */
abstract class ContractInputs : ValueSource<List<File>, ContractInputs.Parameters> {
    interface Parameters : ValueSourceParameters {
        /** The contract: a single file, or the root of a contract over several files (K5). */
        val contract: RegularFileProperty
    }

    override fun obtain(): List<File> {
        val contract = parameters.contract.orNull ?: return emptyList()
        return ContractFiles.inputs(contract.asFile.toPath()).map(Path::toFile)
    }
}
