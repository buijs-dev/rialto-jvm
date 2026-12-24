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

package dev.buijs.rialto.io.api

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.CopyOption
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID
import kotlin.io.path.createFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.isRegularFile
import kotlin.io.path.isWritable
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeBytes

/** How many times a move is tried again after the system denies it. */
private const val MOVE_RETRIES = 5

/** How many milliseconds to wait before each new attempt. */
private const val MOVE_WAIT_MILLIS = 50L

/** The rights of a temporary file while it is written, which give access to its owner only. */
private val OWNER_ONLY = PosixFilePermissions.fromString("rw-------")

/** Moves a file as [Files.move] does. */
internal typealias MoveFile = (from: Path, to: Path, options: Array<out CopyOption>) -> Unit

/**
 * Writes [bytes] to this file in one step, so a reader never sees a partly written file.
 *
 * The bytes first go to a temporary file in the same directory. That file is then renamed to this file.
 *
 * **Crash.** The bytes are flushed to the disk before the rename. After a crash, this file holds the old or the new
 * content, and is not empty.
 *
 * **No atomic rename.** Some file systems have no atomic rename, and then a plain rename is used. A reader may find no
 * file for a moment, and a failure halfway may leave no file.
 *
 * **Links.** A symbolic link stays a link, and the file it points to is replaced.
 *
 * **Rights.** A replaced file keeps its POSIX rights, and a new file gets the default rights. The owner, the group and
 * the access control list are always those of a new file.
 *
 * **Rights while writing.** When a file with POSIX rights is replaced, only the owner can access the temporary file
 * until it is complete. Nobody else can therefore read the new content early. Without POSIX rights, as on Windows, the
 * temporary file has the default rights.
 *
 * **Devices and pipes.** These cannot be replaced, so the bytes are written to them directly. An example is
 * `/dev/stdout` on a terminal or a pipe. When `/dev/stdout` is redirected to a file, it is not supported, and the
 * caller must name that file instead.
 *
 * **Files in use.** Windows does not replace a file that another process is reading. The rename is then tried again for
 * a moment before it fails.
 *
 * @throws IOException when the file cannot be written, even if only the rights of the existing file forbid it
 * @throws InterruptedException when the thread is interrupted while it waits for another process
 */
public fun Path.writeAtomically(bytes: ByteArray) {
    writeAtomically(bytes) { from, to, options -> Files.move(from, to, *options) }
}

/**
 * Writes [bytes] as the public [writeAtomically] does, but moves the file with [moveFile].
 *
 * Tests use [moveFile] to act as a file system without an atomic move, because the JDK has no such file system.
 */
internal fun Path.writeAtomically(
    bytes: ByteArray,
    moveFile: MoveFile,
) {
    // Before following links: on Linux the link of a pipe, such as /dev/stdout, names no file (`pipe:[123]`).
    val target =
        if (isSpecial()) {
            this
        } else {
            followLinks()
        }

    if (target.exists() && !target.isWritable()) {
        throw AccessDeniedException(target.toString())
    }

    if (target.isSpecial()) {
        target.writeBytes(bytes)
    } else {
        target.replace(bytes, moveFile)
    }
}

/** Returns whether this path exists but is not a regular file, such as a directory, a device or a pipe. */
private fun Path.isSpecial(): Boolean = exists() && !isRegularFile()

/** Replaces this file, which is not a link, with a file that holds [bytes]. */
private fun Path.replace(
    bytes: ByteArray,
    moveFile: MoveFile,
) {
    val temporary = createTemporary(this)
    try {
        temporary.writeFlushed(bytes)
        posixRights()?.let { temporary.setPosixFilePermissions(it) }
        try {
            move(moveFile, temporary, this, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            move(moveFile, temporary, this, REPLACE_EXISTING)
        }
    } catch (e: Throwable) {
        discard(temporary, e)
        throw e
    }
}

/** Writes [bytes] to this new file, and returns once the disk has them. */
private fun Path.writeFlushed(bytes: ByteArray) {
    FileChannel.open(this, WRITE).use { channel ->
        val rest = ByteBuffer.wrap(bytes)
        while (rest.hasRemaining()) {
            channel.write(rest)
        }

        channel.force(true)
    }
}

/**
 * Creates an empty temporary file next to [target].
 *
 * **Rights.** When [target] has POSIX rights, only the owner can access the temporary file. Its content is then never
 * open to more readers than that of [target]. Otherwise the file has the rights of any new file, which `createTempFile`
 * would not give.
 *
 * **Name.** The name does not depend on the name of [target], which may already be as long as the file system allows.
 */
internal fun createTemporary(target: Path): Path {
    val temporary = target.resolveSibling(".rialto-${UUID.randomUUID()}.tmp")
    return if (target.posixRights() == null) {
        temporary.createFile()
    } else {
        temporary.createFile(PosixFilePermissions.asFileAttribute(OWNER_ONLY))
    }
}

/**
 * Returns the POSIX rights of this file, or null when it has none.
 *
 * A file has none when it does not exist or when its file system does not support them.
 */
private fun Path.posixRights(): Set<PosixFilePermission>? {
    val posix = "posix" in fileSystem.supportedFileAttributeViews()
    return if (posix && exists()) {
        getPosixFilePermissions()
    } else {
        null
    }
}

/**
 * Deletes [temporary] after [failure].
 *
 * If the deletion fails too, its exception is added to [failure] as suppressed, so that [failure] is still the one
 * reported.
 */
private fun discard(
    temporary: Path,
    failure: Throwable,
) {
    try {
        temporary.deleteIfExists()
    } catch (e: IOException) {
        failure.addSuppressed(e)
    }
}

/**
 * Moves [from] to [to] with [moveFile], and tries again for a moment when the system denies the move.
 *
 * Windows does not replace a file that another process is reading, such as another run or a virus scanner. Most of
 * these processes are done soon.
 *
 * **Exceptions.** The JDK gives an [AccessDeniedException], or for a file in use a plain [FileSystemException]. The other
 * subclasses, such as the one for a full or missing directory, say that a new attempt cannot help.
 */
private fun move(
    moveFile: MoveFile,
    from: Path,
    to: Path,
    vararg options: CopyOption,
) {
    var retries = MOVE_RETRIES
    while (true) {
        try {
            return moveFile(from, to, options)
        } catch (e: FileSystemException) {
            if (!e.isDenial() || retries-- == 0) {
                throw e
            }

            Thread.sleep(MOVE_WAIT_MILLIS)
        }
    }
}

/** Returns whether the system denied access to a file, which includes a file that another process is using. */
private fun FileSystemException.isDenial(): Boolean =
    this is AccessDeniedException || javaClass == FileSystemException::class.java
