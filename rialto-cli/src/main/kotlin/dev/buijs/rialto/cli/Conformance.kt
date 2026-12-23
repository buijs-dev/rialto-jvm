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

package dev.buijs.rialto.cli

import dev.buijs.rialto.io.api.relativePath
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * The result of running the command for one test contract.
 *
 * @property name the path of the test contract relative to `examples/contracts`, such as `invalid/unknown-type.yaml`
 * @property failure why the test contract failed, or null when it passed
 * @property output what the command printed, with stdout and stderr together
 */
internal data class ConformanceResult(
    val name: String,
    val failure: String?,
    val output: String,
) {
    val passed: Boolean get() = failure == null
}

/**
 * The settings of a conformance run.
 *
 * @property jobs how many test contracts run at the same time. Use more than one only for a command whose runs share
 *   nothing, such as `validate`.
 * @property timeout how long the command gets for one test contract. A run that takes longer is stopped and fails.
 * @property processes the running commands, which are stopped when the JVM ends before the run does
 */
internal class ConformanceOptions(
    val jobs: Int = 1,
    val timeout: Duration = Conformance.TIMEOUT,
    val processes: ConformanceProcesses = ConformanceProcesses(),
) {
    init {
        require(jobs > 0) { "jobs must be at least 1, but is $jobs" }

        require(timeout.isPositive) { "timeout must be positive, but is $timeout" }
    }
}

/**
 * Runs a command for every test contract of the specification and judges whether the command conforms.
 *
 * **Test contracts.** Each test contract is a small contract that is valid or invalid. An invalid one starts with
 * `# expect: RIALTO-…` lines, which name the codes it must be rejected with.
 *
 * **Command.** The command can be any program in any language, such as `rialto validate` or a tool of someone else. It
 * conforms when every test contract passes:
 *
 * - A valid test contract passes when the command exits with 0.
 * - An invalid test contract passes when the command exits with another status and its output names every expected
 *   code.
 *
 * An invalid test contract that names no expected code always fails.
 */
internal object Conformance {
    /** Where the test contracts are, in a checkout of rialto-spec or in its unpacked artifact. */
    const val CONTRACTS = "examples/contracts"

    /** The file name of the root of a test contract over several files, which has a directory of its own. */
    private const val ROOT_FILE = "contract.rialto.yaml"

    /** How long the command gets for one test contract. */
    val TIMEOUT: Duration = Duration.ofSeconds(60)

    /** The placeholder in a command that is replaced by the path of the test contract. */
    private const val PLACEHOLDER = "{contract}"

    /** A leading comment line of an invalid test contract that names a code it must be rejected with. */
    private val EXPECT = Regex("""^# expect: (RIALTO-[A-Z]\d{3})""")

    /**
     * Runs [command] for every test contract below [spec] and returns the results.
     *
     * **Order.** The valid test contracts come first and the invalid ones second. Both groups are sorted by path.
     *
     * **Directory.** The command runs in the directory of the test contract.
     *
     * **Arguments.** Each `{contract}` in the command is replaced by the absolute path of the test contract. Without a
     * `{contract}`, that path is added as the last argument.
     *
     * @param spec the directory that holds [CONTRACTS], which is a checkout of rialto-spec or its unpacked artifact
     * @return one result per test contract, or an empty list when [spec] has no test contracts
     * @throws InterruptedException when the run is interrupted or stopped, which also stops its commands
     */
    fun run(
        spec: Path,
        command: List<String>,
        options: ConformanceOptions = ConformanceOptions(),
    ): List<ConformanceResult> {
        require(command.isNotEmpty()) { "The command is empty" }

        val contracts = spec.resolve(CONTRACTS)
        val testContracts =
            testContracts(contracts, Kind.VALID) + testContracts(contracts, Kind.INVALID)
        val runnable = withAbsoluteProgram(command)

        return options.processes.use { results(testContracts, runnable, options) }
    }

    /** Returns the result of each of [testContracts]. The jobs of [options] say how many run at the same time. */
    private fun results(
        testContracts: List<TestContract>,
        command: List<String>,
        options: ConformanceOptions,
    ): List<ConformanceResult> {
        val pool = Executors.newFixedThreadPool(options.jobs)
        try {
            val tasks = testContracts.map { Callable { result(it, command, options) } }

            return pool.invokeAll(tasks).map { it.get() }
        } finally {
            // On an interrupt, invokeAll interrupts the runs that are still going, once, and they stop their commands;
            // wait until they have. Not shutdownNow: a second interrupt would cut short the wait of a run for its
            // stopped command, which then outlives the run.
            pool.shutdown()
            pool.awaitTermination(ConformanceProcesses.STOP_SECONDS, TimeUnit.SECONDS)
        }
    }

    /**
     * Whether a test contract must be accepted or rejected.
     *
     * @property directory the name of the directory that holds the test contracts of this kind
     */
    private enum class Kind(
        val directory: String,
    ) {
        VALID("valid"),
        INVALID("invalid"),
    }

    private class TestContract(
        val kind: Kind,
        val name: String,
        val file: Path,
    )

    /** The outcome of running the command for one test contract. */
    private sealed class Execution {
        /** The command ran to its end. */
        data class Finished(
            val status: Int,
            val output: String,
        ) : Execution()

