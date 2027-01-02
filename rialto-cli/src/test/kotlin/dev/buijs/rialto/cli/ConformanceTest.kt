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
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.stream.Stream
import kotlin.io.path.createDirectories
import kotlin.io.path.notExists
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

/** Tests the conformance runner on test contracts that each test writes, with [FakeTool] as the tool under test. */
class ConformanceTest {
    @TempDir
    lateinit var spec: Path

    private val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()

    /** The command that runs [FakeTool] on this JVM with the class path of the tests. */
    private val tool =
        listOf(java, "-cp", System.getProperty("java.class.path"), FakeTool::class.java.name)

    /** Writes the test contract [name], such as `valid/a.yaml`, which starts with [lines]. */
    private fun contract(
        name: String,
        vararg lines: String,
    ): Path {
        val file = spec.resolve(Conformance.CONTRACTS).resolve(name)
        file.parent.createDirectories()
        file.writeText(lines.joinToString("\n", postfix = "\nrialto: '1.0.0'\n"))
        return file
    }

    private fun failures(command: List<String> = tool): Map<String, String?> =
        Conformance.run(spec, command).associate { it.name to it.failure }

    @Test
    fun `a valid test contract passes when the command exits with 0`() {
        // given
        contract("valid/accepted.yaml")
        contract("valid/rejected.yaml", "# tool: exit 3")

        // expect
        assertThat(failures()).containsExactly(
            entry("valid/accepted.yaml", null),
            entry("valid/rejected.yaml", "exit 3, expected 0"),
        )
    }

    @Test
    fun `an invalid test contract passes when the command fails and names every expected code`() {
        // given
        contract(
            "invalid/both.yaml",
            "# expect: RIALTO-K004",
            "# expect: RIALTO-K005",
            "# tool: print error[RIALTO-K004] on stdout",
            "# tool: error error[RIALTO-K005] on stderr",
            "# tool: exit 1",
        )

        // when
        val result = Conformance.run(spec, tool).single()

        // then
        assertThat(result.passed).isTrue()
        assertThat(result.failure).isNull()
        assertThat(result.output).contains("error[RIALTO-K004] on stdout", "error[RIALTO-K005] on stderr")
    }

    @Test
    fun `an invalid test contract fails when the command accepts it, misses a code, or the contract names none`() {
        // given
        contract("invalid/accepted.yaml", "# expect: RIALTO-K004")
        contract(
            "invalid/missing.yaml",
            "# expect: RIALTO-K004",
            "# expect: RIALTO-K005",
            "# tool: print RIALTO-K004",
            "# tool: exit 1",
        )
        // A longer code that starts with the expected one is another code.
        contract(
            "invalid/longer.yaml",
            "# expect: RIALTO-K004",
            "# tool: print RIALTO-K0041",
            "# tool: exit 1",
        )
        // Only the comment lines at the top count.
        contract(
            "invalid/no-code.yaml",
            "# tool: exit 1",
            "rialto: '1.0.0'",
            "# expect: RIALTO-K004",
        )

        // expect
        assertThat(failures()).containsExactly(
            entry("invalid/accepted.yaml", "exit 0, expected a failure with RIALTO-K004"),
            entry("invalid/longer.yaml", "missing RIALTO-K004"),
            entry("invalid/missing.yaml", "missing RIALTO-K005"),
            entry("invalid/no-code.yaml", "names no expected code (# expect: RIALTO-…)"),
        )
    }

    @Test
    fun `a test contract that is not UTF-8 is judged like any other`() {
        // given
        contract("invalid/latin.yaml", "# expect: RIALTO-K001", "# tool: print RIALTO-K001", "# tool: exit 1")
        val file = spec.resolve("examples/contracts/invalid/latin.yaml")
        file.writeBytes(file.readBytes() + "# café".toByteArray(Charsets.ISO_8859_1))

        // expect
        assertThat(failures()).containsExactly(entry("invalid/latin.yaml", null))
    }

