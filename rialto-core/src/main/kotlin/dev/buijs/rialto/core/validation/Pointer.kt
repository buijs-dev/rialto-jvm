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

package dev.buijs.rialto.core.validation

import dev.buijs.rialto.core.utilities.JsonPointer

/**
 * A JSON Pointer that is built one segment at a time. Each segment is escaped when it is added.
 *
 * For example: `Pointer.of(ContractKeys.STORAGE, name) / ContractKeys.TABLE`.
 */
@JvmInline
internal value class Pointer(
    val text: String,
) {
    operator fun div(segment: Any): Pointer = Pointer(text + JsonPointer.of(segment))

    companion object {
        fun of(vararg segments: Any): Pointer = Pointer(JsonPointer.of(*segments))
    }
}
