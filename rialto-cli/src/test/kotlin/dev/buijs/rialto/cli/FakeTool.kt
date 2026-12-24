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

import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.moveTo
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.system.exitProcess

/**
 * A stand-in for the tool under test, which runs as a separate program.
 *
 * The last argument is the path of the test contract. The tool reads the `# tool: <action> <value>` lines of that
 * contract and performs their actions in order:
 *
 * - `print <text>` writes the text to stdout.
 * - `error <text>` writes the text to stderr.
 * - `arguments` prints the arguments that the tool was started with.
 * - `directory` prints the real path of the directory that the tool runs in.
 * - `sleep` writes the process id to `<contract>.started` and then waits longer than any test allows.
 * - `exit <status>` ends the tool with that status.
 */
object FakeTool {
    private const val PREFIX = "# tool: "

    @JvmStatic
    fun main(args: Array<String>) {
        val actions =
            Path
                .of(args.last())
                // Without failing on bytes that are not UTF-8, which a test contract may hold.
                .readText()
                .lines()
                .filter { it.startsWith(PREFIX) }
                .map { it.removePrefix(PREFIX) }

        actions.forEach { action ->
            val value = action.substringAfter(' ', "")
            when (action.substringBefore(' ')) {
                "print" -> println(value)
                "error" -> System.err.println(value)
                "arguments" -> println(args.joinToString(" | "))
                "directory" -> println(Path.of("").toRealPath())
                "sleep" -> sleep(Path.of(args.last()))
                "exit" -> exitProcess(value.toInt())
            }
        }
    }

    private const val SLEEP_MILLIS = 60_000L

    /**
     * Writes the process id of this tool to `<contract>.started`, then sleeps.
     *
     * The file tells a test that the tool is running and that the runner is waiting for it. The id is first written to
     * another file, which is then moved. A test therefore never reads a partly written id.
     */
    private fun sleep(contract: Path) {
        val written = Path.of("$contract.starting")
        written.writeText(ProcessHandle.current().pid().toString())
        written.moveTo(Path.of("$contract.started"), StandardCopyOption.ATOMIC_MOVE)
        Thread.sleep(SLEEP_MILLIS)
    }
}
