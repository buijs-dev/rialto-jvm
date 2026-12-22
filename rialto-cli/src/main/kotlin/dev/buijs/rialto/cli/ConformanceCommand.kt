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

import java.io.PrintStream
import java.nio.file.Path

/**
 * Runs `rialto conformance --spec <dir> [--jobs <n>] [--verbose] -- <command>...` and returns its exit code.
 *
 * The command runs once per test contract of the specification. The output says for each test contract whether it
 * passed.
 *
 * The exit code is `0` when every test contract passed and `1` when one failed or there are none. Wrong usage gives
 * `64`.
 *
 * @throws InterruptedException when the run is interrupted
 */
internal fun conformance(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
): Int {
    val arguments = ConformanceArguments.of(args) ?: return usage(stderr)
    val results = Conformance.run(arguments.spec, arguments.command, ConformanceOptions(arguments.jobs))
    if (results.isEmpty()) {
        stderr.println("error: no test contracts in ${arguments.spec.resolve(Conformance.CONTRACTS)}")
        return 1
    }

    results.forEach { printResult(it, arguments.verbose, stdout) }
    val failed = results.count { !it.passed }
    val passed = results.size - failed
    stdout.println()
    stdout.println("$passed passed, $failed failed; command: ${arguments.command.joinToString(" ")}")
    return if (failed == 0) 0 else 1
}

/** Prints `PASS <name>` or `FAIL <name>: <why>`. With [verbose], the output of a failed run follows. */
private fun printResult(
    result: ConformanceResult,
    verbose: Boolean,
    stdout: PrintStream,
) {
    if (result.passed) {
        stdout.println("PASS ${result.name}")
        return
    }

    stdout.println("FAIL ${result.name}: ${result.failure}")
    if (verbose && result.output.isNotBlank()) {
        result.output
            .trim()
            .lines()
            .forEach { stdout.println("     $it") }
    }
}

/** The arguments of `rialto conformance`, which are the options before `--` and the [command] after it. */
internal class ConformanceArguments(
    val spec: Path,
    val jobs: Int,
    val verbose: Boolean,
    val command: List<String>,
) {
    companion object {
        /**
         * Parses [args], or returns null on wrong usage.
         *
         * Examples of wrong usage are a missing `--spec`, no command after `--`, an unknown option and a `--jobs` below
         * 1.
         */
        fun of(args: List<String>): ConformanceArguments? {
            val separator = args.indexOf("--")
            if (separator < 0) {
                return null
            }

            val command = args.drop(separator + 1)
            if (command.isEmpty()) {
                return null
            }

            val options =
                Options
                    .of(args.take(separator), flags = setOf(VERBOSE), valued = setOf(SPEC, JOBS))
                    ?.takeIf { it.operands.isEmpty() }
                    ?: return null

            val spec = options.values[SPEC] ?: return null
            val jobs = options.values[JOBS]?.let { positiveNumber(it) ?: return null } ?: 1
            return ConformanceArguments(Path.of(spec), jobs, VERBOSE in options.flags, command)
        }

        private const val SPEC = "--spec"
        private const val JOBS = "--jobs"
        private const val VERBOSE = "--verbose"

        /** Returns [text] as a number of at least 1, or null when it is not such a number. */
        private fun positiveNumber(text: String): Int? {
            val number = text.toIntOrNull() ?: return null
            if (number < 1) {
                return null
            }

            return number
        }
    }
}
