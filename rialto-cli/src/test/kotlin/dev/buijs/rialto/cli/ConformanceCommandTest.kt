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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * Tests `rialto conformance` with this command line itself as the tool under test.
 *
 * The tool under test runs as a separate program, on this JVM with the class path of the tests.
 */
class ConformanceCommandTest {
    @TempDir
    lateinit var work: Path

    /** The JVM options are those of the installed command (rialto-cli/build.gradle.kts): it starts once per contract. */
    private val rialto =
        arrayOf(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-XX:TieredStopAtLevel=1",
            "-XX:+UseSerialGC",
            "-cp",
            System.getProperty("java.class.path"),
            "dev.buijs.rialto.cli.MainKt",
        )

    /** Runs the command line in process and returns its exit code, stdout and stderr. */
    private fun run(vararg args: String): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = run(args.toList(), PrintStream(out), PrintStream(err))
        return Triple(code, out.toString(), err.toString())
    }

    /**
     * Writes a specification to [work] with two test contracts in `valid`, of which only one is really valid.
     *
     * @return the path of the specification
     */
    private fun specWithAFailure(): String {
        val valid = work.resolve("examples/contracts/valid").createDirectories()
        valid
            .resolve(
                "accepted.yaml",
            ).writeText("rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n")
        valid.resolve("rejected.yaml").writeText("- a list\n")
        return work.toString()
    }

    @Test
    fun `this command line passes every test contract of the specification`() {
        // given
        val spec = Path.of(javaClass.getResource("/rialto-spec")!!.toURI()).toString()

        // when
        val (code, out, err) =
            run("conformance", "--spec", spec, "--jobs", "8", "--", *rialto, "validate", "{contract}")

        // then
        assertThat(err).isEmpty()
        assertThat(out.lines()).contains("PASS valid/minimal.yaml", "PASS invalid/unknown-type.yaml")
        assertThat(out.lines().filter { it.startsWith("FAIL") }).isEmpty()
        assertThat(out)
            .containsPattern("""\R\R\d+ passed, 0 failed; command: .* validate \{contract}\R$""")
        assertThat(code).isZero()
    }

    @Test
    fun `a test contract that fails is reported with the reason, and the exit code is 1`() {
        // given
        val spec = specWithAFailure()

        // when
        val (code, out, _) = run("conformance", "--spec", spec, "--", *rialto, "validate")

        // then
        assertThat(out.lines()).contains(
            "PASS valid/accepted.yaml",
            "FAIL valid/rejected.yaml: exit 1, expected 0",
            "1 passed, 1 failed; command: ${rialto.joinToString(" ")} validate",
        )
        assertThat(out).doesNotContain("RIALTO-K001")
        assertThat(code).isEqualTo(1)
    }

    @Test
    fun `verbose shows the output of a failing run under its line`() {
        // given
        val spec = specWithAFailure()

        // when
        val (_, out, _) = run("conformance", "--spec", spec, "--verbose", "--", *rialto, "validate")

        // then
        assertThat(out.lines()).containsSequence(
            "FAIL valid/rejected.yaml: exit 1, expected 0",
            "     error[RIALTO-K001] rejected.yaml: The document is not a mapping but a list (K1.7)",
        )
    }

    @Test
    fun `verbose shows nothing more for a run without output`() {
        // given
        val spec = specWithAFailure()

        // when
        val (code, out, _) = run("conformance", "--spec", spec, "--verbose", "--", "no-such-rialto-tool")

        // then
        val lines = out.lines().filter { it.isNotEmpty() }
        assertThat(lines).hasSize(3)
        assertThat(lines).allMatch { it.startsWith("FAIL valid/") || it.startsWith("0 passed, 2 failed") }
        assertThat(out).contains("cannot start the command")
        assertThat(code).isEqualTo(1)
    }

    @Test
    fun `the arguments after the separator belong to the command, also when they are options of this command line`() {
        // given
        val spec = specWithAFailure()

        // when
        val (code, out, _) = run("conformance", "--spec", spec, "--", *rialto, "validate", "--offline")

        // then
        assertThat(out).contains("command: ${rialto.joinToString(" ")} validate --offline")
        assertThat(code).isEqualTo(1)
    }

    @Test
    fun `a specification without test contracts is an error`() {
        // when
        val (code, out, err) = run("conformance", "--spec", work.toString(), "--", "rialto", "validate")

        // then
        assertThat(code).isEqualTo(1)
        assertThat(out).isEmpty()
        assertThat(err.trim()).isEqualTo("error: no test contracts in ${work.resolve("examples/contracts")}")
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
        strings = [
            "conformance",
            "conformance --spec spec",
            "conformance --spec spec --",
            "conformance -- rialto validate",
            "conformance --spec -- rialto validate",
            "conformance --spec spec --jobs -- rialto",
            "conformance --spec spec --jobs many -- rialto",
            "conformance --spec spec --jobs 0 -- rialto",
            "conformance --spec spec --level starter -- rialto",
            "conformance --spec a --spec b -- rialto",
            "conformance --spec spec extra -- rialto",
        ],
    )
    fun `wrong usage exits with 64`(args: String) {
        // when
        val (code, out, err) = run(*args.split(" ").filter(String::isNotEmpty).toTypedArray())

        // then
        assertThat(code).isEqualTo(64)
        assertThat(out).isEmpty()
        assertThat(err).contains("Usage:", "rialto conformance --spec <dir>")
    }
}
