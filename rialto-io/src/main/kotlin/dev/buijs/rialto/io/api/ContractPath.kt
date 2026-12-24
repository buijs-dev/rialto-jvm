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
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Returns the path of [file] relative to [directory], in the form that contracts and diagnostics use.
 *
 * The separator is always `/`. A file on another root, such as another drive on Windows, has no relative path. The
 * result is then the absolute path, such as `D:/work/a.yaml`.
 */
public fun relativePath(
    directory: Path,
    file: Path,
): String {
    val from = directory.toAbsolutePath().normalize()
    val to = file.toAbsolutePath().normalize()
    return if (from.root != to.root) {
        to.root.toString().replace('\\', '/') + to.joinToString("/")
    } else {
        from.relativize(to).joinToString("/")
    }
}

/**
 * Returns the absolute, normalized form of a local [path] from a contract, resolved against [directory].
 *
 * @throws IOException when [path] is not a valid path on this file system, such as a path with a `?` on Windows
 */
public fun localPath(
    directory: Path,
    path: String,
): Path =
    try {
        directory.resolve(path).toAbsolutePath().normalize()
    } catch (e: InvalidPathException) {
        throw IOException(e.reason, e)
    }

/**
 * Rewrites the local [path] of a contract in directory [from] for a contract in directory [to].
 *
 * The new path names the same file. When that file is the directory [to] itself, the result is `.`, because a contract
 * has no empty path.
 *
 * **Patterns.** A pattern over migrations, such as `db/V*.sql`, is only rewritten up to its first segment with a `*`.
 * The rest stays as written, because `*` is not allowed in a path on every file system.
 *
 * **Invalid paths.** Text that is not a valid path names no file from either directory, so it is returned unchanged.
 */
public fun relocatedPath(
    path: String,
    from: Path,
    to: Path,
): String {
    // Up to and including the last slash before the first star, so the root keeps its slash.
    val literal = path.substringBefore('*')
    val fixed =
        if (literal == path) {
            path
        } else {
            literal.take(literal.lastIndexOf('/') + 1)
        }

    val directory =
        try {
            relativePath(to, localPath(from, fixed))
        } catch (_: IOException) {
            return path
        }

    val rest = path.removePrefix(fixed)
    return if (rest.isEmpty()) {
        directory.ifEmpty { "." }
    } else if (directory.isEmpty() || directory.endsWith('/')) {
        // A root, such as `D:/`, ends with a slash already.
        directory + rest
    } else {
        "$directory/$rest"
    }
}
