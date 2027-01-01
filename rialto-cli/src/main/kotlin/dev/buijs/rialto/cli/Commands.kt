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

import dev.buijs.rialto.core.contract.api.ContractFiles
import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.contract.api.ValidContract
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.sources.api.RemoteAccess
import dev.buijs.rialto.core.sources.api.RemoteChange
import dev.buijs.rialto.core.sources.api.RemoteMode
import dev.buijs.rialto.core.sources.api.RemoteSources
import dev.buijs.rialto.io.api.osMessage
import tools.jackson.core.util.DefaultIndenter
import tools.jackson.core.util.DefaultPrettyPrinter
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.io.IOException
import java.io.PrintStream
import java.nio.file.InvalidPathException
import java.nio.file.Path

private const val USAGE = """Usage:
  rialto validate [--offline] [--format json] <contract>...
  rialto bundle [--offline | --no-validate] --output <file> <contract>
  rialto sources update <contract>
  rialto conformance --spec <dir> [--jobs <n>] [--verbose] -- <command>...
  rialto --help | --version

-- ends the options: every argument after it is a contract, also one that starts with -.

--offline (validate, bundle): remote sources from the cache only.
--no-validate (bundle): check the structure of the contract only, and read no sources.
--format json (validate): one JSON document on stdout instead of text (docs/diagnostics.md).

conformance runs <command> once per test contract of the specification in <dir>, a checkout of rialto-spec or its
unpacked artifact. {contract} in the command is the path of the test contract; without it the path comes last.
--jobs <n>: <n> test contracts at a time. --verbose: the output of each failing run.

Exit code 0 on success, 1 when a contract has errors or a file cannot be written, 64 on wrong usage,
70 when rialto itself fails, 130 when interrupted."""

/** The exit code when rialto itself fails, which is never the fault of the contract (`EX_SOFTWARE`). */
private const val EXIT_UNEXPECTED = 70

/** The exit code of an interrupted run, the same as a shell gives for Ctrl+C. */
private const val EXIT_INTERRUPTED = 130

/** The exit code on wrong usage (`EX_USAGE`). */
private const val EXIT_USAGE = 64

private const val OFFLINE = "--offline"
private const val FORMAT = "--format"
private const val OUTPUT = "--output"
private const val NO_VALIDATE = "--no-validate"

/** Writes the JSON of `--format json`. */
private val JSON = JsonMapper()

/** Indents that JSON, with `\n` as the line break on every platform. */
private val PRETTY_JSON = JSON.writer().with(DefaultPrettyPrinter().withObjectIndenter(DefaultIndenter("  ", "\n")))

/** The fields of the output of `rialto validate --format json`, in the form of the specification. */
private object JsonFields {
    const val VALID = "valid"
    const val CONTRACTS = "contracts"
    const val DIAGNOSTICS = "diagnostics"
    const val SEVERITY = "severity"
    const val CODE = "code"
    const val REQUIREMENT = "requirement"
    const val FILE = "file"
    const val LINE = "line"
    const val COLUMN = "column"
    const val POINTER = "pointer"
    const val MESSAGE = "message"
    const val HINT = "hint"
}

/**
 * Runs the `rialto` command line and returns its exit code.
 *
 * **Exit codes.** The result is one of these:
 *
 * - `0` on success
 * - `1` when a contract has errors, a test contract fails or a file cannot be written
 * - `64` on wrong usage, which includes an argument that is not a valid path
 * - `70` when rialto itself fails
 * - `130` when the run is interrupted
 *
 * **Commands.** The command line is a thin layer over rialto-core. Each command parses its arguments, calls the library
 * and prints the findings, for example with [ContractValidator.validate] or [RemoteSources.update]. The command line
 * has no rules for contracts of its own, so it gives the same verdict as the Gradle plugin.
 *
 * **Output.** Errors go to [stderr] and all other output goes to [stdout]. With `--format json`, the findings are part
 * of the JSON document on [stdout].
 *
 * **Tests.** This function takes its streams as arguments and does not exit, so tests can run it in process. With
 * [access], tests serve remote sources without a network.
 *
 * **Bugs in rialto.** An exception that no command expects is a bug in rialto. It is reported with its stack trace and
 * its own exit code, so that a script does not mistake it for a contract with errors.
 */
internal fun run(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess = RemoteAccess(),
): Int {
    if (wantsHelp(args)) {
        stdout.println(USAGE)
        return 0
    }

    return try {
        command(args, stdout, stderr, access)
    } catch (e: WrongUsage) {
        stderr.println("error: ${e.message}")
        stderr.println()
        usage(stderr)
    } catch (e: InvalidPathException) {
        stderr.println("error: '${e.input}' is no path: ${e.reason}")
        EXIT_USAGE
    } catch (_: InterruptedException) {
        stderr.println("error: interrupted")
        EXIT_INTERRUPTED
    } catch (e: Exception) {
        unexpected(e, stderr)
    } catch (e: StackOverflowError) {
        // A document or contract that is nested deeper than the stack of this thread allows.
        unexpected(e, stderr)
    }
}

