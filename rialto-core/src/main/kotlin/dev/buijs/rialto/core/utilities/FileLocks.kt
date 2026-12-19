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
package dev.buijs.rialto.core.utilities

import dev.buijs.rialto.io.api.followLinks
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.locks.ReentrantLock
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.name

/**
 * Exclusive locks on files, across threads and processes, so that runs which change the same file take turns.
 *
 * Runs on different files do not wait for each other.
 * The lock of a file is `<locks>/<sha256 of its real path>.lck`, in a directory the caller names: not next to the
 * file, so no lock file appears in a source tree, and not on the file itself, which an atomic rename replaces. The
 * lock of a contract ([RialtoLock][dev.buijs.rialto.core.api.lock.RialtoLock]) keeps them in the cache of Rialto.
 */
internal object FileLocks {
    private const val RETRY_MILLIS = 20L

    /**
     * The in-process lock per real path, so that threads of this class loader take turns per file.
     *
     * Threads so never open two channels on the same lock file. Entries are never removed: one small object per file
     * this class loader ever locked.
     */
    private val inProcess = ConcurrentHashMap<Path, ReentrantLock>()

    /** The locks the current thread holds, by real path. */
    private val heldByThread = ThreadLocal.withInitial { mutableSetOf<Path>() }

    /** The usual timeout callers pass to [exclusive]: how long to wait for a lock another run holds. */
    val TIMEOUT: Duration = Duration.ofSeconds(60)

    /** Thrown when another run held a lock longer than the timeout of [exclusive]. */
    class Timeout(
        message: String,
    ) : IOException(message)

    /**
     * Runs [action] while holding the lock of [file], and returns its result.
     *
     * It takes the lock of this process first, then the lock file in [locks]. The wait for other threads and other
     * processes together is bounded by [timeout]. Whatever [action] throws passes through, after the lock is released.
     *
     * Throws an [IOException] when the lock file cannot be created in [locks]: without it another process could change
     * [file] at the same time, so [action] does not run. Throws [Timeout] when another run holds the lock longer than
     * [timeout], and [IllegalStateException] when this thread already holds it: a change nested in another change of
     * the same file would be overwritten by it. Throws [InterruptedException] when the thread is interrupted while it
     * waits, without taking the lock.
     */
    fun <T> exclusive(
        file: Path,
        locks: Path,
        timeout: Duration,
        action: () -> T,
    ): T {
        val key = realPath(file)
        val held = heldByThread.get()
        check(held.add(key)) { "This thread already holds the lock of $file" }
        try {
            val deadline = System.nanoTime() + timeout.toNanos()
            val threadLock = inProcess.computeIfAbsent(key) { ReentrantLock() }
            if (!threadLock.tryLock(deadline - System.nanoTime(), NANOSECONDS)) {
                throw timedOut(timeout)
            }

            try {
                return openLockFile(key, locks).use { channel ->
                    val lock = acquire(channel, deadline) ?: throw timedOut(timeout)
                    lock.use { action() }
                }
            } finally {
                threadLock.unlock()
            }
        } finally {
            held.remove(key)
        }
    }

    /** Opens the lock file in [locks] of the file at [realPath] for writing; throws an [IOException] when it cannot. */
    private fun openLockFile(
        realPath: Path,
        locks: Path,
    ): FileChannel =
        try {
            val name = sha256(realPath.toString().toByteArray()) + ".lck"
            FileChannel.open(locks.createDirectories().resolve(name), CREATE, WRITE)
        } catch (e: IOException) {
            throw IOException("cannot create a lock file in $locks: ${e.message}", e)
        }

    /**
     * Returns [file] with its links and the links of its directory resolved, so every path to the same file takes the
     * same lock.
     *
     * When that fails, such as for a loop of links, it returns the absolute path of [file] as given.
     */
    private fun realPath(file: Path): Path =
        try {
            val target = file.followLinks()
            val directory = target.parent
            val realDirectory = if (directory.exists()) directory.toRealPath() else directory
            realDirectory.resolve(target.name)
        } catch (_: IOException) {
            file.toAbsolutePath()
        }

    /**
     * Takes the lock on [channel], retrying a moment later while another run holds it; null when [deadline] passes.
     *
     * Another run is another process, or another class loader in this JVM (a second plugin class path). [deadline] is
     * in [System.nanoTime].
     */
    private fun acquire(
        channel: FileChannel,
        deadline: Long,
    ): FileLock? {
        while (true) {
            val lock =
                try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                }

            if (lock != null) {
                return lock
            }

            // Compared as a difference, which stays right when nanoTime wraps around.
            if (System.nanoTime() - deadline >= 0) {
                return null
            }

            Thread.sleep(RETRY_MILLIS)
        }
    }

    private fun timedOut(timeout: Duration) = Timeout("another run held it for more than ${timeout.toSeconds()} s")

}
