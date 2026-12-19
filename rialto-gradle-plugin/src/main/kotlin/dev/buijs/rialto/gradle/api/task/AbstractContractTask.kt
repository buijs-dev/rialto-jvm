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

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.work.DisableCachingByDefault

/**
 * A task over the contract of the `rialto` extension, with every file it depends on as its input:
 * `rialtoValidate` and `rialtoBundle`.
 */
@DisableCachingByDefault(because = "A base type: each task says whether its result is cached.")
public abstract class AbstractContractTask : AbstractRialtoTask() {
    init {
        cacheWhenPinned { contract }
    }

    /** The contract: a single file, or the root of a contract over several files (K5). */
    @get:Internal
    public abstract val contract: RegularFileProperty

    /** Every file the result depends on: the contract, its lock, its fragments and its local sources. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val contractInputs: ConfigurableFileCollection

    /** Where each of [contractInputs] lies, see [pathsFrom]. */
    @get:Input
    @get:Optional
    public val contractPaths: Provider<List<String>>
        get() = pathsFrom(contract, contractInputs)
}