    @Test
    fun `the valid test contracts come first, then the invalid ones, each in the order of their paths`() {
        // given
        contract(
            "invalid/b.yaml",
            "# expect: RIALTO-K001",
            "# tool: print RIALTO-K001",
            "# tool: exit 1",
        )
        contract("valid/b.yaml")
        contract("valid/a-several-files/contract.rialto.yaml")
        contract("valid/a-several-files/parts/part.yaml")
        // Neither a test contract: a file that is no YAML, and a directory without a root.
        contract("valid/notes.md")
        contract("valid/support/api.json")

        // when
        val names = Conformance.run(spec, tool).map { it.name }

        // then
        assertThat(names).containsExactly(
            "valid/a-several-files/contract.rialto.yaml",
            "valid/b.yaml",
            "invalid/b.yaml",
        )
    }

    @Test
    fun `the command runs in the directory of the test contract, with its path as the last argument`() {
        // given
        val file = contract("valid/a.yaml", "# tool: directory", "# tool: arguments")

        // when
        val output = Conformance.run(spec, tool + "validate").single().output

        // then
        assertThat(output.lines()).contains(file.parent.toRealPath().toString(), "validate | $file")
    }

    @Test
    fun `each contract placeholder in the command is replaced by the path of the test contract`() {
        // given
        val file = contract("valid/a.yaml", "# tool: arguments")

        // when
        val output = Conformance.run(spec, tool + "--in={contract}" + "{contract}").single().output

        // then
        assertThat(output.lines()).contains("--in=$file | $file")
    }

