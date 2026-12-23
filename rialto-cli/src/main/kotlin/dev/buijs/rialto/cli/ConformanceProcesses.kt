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

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * The commands of one conformance run that have not ended yet.
 *
 * On Ctrl+C the JVM ends without interrupting the threads that wait for a command. The commands would then keep running
 * on their own. For that reason, [use] stops them in a shutdown hook, and no new command starts after that.
 *
 * @property addHook adds a shutdown hook, and throws [IllegalStateException] when the JVM is shutting down
 * @property removeHook removes a shutdown hook, and throws the same exception then
 */
internal class ConformanceProcesses(
    private val addHook: (Thread) -> Unit = { Runtime.getRuntime().addShutdownHook(it) },
    private val removeHook: (Thread) -> Unit = { Runtime.getRuntime().removeShutdownHook(it) },
) {
    private val running = mutableSetOf<Process>()

    /** Whether [stop] was called. The results of a stopped run are incomplete, so they are not used. */
    @Volatile
    private var stopped = false

    /** Starts [command], or returns null when this run is stopped. */
    @Synchronized
    fun start(command: ProcessBuilder): Process? = if (stopped) null else command.start().also { running += it }

    /**
     * Ends the run of [process], and stops it when it still runs.
     *
     * It counts as running until it has stopped, so [stop] does not miss it.
     */
    fun end(process: Process) {
        if (process.isAlive) {
            stop(listOf(process))
        }

        synchronized(this) { running -= process }
    }

    /** Stops every running command and prevents new commands from starting. */
    fun stop() {
        val processes =
            synchronized(this) {
                stopped = true
                running.toList()
            }

        stop(processes)
    }

    /**
     * Stops [processes] and every process they started, then waits until [processes] end.
     *
     * A command can start another program, as a start script does, and that program must not keep running. Because this
     * function waits, the caller can remove the output file afterward. The wait lasts at most [STOP_SECONDS] for all
     * of them together, and an interrupt does not cut it short.
     *
     * On Windows, [Process.onExit] can report the exit of a stopped process that has not ended yet. Only
     * [Process.waitFor] waits until it has.
     */
    private fun stop(processes: List<Process>) {
        processes.forEach { process ->
            descendantsOf(process).forEach { it.destroyForcibly() }
            process.destroyForcibly()
        }

        CompletableFuture
            .allOf(*processes.map { it.onExit().thenRunAsync { it.waitFor() } }.toTypedArray())
            .completeOnTimeout(null, STOP_SECONDS, TimeUnit.SECONDS)
            .join()
    }

    /**
     * Returns every process that [process] started, directly or not, or none when the system refuses to list them.
     *
     * A sandbox on macOS refuses that. The command itself can still be stopped then.
     */
    private fun descendantsOf(process: Process): List<ProcessHandle> =
        try {
            process.descendants().use { it.toList() }
        } catch (_: RuntimeException) {
            emptyList()
        }

    /**
     * Runs [block] and stops the commands it started when the JVM ends before [block] does.
     *
     * @throws InterruptedException when the commands were stopped, or when the JVM was already shutting down
     */
    fun <T> use(block: () -> T): T {
        val hook = Thread { stop() }
        changing { addHook(hook) }
        val result =
            try {
                block()
            } finally {
                changing { removeHook(hook) }
            }

        if (stopped) {
            throw InterruptedException("The run was stopped")
        }

        return result
    }

    /** Runs [change] on the hooks. When the JVM is shutting down it refuses that, and the run counts as stopped. */
    private fun changing(change: () -> Unit) {
        try {
            change()
        } catch (_: IllegalStateException) {
            stopped = true
        }
    }

    companion object {
        /** How many seconds a stopped command gets to end. */
        const val STOP_SECONDS = 10L
    }
}
