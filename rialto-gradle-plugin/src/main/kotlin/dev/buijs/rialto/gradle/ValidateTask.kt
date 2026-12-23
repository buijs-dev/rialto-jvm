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
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/**
 * Validates the contract as `rialto validate` does (`rialtoValidate`).
 *
 * A validation has no output of its own, so the task writes a file in the directory [marker] when it succeeds. With
 * that file, Gradle can keep the task up to date and cache it. An unchanged contract is then not validated again.
 */
@CacheableTask
public abstract class ValidateTask : AbstractContractTask() {
    @get:OutputDirectory
    public abstract val marker: DirectoryProperty

    @TaskAction
    public fun validate() {
        refuseAmbiguous()
        val contract = rootOf(contract)
        report(ContractValidator.validate(contract, remoteMode()), contract)
        marker
            .get()
            .asFile
            .resolve("valid")
            .writeText("ok\n")
    }
}