    @Test
    fun `a relative path to the program still works from the directory of each test contract`() {
        // given: on Windows only when Java is on the drive of the working directory, else no relative path leads there
        contract("valid/a.yaml")
        assumeTrue(Path.of("").toAbsolutePath().root == Path.of(java).root)
        val relative =
            Path
                .of("")
                .toAbsolutePath()
                .relativize(Path.of(java))
                .toString()
        assertThat(relative).contains("/").doesNotStartWith("/")

        // when
        val results = failures(listOf(relative) + tool.drop(1))

        // then
        assertThat(results).containsExactly(entry("valid/a.yaml", null))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/", "\\"])
    fun `a relative path to the program is made absolute, with a backslash only on Windows`(separator: String) {
        // given: a file of this module, which is no program, so the reason names the path that was started
        contract("valid/a.yaml")
        val relative = listOf("src", "..", "build.gradle.kts").joinToString(separator)
        val absolute = separator == "/" || File.separatorChar == '\\'

        // when
        val result = Conformance.run(spec, listOf(relative)).single()

        // then: elsewhere a backslash is part of a name, so there is no such file, and it is started as written
        val started = if (absolute) Path.of(relative).toAbsolutePath().toString() else relative
        assertThat(result.failure).startsWith("cannot start the command: ").contains("\"$started\"")
    }

    @Test
    fun `an interrupted run stops the commands it started`() {
        // given
        val file = contract("valid/slow.yaml", "# tool: sleep")
        var thrown: Throwable? = null
        val runner = Thread { thrown = runCatching { Conformance.run(spec, tool) }.exceptionOrNull() }

        // when: interrupted once the tool runs, so the runner waits for it
        runner.start()
        val pid = started(file)
        runner.interrupt()
        runner.join(10_000)

        // then
        assertThat(runner.isAlive).isFalse()
        assertThat(thrown).isInstanceOf(InterruptedException::class.java)
        assertThat(ProcessHandle.of(pid).map { it.isAlive }.orElse(false) ?: true).isFalse()
    }

    @Test
    fun `an interrupted command line says so, and is no bug`() {
        // given
        val file = contract("valid/slow.yaml", "# tool: sleep")
        val err = ByteArrayOutputStream()
        var code = 0
        val runner =
            Thread {
                val args = listOf("conformance", "--spec", spec.toString(), "--") + tool
                code = run(args, PrintStream(ByteArrayOutputStream()), PrintStream(err))
            }

        // when
        runner.start()
        started(file)
        runner.interrupt()
        runner.join(10_000)

        // then
        assertThat(code).isEqualTo(130)
        assertThat(err.toString().trim()).isEqualTo("error: interrupted")
    }

    @Test
    fun `stopping a run stops its commands, starts no other, and gives no results`() {
        // given
        val file = contract("valid/a-slow.yaml", "# tool: sleep")
        val otherFile = contract("valid/b-slow.yaml", "# tool: sleep")
        val processes = ConformanceProcesses()
        val slow = launch(processes, file)
        val other = launch(processes, otherFile)
        started(file)
        started(otherFile)

        // when: as the shutdown hook does
        val thrown = runCatching { processes.use { processes.stop() } }.exceptionOrNull()

        // then
        assertThat(slow.isAlive).isFalse()
        assertThat(other.isAlive).isFalse()
        assertThat(processes.start(ProcessBuilder(tool))).isNull()
        assertThat(thrown).isInstanceOf(InterruptedException::class.java)
        assertThatThrownBy { Conformance.run(spec, tool, ConformanceOptions(processes = processes)) }
            .isInstanceOf(InterruptedException::class.java)
    }

    @Test
    fun `a run that ends while the JVM shuts down is a stopped run`() {
        // given: the JVM refuses to remove a hook once it shuts down
        val processes = ConformanceProcesses(removeHook = { throw IllegalStateException("Shutdown in progress") })

        // expect
        assertThatThrownBy { processes.use {} }
            .isInstanceOf(InterruptedException::class.java)
            .hasMessage("The run was stopped")
    }

    @Test
    fun `a run that starts while the JVM shuts down is a stopped run, and starts no command`() {
        // given: the JVM refuses a new hook once it shuts down
        val processes = ConformanceProcesses(addHook = { throw IllegalStateException("Shutdown in progress") })
        var started: Process? = null

        // expect
        assertThatThrownBy { processes.use { started = processes.start(ProcessBuilder(tool)) } }
            .isInstanceOf(InterruptedException::class.java)
            .hasMessage("The run was stopped")
        assertThat(started).isNull()
    }

    @Test
    fun `a command is stopped only while it runs, also when its children cannot be listed`() {
        // given
        val ended = SandboxedProcess(alive = false)
        val slow = SandboxedProcess(alive = true)
        val processes = ConformanceProcesses()

        // when
        processes.end(ended)
        processes.end(slow)

        // then
        assertThat(ended.listed).isFalse()
        assertThat(slow.listed).isTrue()
        assertThat(slow.isAlive).isFalse()
    }

    @Test
    fun `a command line that is told to end stops the commands it started`() {
        // given: a command line in a JVM of its own, which does not run its shutdown hooks on Windows when destroyed
        assumeTrue(File.separatorChar == '/')
        val file = contract("valid/a-slow.yaml", "# tool: sleep")
        contract("valid/b-later.yaml", "# tool: sleep")
        val main = tool.dropLast(1) + "dev.buijs.rialto.cli.MainKt"
        val output = spec.resolve("output.txt")
        val command =
            ProcessBuilder(main + listOf("conformance", "--spec", spec.toString(), "--") + tool)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start()
        val pid = started(file)

        // when
        command.destroy()
        val ended = command.waitFor(10, TimeUnit.SECONDS)

        // then
        assertThat(ended).isTrue()
        assertThat(ProcessHandle.of(pid).map { it.isAlive }.orElse(false) ?: true).isFalse()
        assertThat(output.readText()).doesNotContain("bug in rialto")
        assertThat(Path.of("${file.resolveSibling("b-later.yaml")}.started")).doesNotExist()
    }

    @Test
    fun `a command that cannot be started fails every test contract with the reason`() {
        // given
        contract("valid/a.yaml")

        // when
        val byName = Conformance.run(spec, listOf("no-such-rialto-tool")).single()
        val byPath = Conformance.run(spec, listOf("./no-such-directory/tool")).single()

        // then
        assertThat(byName.failure).startsWith("cannot start the command: ")
        assertThat(byName.output).isEmpty()
        assertThat(byPath.failure).startsWith("cannot start the command: ")
    }

    @Test
    fun `a command that does not end in time fails the test contract`() {
        // given
        contract("valid/slow.yaml", "# tool: sleep")

        // when
        val result = Conformance.run(spec, tool, ConformanceOptions(timeout = Duration.ofSeconds(1))).single()

        // then
        assertThat(result.failure).isEqualTo("timed out after 1 s")
        assertThat(result.passed).isFalse()
    }

    @Test
    fun `several jobs give the same results in the same order`() {
        // given
        contract("valid/a.yaml")
        contract("valid/b.yaml", "# tool: exit 2")
        contract(
            "invalid/c.yaml",
            "# expect: RIALTO-K001",
            "# tool: print RIALTO-K001",
            "# tool: exit 1",
        )

        // when
        val parallel = Conformance.run(spec, tool, ConformanceOptions(jobs = 3))
        val serial = Conformance.run(spec, tool, ConformanceOptions(jobs = 1))

        // then
        assertThat(parallel).isEqualTo(serial)
    }

    @Test
    fun `a directory without test contracts gives no results`() {
        // expect
        assertThat(Conformance.run(spec, tool)).isEmpty()
    }

    @Test
    fun `an empty command and less than one job are refused`() {
        // expect
        assertThatThrownBy { Conformance.run(spec, emptyList()) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("The command is empty")
        assertThatThrownBy { Conformance.run(spec, tool, ConformanceOptions(jobs = 0)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("jobs must be at least 1, but is 0")
        assertThatThrownBy { Conformance.run(spec, tool, ConformanceOptions(timeout = Duration.ZERO)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("timeout must be positive, but is PT0S")
    }

    /**
     * Waits until [FakeTool] runs for the test contract [file] and returns its process id.
     *
     * The tool writes its id to `<contract>.started` before it sleeps. The wait lasts at most [START_SECONDS], so a
     * tool that never starts fails the test instead of hanging it.
     */
    private fun started(file: Path): Long {
        val started = Path.of("$file.started")
        val deadline = System.nanoTime() + Duration.ofSeconds(START_SECONDS).toNanos()
        while (started.notExists()) {
            check(System.nanoTime() < deadline) { "FakeTool did not start within $START_SECONDS s" }
            Thread.sleep(POLL_MILLIS)
        }

        return started.readText().toLong()
    }

    /** Starts the tool on [file] in [processes], which are not stopped yet. */
    private fun launch(
        processes: ConformanceProcesses,
        file: Path,
    ): Process = requireNotNull(processes.start(ProcessBuilder(tool + file.toString()))) { "The processes are stopped" }

    /**
     * A process whose children the system refuses to list, as in a sandbox on macOS.
     *
     * As on Windows, its exit is reported as soon as it is destroyed, while it only ends a moment later. Here that is
     * when somebody waits for it.
     *
     * @property listed whether its children were asked for
     */
    private class SandboxedProcess(
        private var alive: Boolean,
    ) : Process() {
        var listed = false
            private set

        private var destroyed = false

        override fun descendants(): Stream<ProcessHandle> {
            listed = true
            throw RuntimeException("sysctl failed")
        }

        override fun destroy() {
            destroyed = true
        }

        override fun isAlive(): Boolean = alive

        override fun onExit(): CompletableFuture<Process> = CompletableFuture.completedFuture(this)

        override fun waitFor(): Int {
            alive = alive && !destroyed
            return 0
        }

        override fun exitValue(): Int = 0

        override fun getInputStream(): InputStream = InputStream.nullInputStream()

        override fun getErrorStream(): InputStream = InputStream.nullInputStream()

        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
    }

    private companion object {
        /** How many seconds [FakeTool] gets to start. It runs in its own JVM, which takes time. */
        const val START_SECONDS = 30L

        /** How many milliseconds a test waits before it checks again whether [FakeTool] has started. */
        const val POLL_MILLIS = 20L
    }
}
