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

import dev.buijs.rialto.io.api.localPath
import dev.buijs.rialto.io.api.osMessage
import dev.buijs.rialto.io.api.relativePath
import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Finds the files that match a path pattern in a contract, from `include` or from an SQL source with migrations.
 *
 * **Patterns.** A pattern can hold these wildcards, and all other characters are literal:
 * - `*` matches any text within one path segment
 * - `**` matches any number of segments, including none
 * - `**` as the last segment matches every file below its directory
 *
 * **Reading.** A pattern is followed segment by segment, so only directories that can match are read. A pattern without
 * a star, such as `a.yaml`, is looked up directly.
 *
 * **Links.** A symbolic link to a directory is followed when the pattern names it, but not when a star matches it. A
 * link that leads back up therefore cannot cause an endless search.
 */
internal object Glob {
    /**
     * Returns the files that [pattern] matches from [base], each once and in no particular order.
     *
     * @throws IOException when a directory that can match cannot be read, or when [pattern] is not a valid path on this
     *   file system
     */
    fun files(
        base: Path,
        pattern: String,
    ): List<Path> {
        val parts = Parts(pattern)
        return Search(base).files(localPath(base, parts.fixed), parts.rest)
    }

    /**
     * Returns the directory where the search for [pattern] from [base] starts.
     *
     * This is the directory before the first segment with a star, or before the last segment when there is no star.
     * Paths relative to this directory stay the same when a contract moves together with its files.
     *
     * @throws IOException when the directory is not a valid path on this file system
     */
    fun directory(
        base: Path,
        pattern: String,
    ): Path = localPath(base, Parts(pattern).fixed)

    /**
     * Returns the same files as [files], but only when the search for [pattern] starts inside [base].
     *
     * For any other pattern the result is empty, and no directory is read.
     *
     * @throws IOException in the same cases as [files]
     */
    fun below(
        base: Path,
        pattern: String,
    ): List<Path> {
        val parts = Parts(pattern)
        val start = localPath(base, parts.fixed)
        val inside = start.startsWith(base.toAbsolutePath().normalize())
        return if (inside) Search(base).files(start, parts.rest) else emptyList()
    }

    private class Parts(
        pattern: String,
    ) {
        private val literal = pattern.substringBefore('*')

        /** The start of the pattern, up to the first segment with a `*`, or else up to the last segment. */
        val fixed: String = literal.take(literal.lastIndexOf('/') + 1)

        /** The segments of the pattern after [fixed]. */
        val rest: List<String> = pattern.removePrefix(fixed).split('/')
    }

    /**
     * One segment of a pattern, in which each `*` stands for any text.
     *
     * The parts between the stars are looked up from left to right, each as early as possible. A regular expression
     * would try every combination, which takes seconds for a few stars and a long name.
     */
    private class Segment(
        pattern: String,
    ) {
        private val parts = pattern.split('*')
        private val start = parts.first()
        private val end = parts.last()

        fun matches(name: String): Boolean {
            if (!name.startsWith(start) || !name.endsWith(end)) {
                return false
            }

            var index = start.length
            for (part in parts.subList(1, parts.size - 1)) {
                val found = name.indexOf(part, index)
                if (found < 0) {
                    return false
                }

                index = found + part.length
            }

            return index <= name.length - end.length
        }
    }

    private class Search(
        private val base: Path,
    ) {
        /**
         * Returns the files below [directory] that [segments] match, each once.
         *
         * A directory that a segment matches in several ways is searched once for the next segment. Otherwise every
         * `**` would double the work.
         */
        fun files(
            directory: Path,
            segments: List<String>,
        ): List<Path> {
            val directories =
                segments.dropLast(1).fold(listOf(directory)) { found, segment ->
                    found
                        .flatMap {
                            when {
                                segment == "**" -> listOf(it) + below(it).filter(::isRealDirectory)
                                '*' in segment -> matching(it, segment).filter(::isRealDirectory)
                                else -> named(it, segment)
                            }
                        }.distinct()
                }

            return directories.flatMap { last(it, segments.last()) }.filter { it.isRegularFile() }.distinct()
        }

        private fun last(
            directory: Path,
            segment: String,
        ): List<Path> =
            when {
                segment == "**" -> below(directory)
                '*' in segment -> matching(directory, segment)
                else -> named(directory, segment)
            }

        /**
         * Returns the entry [name] of [directory], which may not exist.
         *
         * The result is empty for a name that leads out of [directory], because a search does not go back up. That is
         * `..`, and on Windows also a name such as `..\..`, as a backslash separates names there.
         */
        private fun named(
            directory: Path,
            name: String,
        ): List<Path> = listOf(localPath(directory, name)).filter { it.startsWith(directory) }

        private fun matching(
            directory: Path,
            segment: String,
        ): List<Path> = Segment(segment).let { pattern -> entries(directory).filter { pattern.matches(it.name) } }

        /** Returns everything below [directory], at any depth, without following links to directories. */
        private fun below(directory: Path): List<Path> =
            entries(directory).flatMap { if (isRealDirectory(it)) listOf(it) + below(it) else listOf(it) }

        private fun isRealDirectory(path: Path): Boolean = path.isDirectory(NOFOLLOW_LINKS)

        private fun entries(directory: Path): List<Path> {
            if (!directory.isDirectory()) {
                return emptyList()
            }

            return try {
                directory.listDirectoryEntries()
            } catch (e: IOException) {
                throw FileSystemException(relativePath(base, directory), null, osMessage(e))
            }
        }
    }
}
