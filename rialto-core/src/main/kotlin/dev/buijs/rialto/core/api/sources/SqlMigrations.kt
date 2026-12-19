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

package dev.buijs.rialto.core.api.sources

import dev.buijs.rialto.core.utilities.Glob
import dev.buijs.rialto.core.utilities.codePointOrder
import java.io.IOException
import java.math.BigInteger
import java.nio.file.Path

/**
 * Returns the files an SQL source path with `*` or `**` matches (K1.9), in version order.
 *
 * The version is the number after a leading `V` up to `__`, compared part by part (parts are separated by `.` or
 * `_`). A part is a number of any size, so a timestamp such as `V20261120120000` is a version too. Files without a
 * version follow the others; those, and files of one version such as `V1__` and `V01__`, are in code point order of
 * their paths. This is the order a migration tool such as Flyway applies them, so the schema read is the one the
 * database ends up with. The Gradle plugin also uses it to track every migration as an input of its tasks.
 *
 * @throws IOException when a directory that [path] can match cannot be read, or when it is no path on this file system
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

    return files.sortedWith(comparator.thenComparing(Path::toString, codePointOrder))
}
