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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.sources.api.RemoteAccess
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class CommandsTest {
    private val contracts = resourcePath("/rialto-spec/examples/contracts")

    /** Runs the command line in process and returns its exit code, stdout and stderr. */
    private fun run(vararg args: String): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = run(args.toList(), PrintStream(out), PrintStream(err), RemoteAccess(fetch = { fetch(it) }))
        return Triple(code, out.toString(), err.toString())
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = ["--help", "-h", "help", "validate --help", "bundle --output out.yaml --help"])
    fun `help prints the usage on stdout and exits with 0`(args: String) {
        // when
        val (code, out, err) = run(*args.split(" ").toTypedArray())

        // then
        assertThat(code).isZero()
        assertThat(out).startsWith("Usage:").contains("rialto --help | --version")
        assertThat(err).isEmpty()
    }

    @Test
    fun `a file that is not in the jar fails with its name`() {
        // expect
        assertThatThrownBy { resourceText("missing.txt") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("The file 'missing.txt' is not in the jar")
    }

    @Test
    fun `version prints the version of this command line`() {
        // when
        val (code, out, err) = run("--version")

        // then
        assertThat(code).isZero()
        assertThat(out.trim()).matches("rialto \\d+\\.\\d+\\.\\d+(-SNAPSHOT)?")
        assertThat(err).isEmpty()
    }

    @Test
    fun `after a double dash every argument is a contract, also one that starts with dashes, and a single dash`(
        @TempDir
        work: Path,
    ) {
        // given
        val contract = work.resolve("--odd.yaml")
        contracts.resolve("valid/minimal.yaml").toFile().copyTo(contract.toFile())

        // when
        val (code, out, _) = run("validate", "--", contract.toString())
        val dash = run("validate", "-")

        // then
        assertThat(code).isZero()
        assertThat(out).contains("$contract: valid")
        // A single dash is no option either: it is the name of a contract, here one that does not exist.
        assertThat(dash.first).isEqualTo(1)
        assertThat(dash.third).contains("error[RIALTO-K001] -: No such file or directory (K1.7)")
    }

    @Test
    fun `a path that this file system cannot have is wrong usage`() {
        // when
        val (code, _, err) = run("validate", "a\u0000b.yaml")

        // then
        assertThat(code).isEqualTo(64)
        assertThat(err).startsWith("error: 'a\u0000b.yaml' is no path:")
    }

    @Test
    fun `a contract that does not exist is named once, with the reason`(
        @TempDir
        work: Path,
    ) {
        // given
        val missing = work.resolve("missing.yaml").toString()

        // when
        val bundle = run("bundle", "--output", work.resolve("out.yaml").toString(), missing)
        val update = run("sources", "update", missing)

        // then
        assertThat(bundle.third.trim()).isEqualTo("error[RIALTO-K001] missing.yaml: No such file or directory (K1.7)")
        assertThat(update.third.trim()).isEqualTo(bundle.third.trim())
    }

    @Test
    fun `the root of a file system is no contract, and is reported like any other directory`() {
        // given
        val root =
            Path
                .of("")
                .toAbsolutePath()
                .root
                .toString()

        // when
        val results =
            listOf(
                run("validate", root),
                run("bundle", "--output", "out.yaml", root),
                run("sources", "update", root),
            )
        val (code, out, _) = run("validate", "--format", "json", root)

        // then
        assertThat(results).allSatisfy { (code, _, err) ->
            assertThat(code).isEqualTo(1)
            assertThat(err).startsWith("error[RIALTO-K001]")
        }

        assertThat(code).isEqualTo(1)
        assertThat(out).contains("\"RIALTO-K001\"")
    }

    @Test
    fun `a finding names its file relative to the root, so two fragments of one name are told apart (K5_5)`(
        @TempDir
        work: Path,
    ) {
        // given
        work.resolve("contract.rialto.yaml").writeText(
            """
            rialto: "1.0.0"
            info: {name: two, version: 1.0.0}
            include: ["x/*.yaml", "y/*.yaml"]
            """.trimIndent(),
        )
        Files.createDirectories(work.resolve("x"))
        Files.createDirectories(work.resolve("y"))
        work
            .resolve(
                "x/types.yaml",
            ).writeText("rialto: \"1.0.0\"\ntypes:\n  A: {kind: value, properties: {a: {type: Nope}}}\n")
        work
            .resolve(
                "y/types.yaml",
            ).writeText("rialto: \"1.0.0\"\ntypes:\n  B: {kind: value, properties: {b: {type: Nope}}}\n")

        // when
        val (_, _, err) = run("validate", work.resolve("contract.rialto.yaml").toString())

        // then
        assertThat(err).contains("x/types.yaml:3:").contains("y/types.yaml:3:")
    }

    @Test
    fun `an unknown command prints the usage`() {
        // when
        val (code, _, err) = run("generate", "contract.rialto.yaml")

        // then
        assertThat(code).isEqualTo(64)
        assertThat(err).startsWith("error: unknown command generate").contains("Usage:", "rialto validate")
    }

    @Test
    fun `validate reports the codes of an invalid contract and exits with 1`() {
        // given
        val contract = contracts.resolve("invalid/unknown-type.yaml").toString()

        // when
        val (code, _, err) = run("validate", contract)

        // then
        assertThat(code).isEqualTo(1)
        assertThat(err).contains("error[RIALTO-K004]")
    }

    @Test
    fun `bundle writes one valid document for a contract over several files`(
        @TempDir
        work: Path,
    ) {
        // given
        val output = work.resolve("bundled.rialto.yaml")
        val root = contracts.resolve("valid/fragments/contract.rialto.yaml").toString()

        // when
        val (code, out, _) = run("bundle", "--output", output.toString(), root)

        // then
        assertThat(code).isEqualTo(0)
        assertThat(out).contains("bundled into")
        assertThat(run("validate", output.toString()).first).isEqualTo(0)
    }

    @Test
    fun `bundle over the contract itself is refused, and leaves it as it is`(
        @TempDir
        work: Path,
    ) {
        // given
        val contract = work.resolve("contract.rialto.yaml")
        contract.writeText(contracts.resolve("valid/minimal.yaml").readText())
        val before = contract.readText()

        // when
        val (code, _, err) = run("bundle", "--output", contract.toString(), contract.toString())

        // then
        assertThat(code).isEqualTo(1)
        assertThat(err.trim())
            .isEqualTo(
                "error: cannot write $contract: contract.rialto.yaml is read for this contract; write to another file",
            )
        assertThat(contract.readText()).isEqualTo(before)
    }

    @Test
    fun `bundle to a file that cannot be written says so and exits with 1`(
        @TempDir
        work: Path,
    ) {
        // given: the directory of the output is a file.
        val blocker = work.resolve("blocker")
        blocker.writeText("")
        val output = blocker.resolve("bundled.rialto.yaml")
        val root = contracts.resolve("valid/minimal.yaml").toString()

        // when
        val (code, out, err) = run("bundle", "--output", output.toString(), root)

        // then
        assertThat(code).isEqualTo(1)
        assertThat(out).isEmpty()
        assertThat(err).startsWith("error: cannot write $output: ")
        assertThat(err.lines().filter { it.isNotEmpty() }).hasSize(1)
    }

    @Test
    fun `an unexpected failure of the tool is reported as a bug and exits with 70`() {
        // when
        val (code, err) = runWithFailure(IllegalStateException("boom"))

        // then
        assertThat(code).isEqualTo(70)
        assertThat(err)
            .startsWith("error: rialto failed unexpectedly. This is a bug in rialto;")
            .contains("java.lang.IllegalStateException: boom")
    }

    @Test
    fun `a stack that overflows is reported like any other failure of the tool`() {
        // when
        val (code, err) = runWithFailure(StackOverflowError())

        // then
        assertThat(code).isEqualTo(70)
        assertThat(err).startsWith("error: rialto failed unexpectedly.").contains("StackOverflowError")
    }

    /** Runs `rialto --version` with a stdout that throws [failure], and returns the exit code and stderr. */
    private fun runWithFailure(failure: Throwable): Pair<Int, String> {
        val broken =
            object : PrintStream(ByteArrayOutputStream()) {
                override fun println(text: String?) = throw failure
            }

        val err = ByteArrayOutputStream()
        val code = run(listOf("--version"), broken, PrintStream(err))
        return code to err.toString()
    }

    @Test
    fun `sources update without remote sources writes no lock`() {
        // given
        val contract = contracts.resolve("valid/minimal.yaml")

        // when
        val (code, out, _) = run("sources", "update", contract.toString())

        // then
        assertThat(code).isEqualTo(0)
        assertThat(out).contains("0 remote source(s) updated")
        assertThat(contract.resolveSibling("minimal.rialto.lock").exists()).isFalse()
    }

    @TempDir
    lateinit var cache: Path

    /** Serves a remote source. It fails as if there is no network, unless a test replaces it. */
    private var fetch: (URI) -> ByteArray = { error("offline") }
    private val url = "https://x.example/api.json"
    private val api = """{"openapi": "3.1.0", "paths": {}}"""

    @AfterEach
    fun tearDown() {
        System.clearProperty("rialto.cache")
    }

    /** Writes a contract with one remote source to [work] and points the cache at [cache]. */
    private fun remote(work: Path): Path {
        System.setProperty("rialto.cache", cache.toString())
        return work.resolve("contract.rialto.yaml").also {
            it.writeText(
                "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n" +
                    "sources:\n  api: {kind: openapi, path: '$url', version: 1.0.0, status: current}\n",
            )
        }
    }

    @Test
    fun `validate prints valid for each valid contract and fails when one is missing`(
        @TempDir
        work: Path,
    ) {
        // given
        val valid = contracts.resolve("valid/minimal.yaml").toString()
        val missing = work.resolve("missing.yaml").toString()

        // when
        val (code, out, err) = run("validate", valid, missing)

        // then
        assertThat(code).isEqualTo(1)
        assertThat(out).contains("$valid: valid")
        assertThat(err).contains("error[RIALTO-K001] missing.yaml: No such file or directory (K1.7)")
        assertThat(run("validate", "--format", "text", valid).first).isZero()
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
        strings = [
            "",
            "validate",
            "validate --format",
            "validate --format json",
            // --offline belongs to validate, after the command.
            "--offline validate contract.rialto.yaml",
            "sources update --offline contract.rialto.yaml",
            "bundle contract.rialto.yaml",
            "bundle contract.rialto.yaml --output",
            "bundle --output out.yaml",
            "bundle --output out.yaml a.yaml b.yaml",
            "sources",
            "sources pin contract.rialto.yaml",
            "sources update",
            // Options this command line does not know, or that are given twice, are wrong usage too.
            "validate --ofline contract.rialto.yaml",
            "validate --format=json contract.rialto.yaml",
            "validate --format json --format text contract.rialto.yaml",
            "validate --format --offline json contract.rialto.yaml",
            "bundle --output --output contract.rialto.yaml",
            "bundle --offline --offline --output out.yaml contract.rialto.yaml",
            "sources update --offline",
            "sources update --offline contract.rialto.yaml",
        ],
    )
    fun `wrong usage exits with 64`(args: String) {
        // when
        val (code, out, err) = run(*args.split(" ").filter(String::isNotEmpty).toTypedArray())

        // then
        assertThat(code).isEqualTo(64)
        assertThat(out).isEmpty()
        assertThat(err).contains("Usage:")
    }

    @ParameterizedTest(name = "[{0}]")
    @CsvSource(
        value = [
            "validate --ofline a.yaml,                    unknown option --ofline",
            "validate --offline --offline a.yaml,         option --offline is given twice",
            "validate --format json --format json a.yaml, option --format is given twice",
            "validate --format xml a.yaml,                'option --format takes json or text, not xml'",
            "bundle a.yaml --output,                      option --output needs a value",
            "bundle --output --offline a.yaml,            option --output needs a value",
            "bundle --offline --no-validate --output b.yaml a.yaml, --offline and --no-validate exclude each other",
            "--version --bogus,                           --version takes no arguments",
        ],
    )
    fun `wrong usage names the argument that is wrong`(
        args: String,
        message: String,
    ) {
        // when
        val (_, _, err) = run(*args.split(" ").toTypedArray())

        // then
        assertThat(err.lines().first()).isEqualTo("error: $message")
    }

    @Test
    fun `an unknown command of sources is wrong usage, whatever its options`() {
        // when
        val (code, _, err) = run("sources", "pin", "--ofline", "a.yaml")

        // then
        assertThat(code).isEqualTo(64)
        assertThat(err).startsWith("Usage:")
    }

    @Test
    fun `bundle of a contract with errors writes nothing and exits with 1`(
        @TempDir
        work: Path,
    ) {
        // given
        val output = work.resolve("bundled.rialto.yaml")
        val root = contracts.resolve("invalid/fragment-include-missing/contract.rialto.yaml").toString()

        // when
        val (code, out, err) = run("bundle", "--output", output.toString(), root)

        // then
        assertThat(code).isEqualTo(1)
        assertThat(out).doesNotContain("bundled into")
        assertThat(err).contains("error[RIALTO-K007]")
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `bundle validates the contract first, and without validation checks its structure only`(
        @TempDir
        work: Path,
    ) {
        // given: an unknown type, which the JSON Schema does not see
        val output = work.resolve("bundled.rialto.yaml").toString()
        val root = contracts.resolve("invalid/unknown-type.yaml").toString()

        // when
        val (code, out, err) = run("bundle", "--output", output, root)

        // then
        assertThat(code).isEqualTo(1)
        assertThat(out).isEmpty()
        assertThat(err).contains("error[RIALTO-K004]")
        assertThat(Path.of(output).exists()).isFalse()

        // when
        val (unchecked, message, _) = run("bundle", "--no-validate", "--output", output, root)

        // then
        assertThat(unchecked).isZero()
        assertThat(message).contains("bundled into")
        assertThat(Path.of(output).exists()).isTrue()
    }

    @Test
    fun `bundle reads remote sources as validate does, and with offline from the cache only`(
        @TempDir
        work: Path,
    ) {
        // given
        val contract = remote(work).toString()
        val output = work.resolve("bundled.rialto.yaml").toString()
        fetch = { error("offline") }

        // when
        val (code, _, err) = run("bundle", "--offline", "--output", output, contract)

        // then
        assertThat(code).isEqualTo(1)
        assertThat(err).contains("error[RIALTO-S003]").contains("cannot be fetched offline")
        assertThat(run("bundle", "--no-validate", "--output", output, contract).first).isZero()
    }

    @Test
    fun `bundle pins what the contract pins, so the bundle reads the same documents (K4_1, K5_1)`(
        @TempDir
        work: Path,
    ) {
        // given: a source that changes after the bundle was made
        val contract = remote(work).toString()
        val output = work.resolve("out/bundled.rialto.yaml")
        fetch = { api.toByteArray() }

        // when
        val (code, _, _) = run("bundle", "--output", output.toString(), contract)
        fetch = { "$api ".toByteArray() }

        // then
        assertThat(code).isZero()
        assertThat(output.resolveSibling("bundled.rialto.lock").readText())
            .contains("contract: \"bundled.rialto.yaml\"", url)
        assertThat(run("validate", "--offline", output.toString()).first).isZero()
    }

    @Test
    fun `bundle writes the contract as it was validated, also when its file changes meanwhile`(
        @TempDir
        work: Path,
    ) {
        // given: a fetch, which happens during the validation, that changes the contract
        val contract = remote(work)
        val output = work.resolve("bundled.rialto.yaml")
        fetch = {
            contract.writeText("no contract")
            api.toByteArray()
        }

        // when
        val (code, _, _) = run("bundle", "--output", output.toString(), contract.toString())

        // then
        assertThat(code).isZero()
        assertThat(contract.readText()).isEqualTo("no contract")
        assertThat(output.readText()).contains(url)
    }

    @Test
    fun `bundle to a file with the lock of the contract is refused, also without validation (K4_7)`(
        @TempDir
        work: Path,
    ) {
        // given: contract.yaml and contract.rialto.yaml both have the lock contract.rialto.lock
        val contract = remote(work).toString()
        val output = work.resolve("contract.yaml")
        fetch = { api.toByteArray() }
        run("validate", contract)

        listOf("--offline", "--no-validate").forEach { option ->
            // when
            val (code, out, err) = run("bundle", option, "--output", output.toString(), contract)

            // then
            assertThat(code).isEqualTo(1)
            assertThat(out).isEmpty()
            assertThat(err).contains("error[RIALTO-K010]", "it is the lock of contract.rialto.yaml")
            assertThat(output.exists()).isFalse()
        }
    }

    @Test
    fun `validate with offline reads remote sources from the cache only`(
        @TempDir
        work: Path,
    ) {
        // given
        val contract = remote(work).toString()
        fetch = { error("offline") }

        // when
        val (code, _, err) = run("validate", "--offline", contract)

        // then
        assertThat(code).isEqualTo(1)
        assertThat(err).contains("error[RIALTO-S003]").contains("cannot be fetched offline")

        // given
        fetch =
            { uri: URI -> if (uri.toString() == url) api.toByteArray() else error("404") }

        // expect
        assertThat(run("validate", contract).first).isZero()

        // given
        fetch = { error("offline") }

        // expect
        assertThat(run("validate", "--offline", contract).first).isZero()
    }

    @Test
    fun `a run that is interrupted while it fetches exits with 130, without a finding`(
        @TempDir
        work: Path,
    ) {
        // given
        val contract = remote(work)
        fetch = { throw InterruptedException() }

        // when
        val (code, out, err) = run("sources", "update", contract.toString())

        // then
        assertThat(code).isEqualTo(130)
        assertThat(out).isEmpty()
        assertThat(err.trim()).isEqualTo("error: interrupted")
    }

    @Test
    fun `sources update prints each change and the count, and exits with 1 on an error`(
        @TempDir
        work: Path,
    ) {
        // given
        val contract = remote(work)
        fetch = { api.toByteArray() }

        // when
        val (code, out, _) = run("sources", "update", contract.toString())

        // then
        assertThat(code).isZero()
        assertThat(out).contains("$url: new -> ${sha256(api.toByteArray())}")
        assertThat(out).contains("1 remote source(s) updated in contract.rialto.lock")
        assertThat(work.resolve("contract.rialto.lock").readText()).contains(url)

        // given
        fetch = { error("down") }

        // when
        val (failed, failedOut, err) = run("sources", "update", contract.toString())

        // then
        assertThat(failed).isEqualTo(1)
        assertThat(err).contains("error[RIALTO-S003]")
        assertThat(failedOut).doesNotContain("updated in")
    }

    @Test
    fun `a lock that is a directory fails validate and update with RIALTO-K010`(
        @TempDir
        work: Path,
    ) {
        // given
        val contract = remote(work).toString()
        Files.createDirectory(work.resolve("contract.rialto.lock"))

        // when
        val (code, out, _) = run("validate", "--format", "json", contract)

        // then
        assertThat(code).isEqualTo(1)
        val json = JsonMapper().readTree(out)
        val codes = json.at("/contracts/0/diagnostics").values().map { it.path("code").asString() }
        assertThat(json.path("valid").asBoolean()).isFalse()
        assertThat(codes).containsExactly("RIALTO-K010")

        // when
        val (update, _, err) = run("sources", "update", contract)

        // then
        assertThat(update).isEqualTo(1)
        assertThat(err).contains("error[RIALTO-K010]")
    }

    @Test
    fun `errors are printed to stderr and warnings to stdout`() {
        // given
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val at = Location(Path.of("a.yaml"))
        val diagnostics =
            listOf(
                Diagnostic(Severity.ERROR, Code.SCHEMA, "wrong", at),
                Diagnostic(Severity.WARNING, Code.SCHEMA, "careful", at),
            )

        // when
        printDiagnostics(diagnostics, Path.of("contract.rialto.yaml"), PrintStream(out), PrintStream(err))

        // then: each on a line of its own, ended as the platform ends a line
        val end = System.lineSeparator()
        assertThat(err.toString()).isEqualTo("error[RIALTO-K002] a.yaml: wrong (K1.7)$end")
        assertThat(out.toString()).isEqualTo("warning[RIALTO-K002] a.yaml: careful (K1.7)$end")
    }

    /** Returns the SHA-256 of [bytes] in lower-case hex, the form in which the lock pins a document. */
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
