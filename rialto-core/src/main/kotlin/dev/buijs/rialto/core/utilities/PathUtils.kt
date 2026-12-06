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

import java.nio.file.FileSystemException
import java.nio.file.Path
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.readSymbolicLink

private const val MAX_LINKS = 40

/** The path of [file] relative to [directory], with `/` as separator, as contracts and diagnostics write paths. */
fun relativePath(
    directory: Path,
    file: Path,
): String =
    directory
        .toAbsolutePath()
        .normalize()
        .relativize(file.toAbsolutePath().normalize())
        .joinToString("/")

/**
 * The local [path] of a contract in directory [from], written for a contract in directory [to] so it names the same
 * file. A pattern over migrations, such as `db/V*.sql`, keeps its segments from the first with `*` as written: only
 * the directory before them is a path, since `*` is no part of a path on every file system.
 */
fun relocatedPath(
    path: String,
    from: Path,
    to: Path,
): String {
    val segments = path.split('/')
    val fixed = segments.takeWhile { '*' !in it }
    val directory = relativePath(to, from.resolve(fixed.joinToString("/")))
    return (listOf(directory).filter(String::isNotEmpty) + segments.drop(fixed.size)).joinToString("/")
}

/**
 * The file this path names once its symbolic links are followed, also when the last link points to a file that
 * does not exist yet. Unlike [Path.toRealPath], the links of its directories are kept.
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