        /** The command did not start or did not end in time, and [reason] says which. */
        data class Unfinished(
            val reason: String,
        ) : Execution()
    }

    /**
     * Returns the test contracts of [kind] below [contracts], sorted by path.
     *
     * A test contract is a `.yaml` file in the directory of its kind. A test contract over several files has a
     * subdirectory there, and its root is `contract.rialto.yaml`.
     */
    private fun testContracts(
        contracts: Path,
        kind: Kind,
    ): List<TestContract> {
        val directory = contracts.resolve(kind.directory)
        if (!directory.isDirectory()) {
            return emptyList()
        }

        val files =
            Files.list(directory).use { entries ->
                entries.toList().mapNotNull { entry ->
                    when {
                        entry.isRegularFile() && entry.name.endsWith(".yaml") -> entry
                        entry.resolve(ROOT_FILE).isRegularFile() -> entry.resolve(ROOT_FILE)
                        else -> null
                    }
                }
            }

        return files
            .map { TestContract(kind, relativePath(contracts, it), it) }
            .sortedBy { it.name }
    }

    /**
     * Returns [command] with an absolute path to its program when the program is a path to an existing file.
     *
     * Every run has its own working directory, so a relative path would no longer lead to the program. A program
     * without a directory, such as `rialto`, is not changed and is looked up on the `PATH`.
     */
    private fun withAbsoluteProgram(command: List<String>): List<String> {
        val program = Path.of(command.first())
        if (program.parent == null || !program.exists()) {
            return command
        }

        return listOf(program.toAbsolutePath().toString()) + command.drop(1)
    }

    private fun result(
        contract: TestContract,
        command: List<String>,
        options: ConformanceOptions,
    ): ConformanceResult =
        when (val execution = execute(command, contract.file, options)) {
            is Execution.Unfinished -> {
                ConformanceResult(contract.name, execution.reason, "")
            }
            is Execution.Finished -> {
                ConformanceResult(contract.name, judge(contract, execution), execution.output)
            }
        }

    /**
     * Runs [command] for the test contract [file] in the directory of that file.
     *
     * The output of the command goes to a temporary file, which is deleted afterward.
     */
    private fun execute(
        command: List<String>,
        file: Path,
        options: ConformanceOptions,
    ): Execution {
        val timeout = options.timeout
        val processes = options.processes
        val output = Files.createTempFile("rialto-conformance", ".txt")
        try {
            val process =
                try {
                    processes.start(
                        ProcessBuilder(arguments(command, file))
                            .directory(file.parent.toFile())
                            .redirectErrorStream(true)
                            .redirectOutput(output.toFile()),
                    ) ?: return Execution.Unfinished("the run was stopped")
                } catch (e: IOException) {
                    return Execution.Unfinished("cannot start the command: ${e.message}")
                }

            return try {
                if (process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    Execution.Finished(process.exitValue(), output.readText())
                } else {
                    Execution.Unfinished("timed out after ${timeout.toSeconds()} s")
                }
            } finally {
                // Also on a timeout and an interrupt, so the command no longer writes to the output that is deleted.
                processes.end(process)
            }
        } finally {
            Files.deleteIfExists(output)
        }
    }

    /**
     * Returns [command] with each `{contract}` replaced by the absolute path of [file].
     *
     * Without a `{contract}`, the path is added as the last argument.
     */
    private fun arguments(
        command: List<String>,
        file: Path,
    ): List<String> {
        val path = file.toAbsolutePath().toString()
        return if (command.none { PLACEHOLDER in it }) {
            command + path
        } else {
            command.map { it.replace(PLACEHOLDER, path) }
        }
    }

    /** Returns why [contract] failed, or null when it passed. */
    private fun judge(
        contract: TestContract,
        execution: Execution.Finished,
    ): String? =
        when (contract.kind) {
            Kind.VALID -> judgeValid(execution)
            Kind.INVALID -> judgeInvalid(expectedCodes(contract.file), execution)
        }

    private fun judgeValid(execution: Execution.Finished): String? {
        return if (execution.status == 0) {
            null
        } else {
            "exit ${execution.status}, expected 0"
        }
    }

    private fun judgeInvalid(
        codes: List<String>,
        execution: Execution.Finished,
    ): String? {
        if (codes.isEmpty()) {
            return "names no expected code (# expect: RIALTO-…)"
        }

        if (execution.status == 0) {
            return "exit 0, expected a failure with ${codes.joinToString(", ")}"
        }

        val missing = codes.filterNot { Regex("""\b$it\b""").containsMatchIn(execution.output) }
        return if (missing.isNotEmpty()) {
            "missing ${missing.joinToString(", ")}"
        } else {
            null
        }
    }

    /** Returns the codes that the `# expect:` lines name, among the leading comment lines of [file]. */
    private fun expectedCodes(file: Path): List<String> =
        file
            // A test contract may hold bytes that are not UTF-8, which `readLines` refuses.
            .readText()
            .lines()
            .takeWhile { it.startsWith("#") }
            .mapNotNull { EXPECT.find(it)?.groupValues?.get(1) }
}
