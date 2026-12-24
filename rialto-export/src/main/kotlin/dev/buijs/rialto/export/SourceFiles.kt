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

package dev.buijs.rialto.export

import dev.buijs.rialto.io.api.osMessage
import java.io.IOException
import java.nio.file.FileSystemLoopException
import java.nio.file.FileVisitResult
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.visitFileTree

/**
 * The source files of one export, found in files and directories.
 *
 * **Links.** A link to a directory is followed, as Gradle does when it tracks its inputs. A link back to a directory
 * around it adds nothing.
 *
 * @param roots files, or directories that are searched at every depth
 * @param extensions the extensions of the files to keep
 */
internal class SourceFiles(
    roots: List<Path>,
    extensions: Set<String>,
) {
    private val refused = mutableListOf<Pair<Path, String>>()

    /**
     * Every file with one of the extensions, sorted by path.
     *
     * **Order.** The paths are sorted as text with `/` between the names, so the same sources export the same contract
     * on every platform. Sorting by `Path` would depend on the file system. Windows, for example, ignores the
     * difference between capital and small letters.
     *
     * **Overlap.** A file that is found twice is listed once, such as a file in a directory that is given too, or one
     * that a link leads to as well.
     *
     * **Missing files.** A file that does not exist is kept, so that reading it reports it.
     */
    val files: List<Path> =
        roots
            .flatMap { root -> if (root.isDirectory()) filesIn(root) else listOf(root) }
            .filter { it.extension in extensions }
            .map { it.toAbsolutePath().normalize() }
            .sortedBy { it.invariantSeparatorsPathString }
            .distinctBy { if (it.exists()) it.toRealPath() else it }

    /** The directories that cannot be read, each with the reason, in the same order as [files]. */
    val unreadable: List<Pair<Path, String>> = refused.sortedBy { it.first.invariantSeparatorsPathString }

    /** Returns the files in [root] at every depth, and records each directory that cannot be read. */
    private fun filesIn(root: Path): List<Path> {
        val found = mutableListOf<Path>()
        root.visitFileTree(followLinks = true) {
            onVisitFile { file, _ ->
                found.add(file)
                FileVisitResult.CONTINUE
            }

            onVisitFileFailed { directory, e ->
                record(directory, e)
                FileVisitResult.CONTINUE
            }
        }

        return found
    }

    /** Records that [directory] cannot be read because of [e], unless it is a link to a directory around it. */
    private fun record(
        directory: Path,
        e: IOException,
    ) {
        if (e !is FileSystemLoopException) {
            refused += directory to osMessage(e)
        }
    }
}
