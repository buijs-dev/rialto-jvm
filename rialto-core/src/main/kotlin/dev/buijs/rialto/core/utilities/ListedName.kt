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
import java.nio.file.Path
import kotlin.io.path.isSameFileAs
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Returns the name of this file as its directory lists it.
 *
 * Some file systems ignore case, and find `Shop.yaml` as `shop.yaml` too. Every spelling then gives `Shop.yaml`. The
 * name is returned as given when the file does not exist or when its directory cannot be read.
 */
internal fun Path.listedName(): String =
    try {
        val directory = toAbsolutePath().parent
        val listed = directory.listDirectoryEntries().map { it.name }
        nameIn(listed, fileName.toString()) { directory.resolve(it).isSameFileAs(this) }
    } catch (_: IOException) {
        fileName.toString()
    }

/**
 * Returns the name in [listed] that [given] stands for, or [given] itself when there is none.
 *
 * @param isSame returns whether a name that only differs in case is the same file, which depends on the file system
 */
internal fun nameIn(
    listed: List<String>,
    given: String,
    isSame: (String) -> Boolean,
): String {
    val exact = given.takeIf { it in listed }
    return exact ?: listed.firstOrNull { it.equals(given, ignoreCase = true) && isSame(it) } ?: given
}
