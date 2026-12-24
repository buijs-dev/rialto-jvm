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

import dev.buijs.rialto.io.api.followLinks
import java.nio.file.Path
import kotlin.io.path.exists

/**
 * Returns the path of the file that a write to this path replaces, without any links.
 *
 * Two paths of one file give the same result. The file may still be missing.
 *
 * @throws java.io.IOException when the path has too many links, or when its directory cannot be read
 */
internal fun Path.writtenFile(): Path {
    val target = followLinks()
    val directory = target.parent
    return when {
        target.exists() -> target.toRealPath()
        directory.exists() -> directory.toRealPath().resolve(target.fileName)
        else -> target.normalize()
    }
}
