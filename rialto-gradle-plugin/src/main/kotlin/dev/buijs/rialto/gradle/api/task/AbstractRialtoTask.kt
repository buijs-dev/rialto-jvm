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

import dev.buijs.rialto.core.api.diagnostics.Outcome
import dev.buijs.rialto.core.api.diagnostics.Severity
import dev.buijs.rialto.core.api.sources.RemoteMode
import dev.buijs.rialto.core.api.sources.RemoteSources
import dev.buijs.rialto.io.api.relativePath
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.logging.LogLevel
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Internal
import org.gradle.work.DisableCachingByDefault
import java.nio.file.Path

/**
 * A Rialto task: in the `rialto` group, aware of Gradle's `--offline`, and failing the build on an error it finds.
 */
@DisableCachingByDefault(because = "A base type: each task says whether its result is cached.")
public abstract class AbstractRialtoTask : DefaultTask() {
    init {
        group = "rialto"
    }

    /** Whether Gradle runs with `--offline`: remote sources come from the cache only (K4.3). */
    @get:Internal
    public abstract val offline: Property<Boolean>

    /** Returns [RemoteMode.OFFLINE] (remote sources from the cache only) with [offline], else [RemoteMode.LOCKED]. */
    protected fun remoteMode(): RemoteMode =
        if (offline.getOrElse(false)) {
            RemoteMode.OFFLINE
        } else {
            RemoteMode.LOCKED
        }

    /**
     * Caches a result only once the lock of [contract] pins all its remote sources ([isPinned]).
     *
     * [contract] is read when Gradle asks, as the properties of a task are not set while it is constructed.
     */
    protected fun cacheWhenPinned(contract: () -> RegularFileProperty) {
        outputs.cacheIf(PINNED) { isPinned(contract()) }
    }

    /** Returns the file of [contract], or fails the build when no contract is set. */
    protected fun rootOf(contract: RegularFileProperty): Path {
        return if (contract.isPresent) {
            contract.get().asFile.toPath()
        } else {
            throw GradleException(
                "No contract is set: set rialto.contract, or rialto.exportSources to export it from annotated code",
            )
        }
    }

    /**
     * Returns the path of each of [inputs] relative to the directory of [contract], in order.
     *
     * Gradle tells the input files apart by their names only, while a pattern of the contract also matches their
     * directories and reads the files in the order of their paths; so the paths belong in the cache key.
     */
    protected fun pathsFrom(
        contract: RegularFileProperty,
        inputs: ConfigurableFileCollection,
    ): Provider<List<String>> =
        contract.zip(inputs.elements) { root, files ->
            files.map { relativePath(root.asFile.parentFile.toPath(), it.asFile.toPath()) }
        }

    /**
     * Logs the diagnostics of [outcome], each at the log level of its severity, and returns its value.
     *
     * Each names its file relative to the directory of [contract], the root, so two fragments with one name are told
     * apart (K5.5); without [contract], by its file name only. With an error it fails the build, counting the errors.
     */
    protected fun <T> report(
        outcome: Outcome<T>,
        contract: Path? = null,
    ): T {
        outcome.diagnostics.forEach {
            val text = contract?.let { root -> it.toString(root.toAbsolutePath().parent) } ?: it.toString()
            logger.log(it.severity.toLogLevel(), text)
        }

        return when (outcome) {
            is Outcome.Ok -> {
                outcome.value
            }
            is Outcome.Nok -> {
                val errors = outcome.diagnostics.count { it.severity == Severity.ERROR }
                throw GradleException("Rialto found $errors error(s); see the messages above.")
            }
        }
    }

    internal companion object {
        /** The reason Gradle shows for caching a task only when [isPinned]. */
        private const val PINNED = "the lock pins every remote source"

        /**
         * Returns whether the lock of [contract] pins all its remote sources; true without a contract.
         *
         * Until then a run writes that lock next to the contract, which a result from the build cache would leave out.
         */
        fun isPinned(contract: RegularFileProperty): Boolean =
            !contract.isPresent || RemoteSources.isPinned(contract.get().asFile.toPath())

        private fun Severity.toLogLevel() =
            when (this) {
                Severity.ERROR -> LogLevel.ERROR
                Severity.WARNING -> LogLevel.WARN
            }
    }
}
