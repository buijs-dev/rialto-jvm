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

import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.CopyOption
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.util.UUID
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.isRegularFile
import kotlin.io.path.isWritable
import kotlin.io.path.name
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeBytes

/**
 * Writes [bytes] to this file atomically, so a reader sees either the old content or the new, never a part.
 *
 * The bytes go to a temporary file next to it, which is then renamed over it; where the file system has no atomic
 * rename, a plain one is used. A symbolic link stays a link: the file it points to is replaced. The new file has the
 * POSIX rights of the old one, or those of any new file. What is no regular file, such as `/dev/stdout`, cannot be
 * replaced and is written to directly.
 *
 * @throws java.io.IOException when the file cannot be written, also when only its own rights forbid that
 */
internal fun Path.writeAtomically(bytes: ByteArray) {
    val target = followLinks()
    if (target.exists()) {
        if (!target.isWritable()) {
            throw AccessDeniedException(target.toString())
        }

        if (!target.isRegularFile()) {
            target.writeBytes(bytes)
            return
        }
    }

    // Not createTempFile: its file is for its owner only, and so would the result be.
    val temporary = target.resolveSibling(".${target.name}.${UUID.randomUUID()}.tmp")
    try {
        temporary.writeBytes(bytes, CREATE_NEW)
        copyRights(target, temporary)
        try {
            moveFile(temporary, target, arrayOf(ATOMIC_MOVE, REPLACE_EXISTING))
        } catch (_: AtomicMoveNotSupportedException) {
            moveFile(temporary, target, arrayOf(REPLACE_EXISTING))
        }
    } finally {
        temporary.deleteIfExists()
    }
}

/** Gives [to] the POSIX rights of [from], when [from] exists and its file system has POSIX rights. */
private fun copyRights(
    from: Path,
    to: Path,
) {
    if (from.exists() && "posix" in from.fileSystem.supportedFileAttributeViews()) {
        to.setPosixFilePermissions(from.getPosixFilePermissions())
    }
}

/** Moves a file; a variable so tests can replace it, as no file system of the JDK lacks an atomic move. */
internal var moveFile: (Path, Path, Array<out CopyOption>) -> Unit = { from, to, options ->
    Files.move(from, to, *options)
}
