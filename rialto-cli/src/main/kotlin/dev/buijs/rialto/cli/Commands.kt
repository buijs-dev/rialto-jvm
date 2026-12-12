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

import dev.buijs.rialto.core.conformance.Conformance
import dev.buijs.rialto.core.diagnostics.Diagnostic
import dev.buijs.rialto.core.diagnostics.Outcome
import dev.buijs.rialto.core.diagnostics.Severity
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.files.ContractFiles
import dev.buijs.rialto.core.sources.RemoteAccess
import dev.buijs.rialto.core.sources.RemoteMode
import dev.buijs.rialto.core.sources.RemoteSources
import dev.buijs.rialto.core.sources.SourceChange
import dev.buijs.rialto.core.utilities.osMessage
import dev.buijs.rialto.core.validation.ContractValidator
import dev.buijs.rialto.core.validation.ValidContract
import tools.jackson.databind.node.ObjectNode
import java.io.IOException
import java.io.PrintStream
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.io.path.exists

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
70 when rialto itself fails."""

/** The exit code when the tool itself fails (`EX_SOFTWARE`): never the fault of the contract. */
private const val EXIT_UNEXPECTED = 70

/** The exit code on wrong usage (`EX_USAGE`). */
private const val EXIT_USAGE = 64

private const val OFFLINE = "--offline"
private const val FORMAT = "--format"
private const val OUTPUT = "--output"
private const val NO_VALIDATE = "--no-validate"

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
 * The exit code is `0` on success, `1` when a contract has errors or a file cannot be written, `64` on wrong usage
 * (also an argument that is no valid path), and `70` when the tool itself fails.
 *
 * The command line is a thin layer over rialto-core: each command parses its arguments, calls one function of the
 * library ([ContractValidator.validate], [ContractValidator.bundle], [RemoteSources.update], [Conformance.run]) and
 * prints the findings, errors to [stderr] and the rest to [stdout]. It holds no rules of its own, so it gives the same
 * verdict as the Gradle plugin. Taking the streams as arguments, instead of exiting, lets the tests run it in
 * process, and [access] lets them serve remote sources without a network.
 *
 * An exception no command expects is a bug in the tool. It is reported as such, with its stack trace and its own
 * exit code, so a script never takes it for a contract with errors.
 */
fun run(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess = RemoteAccess(),
): Int {
    val arguments = args.drop(1)

    if (wantsHelp(args)) {
        stdout.println(USAGE)
        return 0
    }

    return try {
        when (args.firstOrNull()) {
            "--version" -> {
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
            else -> {
                usage(stderr)
            }
        }
    } catch (e: InvalidPathException) {
        stderr.println("error: '${e.input}' is no path: ${e.reason}")
        EXIT_USAGE
    } catch (e: Exception) {
        stderr.println("error: rialto failed unexpectedly. This is a bug in rialto; please report it:")
        e.printStackTrace(stderr)
        EXIT_UNEXPECTED
    }
}

/** Returns whether help is asked: `-h` or `help` as the command, or `--help` anywhere before a `--`. */
private fun wantsHelp(args: List<String>): Boolean =
    args.firstOrNull() in setOf("-h", "help") || "--help" in args.takeWhile { it != "--" }

/** Returns the version of this command line, as its build wrote it to `version.txt`. */
private fun version(): String =
    Options::class.java
        .getResource("version.txt")!!
        .readText()
        .trim()

/**
 * Runs `rialto validate` and prints the results as text or, with `--format json`, as one JSON document.
 *
 * Both forms validate the same way; they differ only in how they show the results. With `--offline`, remote sources
 * come from the cache only. A contract file that does not exist is an error, not wrong usage.
 */
private fun validate(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess,
): Int {
    val options = Options.of(args, flags = setOf(OFFLINE), valued = setOf(FORMAT)) ?: return usage(stderr)
    val format = options.values[FORMAT] ?: "text"
    if (format !in setOf("json", "text") || options.operands.isEmpty()) {
        return usage(stderr)
    }

    val remote = remoteMode(options)
    val results =
        options.operands.map(Path::of).map { file ->
            Validated(
                file,
                file.takeIf { it.exists() }?.let { ContractValidator.validate(it, remote, access) },
            )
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

/** The outcome of validating one contract, or null when [file] does not exist. */
private data class Validated(
    val file: Path,
    val result: Outcome<ValidContract>?,
) {
    val valid: Boolean get() = result is Outcome.Ok
}

/** Prints the findings of each contract, followed by `<file>: valid` when it is valid. */
private fun printText(
    results: List<Validated>,
    stdout: PrintStream,
    stderr: PrintStream,
) = results.forEach { (file, result) ->
    if (result == null) {
        stderr.println("error: $file not found")
    } else {
        printDiagnostics(result.diagnostics, file, stdout, stderr)
        if (result is Outcome.Ok) {
            stdout.println("$file: valid")
        }
    }
}

/**
 * Prints the results of `rialto validate --format json` as one JSON document on stdout.
 *
 * The document is meant for tools such as editors and CI annotations. Its form is described in docs/diagnostics.md;
 * the specification lists it as informative.
 */
private fun printJson(
    results: List<Validated>,
    stdout: PrintStream,
) {
    val root = ContractMapper.json.createObjectNode()
    // `valid` first, as in the specification's form, so a reader sees the outcome before the details.
    root.put(JsonFields.VALID, results.all { it.valid })
    val contracts = root.putArray(JsonFields.CONTRACTS)
    results.forEach { validated ->
        val (file, result) = validated
        val entry = contracts.addObject().put(JsonFields.FILE, file.toString())
        entry.put(JsonFields.VALID, validated.valid)
        val diagnostics = entry.putArray(JsonFields.DIAGNOSTICS)
        if (result == null) {
            // Not a finding of the contract, so no code; the other fields are null when unknown, as for any finding.
            diagnostics
                .addObject()
                .put(JsonFields.SEVERITY, Severity.ERROR.label)
                .putNull(JsonFields.CODE)
                .putNull(JsonFields.REQUIREMENT)
                .put(JsonFields.FILE, file.toString())
                .putNull(JsonFields.LINE)
                .putNull(JsonFields.COLUMN)
                .put(JsonFields.POINTER, "")
                .put(JsonFields.MESSAGE, "$file not found")
                .putNull(JsonFields.HINT)
        } else {
            result.diagnostics.forEach { diagnostics.add(json(it)) }
        }
    }

    stdout.println(ContractMapper.json.writerWithDefaultPrettyPrinter().writeValueAsString(root))
}

private fun json(diagnostic: Diagnostic): ObjectNode {
    val node = ContractMapper.json.createObjectNode()
    node.put(JsonFields.SEVERITY, diagnostic.severity.label)
    node.put(JsonFields.CODE, diagnostic.id)
    node.put(JsonFields.REQUIREMENT, diagnostic.requirement)
    node.put(JsonFields.FILE, diagnostic.location.file.toString())
    node.put(JsonFields.LINE, diagnostic.location.line)
    node.put(JsonFields.COLUMN, diagnostic.location.column)
    node.put(JsonFields.POINTER, diagnostic.location.pointer)
    node.put(JsonFields.MESSAGE, diagnostic.message)
    node.put(JsonFields.HINT, diagnostic.hint)
    return node
}

/**
 * Runs `rialto bundle`: writes the bundled form of a contract over several files (K5) once the contract is valid.
 *
 * With `--offline`, remote sources come from the cache only; with `--no-validate`, only the structure of the contract
 * is checked and no sources are read.
 */
private fun bundle(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess,
): Int {
    val options =
        Options.of(args, flags = setOf(OFFLINE, NO_VALIDATE), valued = setOf(OUTPUT)) ?: return usage(stderr)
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

/** Runs `rialto sources update <contract>`: fetches the remote sources again and pins their new hashes. */
private fun sources(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    access: RemoteAccess,
): Int {
    val options = Options.of(args.drop(1))
    val operand = options?.operands?.singleOrNull()
    if (args.firstOrNull() != "update" || operand == null) {
        return usage(stderr)
    }

    val contract = Path.of(operand)
    val outcome = RemoteSources.update(contract, access)
    printDiagnostics(outcome.diagnostics, contract, stdout, stderr)

    return when (outcome) {
        is Outcome.Nok -> {
            1
        }
        is Outcome.Ok -> {
            outcome.value.forEach { stdout.println(it) }

            stdout.println(SourceChange.summary(outcome.value, contract))
            0
        }
    }
}

internal fun usage(stderr: PrintStream): Int {
    stderr.println(USAGE)
    return EXIT_USAGE
}

/**
 * Prints [diagnostics]: errors to [stderr] and all others to [stdout].
 *
 * Each names its file relative to the directory of [contract], the root, so two fragments with one name are told
 * apart (K5.5).
 */
internal fun printDiagnostics(
    diagnostics: List<Diagnostic>,
    contract: Path,
    stdout: PrintStream,
    stderr: PrintStream,
) {
    val base = contract.toAbsolutePath().parent
    diagnostics.forEach { (if (it.severity == Severity.ERROR) stderr else stdout).println(it.toString(base)) }
}
