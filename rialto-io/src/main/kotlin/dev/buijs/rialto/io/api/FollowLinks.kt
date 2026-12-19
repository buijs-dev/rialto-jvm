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

import java.nio.file.FileSystemException
import java.nio.file.Path
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.readSymbolicLink

private const val MAX_LINKS = 40

/**
 * Returns the absolute file this path names once its own symbolic links are followed.
 *
 * This also works when the last link points to a file that does not exist yet. Unlike [Path.toRealPath], the links of
 * its directories are kept. More than 40 links in a row throw a [FileSystemException].
 */
public fun Path.followLinks(): Path {
    var path = toAbsolutePath()
    repeat(MAX_LINKS) {
        if (!path.isSymbolicLink()) {
            return path
        }

        path = path.resolveSibling(path.readSymbolicLink()).normalize()
    }

    throw FileSystemException(toString(), null, "Too many levels of symbolic links")
}
