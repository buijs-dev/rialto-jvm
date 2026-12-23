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

import dev.buijs.rialto.core.sources.api.RemoteChange
import dev.buijs.rialto.core.sources.api.RemoteSources
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * Fetches every remote source of the contract again and pins its new hash in the lock (`rialtoSourcesUpdate`, K4.2).
 *
 * The task fails with Gradle's `--offline`, because it always needs the network. An export without a base has no remote
 * sources. The task then does nothing, also with `--offline`.
 */
@DisableCachingByDefault(
    because = "It fetches remote documents and writes the lock of the contract.",
)
public abstract class SourcesUpdateTask : AbstractRialtoTask() {
    /** Whether the contract is exported from code. [contract] is then the base of the export, which may be absent. */
    @get:Internal
    public abstract val exporting: Property<Boolean>

    @get:Internal
    public abstract val contract: RegularFileProperty

    @TaskAction
    public fun update() {
        refuseAmbiguous()
        if (exporting.getOrElse(false) && !contract.isPresent) {
            logger.lifecycle("No remote sources to update: the export has no base contract (rialto.exportBase)")
            return
        }

        val contract = rootOf(contract)
        if (offline.getOrElse(false)) {
            throw GradleException("$name fetches the remote sources again, so it cannot run with --offline")
        }

        val changes = report(RemoteSources.update(contract), contract)
        changes.forEach { logger.lifecycle(it.toString()) }
        logger.lifecycle(RemoteChange.summary(changes, contract))
    }
}
