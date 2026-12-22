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
 * Returns the absolute path of the file that this path names after its symbolic links are followed.
 *
 * **Missing files.** The last link may point to a file that does not exist yet.
 *
 * **Directories.** Unlike [Path.toRealPath], this function only follows links of the file itself and keeps linked
 * directories in the path.
 *
 * **Parent segments.** A `..` in a link is kept too. After a linked directory, `..` means the parent of the directory
 * that the link points to, and only the file system knows that parent.
 *
 * @throws FileSystemException when there are more than 40 links in a row
 */
public fun Path.followLinks(): Path {
    var path = toAbsolutePath()
    var followed = 0
    while (path.isSymbolicLink()) {
        if (followed++ == MAX_LINKS) {
            throw FileSystemException(toString(), null, "Too many levels of symbolic links")
        }

        path = path.resolveSibling(path.readSymbolicLink())
    }

    return path
}
