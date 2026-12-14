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

import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.readSymbolicLink

private const val MAX_LINKS = 40

/**
 * Returns the path of [file] relative to [directory], with `/` as separator, as contracts and diagnostics write paths.
 *
 * No relative path leads to a file on another root, such as another drive on Windows; for such a file it returns the
 * absolute path, also with `/`, such as `D:/work/a.yaml`.
 */
fun relativePath(
    directory: Path,
    file: Path,
): String {
    val from = directory.toAbsolutePath().normalize()
    val to = file.toAbsolutePath().normalize()
    if (from.root != to.root) {
        return to.root.toString().replace('\\', '/') + to.joinToString("/")
    }

    return from.relativize(to).joinToString("/")
}

/**
 * Returns the absolute, normalized path of the local [path] a contract names, resolved against [directory].
 *
 * @throws IOException when it is no path on this file system, such as one with a `?` on Windows
 */
internal fun localPath(
    directory: Path,
    path: String,
): Path =
    try {
        directory.resolve(path).toAbsolutePath().normalize()
    } catch (e: InvalidPathException) {
        throw IOException(e.reason)
    }

/**
 * Rewrites the local [path] of a contract in directory [from] for a contract in directory [to], naming the same file.
 *
 * A pattern over migrations, such as `db/V*.sql`, keeps its segments from the first with `*` as written: only
 * the directory before them is a path, since `*` is no part of a path on every file system. What is no path at all
 * names no file from either directory, and stays as it is written.
 */
fun relocatedPath(
    path: String,
    from: Path,
    to: Path,
): String {
    val segments = path.split('/')
    val fixed = segments.takeWhile { '*' !in it }
    val directory =
        try {
            relativePath(to, localPath(from, fixed.joinToString("/")))
        } catch (_: IOException) {
            return path
        }

    return (listOf(directory).filter(String::isNotEmpty) + segments.drop(fixed.size)).joinToString("/")
}

/**
 * Returns the absolute file this path names once its own symbolic links are followed.
 *
 * This also works when the last link points to a file that does not exist yet. Unlike [Path.toRealPath], the links of
 * its directories are kept. More than 40 links in a row throw a [FileSystemException].
 */
internal fun Path.followLinks(): Path {
    var path = toAbsolutePath()
    repeat(MAX_LINKS) {
        if (!path.isSymbolicLink()) {
            return path
        }

        path = path.resolveSibling(path.readSymbolicLink()).normalize()
    }

    throw FileSystemException(toString(), null, "Too many levels of symbolic links")
}
