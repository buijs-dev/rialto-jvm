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
 *
 * The lock of a file is a separate file, `<locks>/<sha256 of its real path>.lck`, in a directory that the caller
 * chooses. A lock file next to the original would clutter the source tree. A lock on the original itself would be lost
 * when an atomic rename replaces that file.
 *
 * The lock of a contract, [RialtoLock][dev.buijs.rialto.core.lock.api.RialtoLock], keeps these lock files in the cache
 * of Rialto.
 */
internal object FileLocks {
    private const val RETRY_MILLIS = 20L

    /**
     * The lock within this process for each real path, so that threads of this class loader take turns per file.
     *
     * This also ensures that these threads never have the same lock file open twice. Entries are never removed, which
     * costs one small object for each file that was ever locked.
     */
    private val inProcess = ConcurrentHashMap<Path, ReentrantLock>()

    /** The locks the current thread holds, by real path. */
    private val heldByThread = ThreadLocal.withInitial { mutableSetOf<Path>() }

    /** The usual time to wait for a lock that another run holds, which callers pass to [exclusive]. */
    val TIMEOUT: Duration = Duration.ofSeconds(60)

    /** Thrown when another run held a lock longer than the timeout of [exclusive]. */
    class Timeout(
        message: String,
    ) : IOException(message)

    /**
     * Runs [action] while holding the lock of [file], and returns its result.
     *
     * The lock within this process is taken first, then the lock file in [locks]. Together, both waits take at most
     * [timeout]. An exception from [action] is passed on after the lock is released.
     *
     * [action] only runs while the lock is held. Calls for the same file cannot be nested, because the outer change
     * would overwrite the inner one.
     *
     * @throws IOException when the lock file cannot be created in [locks]
     * @throws Timeout when another run holds the lock longer than [timeout]
     * @throws IllegalStateException when this thread already holds the lock
     * @throws InterruptedException when the thread is interrupted while it waits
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

    /**
     * Opens the lock file in [locks] for the file at [realPath], and creates it when needed.
     *
     * @throws IOException when the lock file cannot be created or opened
     */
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
     * Returns the real path of [file], with symbolic links resolved.
     *
     * Every path to the same file thus leads to the same lock. When the links cannot be resolved, for example because
     * they form a loop, the result is the absolute path of [file].
     */
    private fun realPath(file: Path): Path =
        try {
            val target = file.followLinks()
            val directory = target.parent
            val realDirectory = if (directory.exists()) directory.toRealPath() else directory.normalize()
            realDirectory.resolve(target.name)
        } catch (_: IOException) {
            file.toAbsolutePath()
        }

    /**
     * Takes the lock on [channel], or returns null when [deadline] passes first.
     *
     * While another run holds the lock, it is tried again every [RETRY_MILLIS] milliseconds. The other run can be
     * another process, or another class loader in this JVM, such as a second plugin class path.
     *
     * @param deadline the last moment to try, on the clock of [System.nanoTime]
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
