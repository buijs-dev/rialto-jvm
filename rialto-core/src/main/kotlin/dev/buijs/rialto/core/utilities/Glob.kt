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
 * Finds the files of the path patterns of a contract: those of `include`, and of an SQL source over migrations.
 *
 * `*` stands for any text within one path segment, `**` for any number of segments, also none; a final `**` for every
 * file below its directory. Anything else is literal.
 *
 * A pattern is followed segment by segment, so only the directories it can match are read: `a.yaml` is looked up
 * directly and reads no directory. A symbolic link to a directory is followed where the pattern names it, not where a
 * star meets it, so a link that leads back up is no endless search.
 */
internal object Glob {
    /**
     * Returns the files [pattern] matches from [base], each once, in no particular order.
     *
     * @throws IOException when a directory it can match cannot be read, with that directory as its file, or when it
     *   is no path on this file system
     */
    fun files(
        base: Path,
        pattern: String,
    ): List<Path> {
        val parts = Parts(pattern)
        return Search(base).files(localPath(base, parts.fixed), parts.rest)
    }

    /**
     * Returns what [files] gives, but only for a [pattern] whose fixed part lies inside [base].
     *
     * For any other pattern it returns no files, without reading a directory.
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

        /** The directory the pattern names before its first segment with `*`, or else before its last segment. */
        val fixed: String = literal.take(literal.lastIndexOf('/') + 1)

        /** The segments after [fixed]. */
        val rest: List<String> = pattern.removePrefix(fixed).split('/')
    }

    private class Search(
        private val base: Path,
    ) {
        /** Returns the files below [directory] that [segments] match, each once. */
        fun files(
            directory: Path,
            segments: List<String>,
        ): List<Path> {
            val segment = segments.first()
            val after = segments.drop(1)
            if (after.isEmpty()) {
                return last(directory, segment).filter { it.isRegularFile() }
            }

            val directories =
                when {
                    segment == "**" -> listOf(directory) + below(directory).filter(::isRealDirectory)
                    '*' in segment -> matching(directory, segment).filter(::isRealDirectory)
                    else -> named(directory, segment)
                }

            return directories.flatMap { files(it, after) }.distinct()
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
         * Returns the entry [name] of [directory].
         *
         * A `..` gives none: it comes after a segment with a star here, and a search does not go back up.
         */
        private fun named(
            directory: Path,
            name: String,
        ): List<Path> = if (name == "..") emptyList() else listOf(localPath(directory, name))

        private fun matching(
            directory: Path,
            segment: String,
        ): List<Path> {
            val regex = Regex(segment.split('*').joinToString(".*") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL)
            return entries(directory).filter { regex.matches(it.name) }
        }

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
