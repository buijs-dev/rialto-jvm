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

import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.sources.api.RemoteMode
import dev.buijs.rialto.core.sources.api.RemoteSources
import dev.buijs.rialto.io.api.relativePath
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.FileSystemLocation
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.logging.LogLevel
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

/**
 * The base of every Rialto task.
 *
 * A Rialto task belongs to the `rialto` group, respects Gradle's `--offline` and fails the build when it finds an
 * error.
 */
@DisableCachingByDefault(because = "A base type: each task says whether its result is cached.")
public abstract class AbstractRialtoTask : DefaultTask() {
    init {
        group = "rialto"
        ambiguous.convention(false)
    }

    /**
     * The directory of the project.
     *
     * It is read when the task is created, because a task that runs from the configuration cache has no project.
     */
    private val projectDirectory: File = project.layout.projectDirectory.asFile

    /** Whether Gradle runs with `--offline`. Remote sources then only come from the cache (K4.3). */
    @get:Internal
    public abstract val offline: Property<Boolean>

    /**
     * Whether the extension names a contract and also sources to export another one from.
     *
     * This is an input, so that a task runs and reports it, instead of being up to date.
     */
    @get:Input
    public abstract val ambiguous: Property<Boolean>

    /**
     * Checks that it is clear which contract the task is for.
     *
     * @throws GradleException when the task is [ambiguous]
     */
    internal fun refuseAmbiguous() {
        if (ambiguous.get()) {
            throw GradleException(
                "Both rialto.contract and rialto.exportSources are set: leave out one of them. " +
                    "What the annotations do not describe goes in rialto.exportBase",
            )
        }
    }

    /** Returns [RemoteMode.OFFLINE] (remote sources from the cache only) with [offline], else [RemoteMode.LOCKED]. */
    internal fun remoteMode(): RemoteMode =
        if (offline.getOrElse(false)) {
            RemoteMode.OFFLINE
        } else {
            RemoteMode.LOCKED
        }

    /**
     * Caches the result of this task only when the lock of [contract] pins all its remote sources ([isPinned]).
     *
     * [contract] is a function, because the properties of a task are not set yet while the task is constructed.
     */
    internal fun cacheWhenPinned(contract: () -> RegularFileProperty) {
        outputs.cacheIf(PINNED) { isPinned(contract()) }
    }

    /**
     * Returns the file of [contract].
     *
     * @throws GradleException when no contract is set
     */
    internal fun rootOf(contract: RegularFileProperty): Path {
        return if (contract.isPresent) {
            contract.get().asFile.toPath()
        } else {
            throw GradleException(
                "No contract is set: set rialto.contract, or rialto.exportSources to export it from annotated code",
            )
        }
    }

    /**
     * Returns every file that a run over [contract] depends on.
     *
     * The provider obtains the files when this task needs them ([ContractInputs]).
     */
    internal fun inputsOf(contract: RegularFileProperty): Provider<List<File>> =
        project.providers.of(ContractInputs::class.java) { it.parameters.contract.set(contract) }

    /**
     * Returns the SHA-256 of each of [inputs], by its path relative to the directory of [contract].
     *
     * These belong in the cache key, because Gradle tells the input files apart by their names only. Without the paths, a
     * file that moves to another directory would not count as a change. Without the hash per path, two files with the
     * same name that swap their contents would not count as one either.
     *
     * A file that does not exist has an empty hash.
     */
    internal fun contentsOf(
        contract: RegularFileProperty,
        inputs: ConfigurableFileCollection,
    ): Provider<Map<String, String>> =
        contract.zip(inputs.elements) { root, files ->
            files.map(FileSystemLocation::getAsFile).associate {
                relativePath(root.asFile.parentFile.toPath(), it.toPath()) to hashOf(it)
            }
        }

    /**
     * Logs the diagnostics of [outcome] and returns its value.
     *
     * Each diagnostic is logged at the log level of its severity. It names its file relative to the directory of
     * [contract], the root. Two fragments with the same file name can therefore be told apart (K5.5).
     *
     * Without [contract], the files are relative to the directory of the project, because two sources can have the same
     * file name too.
     *
     * @throws GradleException when [outcome] has errors, with the number of errors in the message
     */
    internal fun <T> report(
        outcome: Outcome<T>,
        contract: Path? = null,
    ): T {
        val base = contract?.toAbsolutePath()?.parent ?: projectDirectory.toPath()
        outcome.diagnostics.forEach { logger.log(it.severity.toLogLevel(), it.toString(base)) }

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
        /** The reason Gradle shows for caching a task only when [isPinned] returns true. */
        private const val PINNED = "the lock pins every remote source"

        /** Returns the SHA-256 of [file] in hexadecimal, or an empty text when it is no file. */
        private fun hashOf(file: File): String =
            if (file.isFile) {
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.readBytes()))
            } else {
                ""
            }

        /**
         * Returns whether the lock of [contract] pins all its remote sources, or true without a contract.
         *
         * As long as a pin is missing, a run writes the lock next to the contract. A result from the build cache would
         * leave out that lock.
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