/**
 * Runs the command that [args] start with, and returns its exit code.
 *
 * @throws WrongUsage when there is no such command, or when its arguments are wrong
 */
private fun command(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess,
): Int {
    val arguments = args.drop(1)
    return when (args.firstOrNull()) {
        "--version" -> {
            if (arguments.isNotEmpty()) {
                throw WrongUsage("--version takes no arguments")
            }

            stdout.println("rialto ${version()}")
            0
        }
        "validate" -> {
            validate(arguments, stdout, stderr, access)
        }
        "bundle" -> {
            bundle(arguments, stdout, stderr, access)
        }
        "sources" -> {
            sources(arguments, stdout, stderr, access)
        }
        "conformance" -> {
            conformance(arguments, stdout, stderr)
        }
        null -> {
            usage(stderr)
        }
        else -> {
            throw WrongUsage("unknown command ${args.first()}")
        }
    }
}

/** Reports [e] as a bug in rialto, with its stack trace, and returns the exit code. */
private fun unexpected(
    e: Throwable,
    stderr: PrintStream,
): Int {
    stderr.println("error: rialto failed unexpectedly. This is a bug in rialto; please report it:")
    e.printStackTrace(stderr)
    return EXIT_UNEXPECTED
}

/** Returns whether [args] ask for help, with `-h` or `help` as the command or `--help` anywhere before a `--`. */
private fun wantsHelp(args: List<String>): Boolean =
    args.firstOrNull() in setOf("-h", "help") || "--help" in args.takeWhile { it != "--" }

/** Returns the version of this command line, as its build wrote it to `version.txt`. */
private fun version(): String = resourceText("version.txt").trim()

/**
 * Returns the text of the file [name] in the jar of this command line.
 *
 * @throws IllegalStateException when the jar has no such file
 */
internal fun resourceText(name: String): String =
    checkNotNull(Options::class.java.getResource(name)) { "The file '$name' is not in the jar" }.readText()

/**
 * Runs `rialto validate` and prints the results as text, or as one JSON document with `--format json`.
 *
 * Both forms validate the contracts in the same way. With `--offline`, remote sources only come from the cache. A
 * contract file that does not exist gives exit code `1`, as a contract with errors does, and not the code for wrong
 * usage.
 */
private fun validate(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess,
): Int {
    val options = Options.of(args, flags = setOf(OFFLINE), valued = setOf(FORMAT))
    val format = options.values[FORMAT] ?: "text"
    if (format !in setOf("json", "text")) {
        throw WrongUsage("option $FORMAT takes json or text, not $format")
    }

    if (options.operands.isEmpty()) {
        return usage(stderr)
    }

    val remote = remoteMode(options)
    val results =
        options.operands.map(Path::of).map { file ->
            Validated(file, ContractValidator.validate(file, remote, access))
        }

    if (format == "json") {
        printJson(results, stdout)
    } else {
        printText(results, stdout, stderr)
    }

    return if (results.all { it.valid }) 0 else 1
}

/** Returns [RemoteMode.OFFLINE] (remote sources from the cache only) with `--offline`, else [RemoteMode.LOCKED]. */
private fun remoteMode(options: Options): RemoteMode =
    if (OFFLINE in options.flags) RemoteMode.OFFLINE else RemoteMode.LOCKED

/** The outcome of validating the contract at [file]. */
private data class Validated(
    val file: Path,
    val result: Outcome<ValidContract>,
) {
    val valid: Boolean get() = result is Outcome.Ok
}

/** Prints the findings of each contract, followed by `<file>: valid` when it is valid. */
private fun printText(
    results: List<Validated>,
    stdout: PrintStream,
    stderr: PrintStream,
) = results.forEach { (file, result) ->
    printDiagnostics(result.diagnostics, file, stdout, stderr)
    if (result is Outcome.Ok) {
        stdout.println("$file: valid")
    }
}

/**
 * Prints the results of `rialto validate --format json` as one JSON document on [stdout].
 *
 * The document is meant for tools such as editors and CI annotations. docs/diagnostics.md describes its form, which is
 * informative in the specification.
 */
