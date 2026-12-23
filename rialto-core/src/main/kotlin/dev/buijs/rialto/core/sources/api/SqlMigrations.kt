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

package dev.buijs.rialto.core.sources.api

import dev.buijs.rialto.core.utilities.Glob
import dev.buijs.rialto.core.utilities.codePointOrder
import dev.buijs.rialto.io.api.relativePath
import java.io.IOException
import java.math.BigInteger
import java.nio.file.Path

/**
 * Returns the migrations that an SQL source path with `*` or `**` matches, in version order (K1.9).
 *
 * A migration tool such as Flyway applies the files in this order, so the schema read here is the one the database
 * ends up with.
 *
 * **Version.** The version is the number between a leading `V` and `__`. Its parts are separated by `.` or `_` and
 * compared one by one. A part can be a number of any size, so a timestamp such as `V20261120120000` is a version too.
 *
 * **Same or no version.** Files without a version come after the others. They are sorted by path, in code point order.
 * The same goes for files with an equal version, such as `V1__` and `V01__`.
 *
 * **Paths.** The paths are relative to the directory before the first segment of [path] with a star, with `/` on every
 * platform. The order therefore stays the same when the contract moves, as in a bundle (K5.1).
 *
 * **Build tools.** [ContractFiles.inputs][dev.buijs.rialto.core.contract.api.ContractFiles.inputs] uses this function
 * too, so the Gradle plugin tracks every migration as an input.
 *
 * @throws IOException when a directory that [path] can match cannot be read, or when [path] is not valid on this file
 *   system
 */
public fun sqlMigrations(
    base: Path,
    path: String,
): List<Path> {
    val files = Glob.files(base, path)
    val version = Regex("^V(\\d+(?:[._]\\d+)*)__")

    fun versionOf(file: Path): List<BigInteger>? =
        version
            .find(file.fileName.toString())
            ?.groupValues
            ?.get(1)
            ?.split('.', '_')
            ?.map { it.toBigInteger() }

    val comparator =
        Comparator<Path> { a, b ->
            val (va, vb) = versionOf(a) to versionOf(b)
            when {
                va != null && vb != null -> {
                    va.zip(vb).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x.compareTo(y) }
                        ?: va.size.compareTo(vb.size)
                }
                va != null -> {
                    -1
                }
                vb != null -> {
                    1
                }
                else -> {
                    0
                }
            }
        }

    val directory = Glob.directory(base, path)
    return files.sortedWith(comparator.thenComparing({ relativePath(directory, it) }, codePointOrder))
}
