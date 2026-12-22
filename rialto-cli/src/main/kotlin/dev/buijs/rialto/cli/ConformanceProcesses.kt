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

import java.util.concurrent.TimeUnit

/**
 * The commands of one conformance run that have not ended yet.
 *
 * On Ctrl+C the JVM ends without interrupting the threads that wait for a command. The commands would then keep running
 * on their own. For that reason, [use] stops them in a shutdown hook, and no new command starts after that.
 */
internal class ConformanceProcesses {
    private val running = mutableSetOf<Process>()

    /** Whether [stop] was called. The results of a stopped run are incomplete, so they are not used. */
    @Volatile
    private var stopped = false

    /** Starts [command], or returns null when this run is stopped. */
    @Synchronized
    fun start(command: ProcessBuilder): Process? = if (stopped) null else command.start().also { running += it }

    /** Removes [process] from the running commands, because it has ended. */
    @Synchronized
    fun ended(process: Process) {
        running -= process
    }

    /** Stops every running command and prevents new commands from starting. */
    @Synchronized
    fun stop() {
        stopped = true
        running.forEach(::stop)
    }

    /**
     * Stops [process] and every process it started, then waits until [process] ends.
     *
     * A command can start another program, as a start script does, and that program must not keep running. Because this
     * function waits, the caller can remove the output file afterward. The wait lasts at most [STOP_SECONDS].
     */
    fun stop(process: Process) {
        process.descendants().use { children -> children.forEach { it.destroyForcibly() } }
        process.destroyForcibly()
        process.waitFor(STOP_SECONDS, TimeUnit.SECONDS)
    }

    /**
     * Runs [block] and stops the commands it started when the JVM ends before [block] does.
     *
     * @throws InterruptedException when the commands were stopped
     */
    fun <T> use(block: () -> T): T {
        val hook = Thread(::stop)
        Runtime.getRuntime().addShutdownHook(hook)
        val result =
            try {
                block()
            } finally {
                remove(hook)
            }

        if (stopped) {
            throw InterruptedException("The run was stopped")
        }

        return result
    }

    /**
     * Removes [hook] after a run that was not stopped.
     *
     * A stopped run means that the JVM is ending, and the JVM then refuses to remove a hook.
     */
    private fun remove(hook: Thread) {
        if (!stopped) {
            Runtime.getRuntime().removeShutdownHook(hook)
        }
    }

    companion object {
        /** How many seconds a stopped command gets to end. */
        const val STOP_SECONDS = 10L
    }
}