private fun printJson(
    results: List<Validated>,
    stdout: PrintStream,
) {
    val root = JSON.createObjectNode()
    // `valid` first, as in the specification's form, so a reader sees the outcome before the details.
    root.put(JsonFields.VALID, results.all { it.valid })
    val contracts = root.putArray(JsonFields.CONTRACTS)
    results.forEach { validated ->
        val (file, result) = validated
        val entry = contracts.addObject().put(JsonFields.FILE, file.toString())
        entry.put(JsonFields.VALID, validated.valid)
        val diagnostics = entry.putArray(JsonFields.DIAGNOSTICS)
        val base = directoryOf(file)
        result.diagnostics.forEach { diagnostics.add(json(it, base)) }
    }

    // JSON is UTF-8 on every platform, whatever encoding the terminal has.
    stdout.write(PRETTY_JSON.writeValueAsBytes(root))
    stdout.write("\n".encodeToByteArray())
    stdout.flush()
}

/** Returns the JSON fields of [diagnostic], with its file relative to [base] as in the text output. */
private fun json(
    diagnostic: Diagnostic,
    base: Path,
): ObjectNode {
    val node = JSON.createObjectNode()
    node.put(JsonFields.SEVERITY, diagnostic.severity.label)
    node.put(JsonFields.CODE, diagnostic.id)
    node.put(JsonFields.REQUIREMENT, diagnostic.requirement)
    node.put(JsonFields.FILE, diagnostic.location.fileFrom(base))
    node.put(JsonFields.LINE, diagnostic.location.line)
    node.put(JsonFields.COLUMN, diagnostic.location.column)
    node.put(JsonFields.POINTER, diagnostic.location.pointer)
    node.put(JsonFields.MESSAGE, diagnostic.message)
    node.put(JsonFields.HINT, diagnostic.hint)
    return node
}

/**
 * Runs `rialto bundle`, which writes a contract over several files as one document (K5).
 *
 * The contract is validated first, and a contract with errors is not written. With `--offline`, remote sources only
 * come from the cache. With `--no-validate`, only the structure of the contract is checked and no sources are read.
 */
private fun bundle(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess,
): Int {
    val options = Options.of(args, flags = setOf(OFFLINE, NO_VALIDATE), valued = setOf(OUTPUT))
    if (options.flags.containsAll(setOf(OFFLINE, NO_VALIDATE))) {
        throw WrongUsage("$OFFLINE and $NO_VALIDATE exclude each other")
    }

    val output = options.values[OUTPUT]?.let(Path::of) ?: return usage(stderr)
    val contract = options.operands.singleOrNull()?.let(Path::of) ?: return usage(stderr)
    val outcome =
        try {
            if (NO_VALIDATE in options.flags) {
                ContractFiles.bundle(contract, output)
            } else {
                ContractValidator.bundle(contract, output, remoteMode(options), access)
            }
        } catch (e: IOException) {
            stderr.println("error: cannot write $output: ${osMessage(e)}")
            return 1
        }

    printDiagnostics(outcome.diagnostics, contract, stdout, stderr)

    return when (outcome) {
        is Outcome.Nok -> {
            1
        }
        is Outcome.Ok -> {
            stdout.println("$contract: bundled into $output")
            0
        }
    }
}

/** Runs `rialto sources update <contract>`, which fetches the remote sources again and pins their new hashes. */
private fun sources(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess,
): Int {
    if (args.firstOrNull() != "update") {
        return usage(stderr)
    }

    val contract =
        Options
            .of(args.drop(1))
            .operands
            .singleOrNull()
            ?.let(Path::of) ?: return usage(stderr)
    val outcome = RemoteSources.update(contract, access)
    printDiagnostics(outcome.diagnostics, contract, stdout, stderr)

    return when (outcome) {
        is Outcome.Nok -> {
            1
        }
        is Outcome.Ok -> {
            outcome.value.forEach { stdout.println(it) }

            stdout.println(RemoteChange.summary(outcome.value, contract))
            0
        }
    }
}

/** Returns the directory of [contract]. Findings name their files relative to this directory. */
private fun directoryOf(contract: Path): Path {
    val file = contract.toAbsolutePath()
    // The root of a file system is in no directory.
    return file.parent ?: file
}

internal fun usage(stderr: PrintStream): Int {
    stderr.println(USAGE)
    return EXIT_USAGE
}

/**
 * Prints the errors of [diagnostics] to [stderr] and all others to [stdout].
 *
 * Each finding names its file relative to the directory of [contract], the root. Two fragments with the same file name
 * can therefore be told apart (K5.5).
 */
internal fun printDiagnostics(
    diagnostics: List<Diagnostic>,
    contract: Path,
    stdout: PrintStream,
    stderr: PrintStream,
) {
    val base = directoryOf(contract)
    diagnostics.forEach { (if (it.severity == Severity.ERROR) stderr else stdout).println(it.toString(base)) }
}
