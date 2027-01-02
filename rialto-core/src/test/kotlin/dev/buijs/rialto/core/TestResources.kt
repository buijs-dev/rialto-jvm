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
package dev.buijs.rialto.core

import dev.buijs.rialto.core.schema.ContractSchema
import java.nio.file.Path

/** Returns the file or directory [name] of the test resources, such as `/rialto-spec`. */
internal fun resourcePath(name: String): Path =
    Path.of(requireNotNull(object {}.javaClass.getResource(name)) { "There is no test resource '$name'" }.toURI())

/** Returns the text of the JSON Schema of the contract that is in the jar. */
internal fun bundledSchema(): String {
    val name = "contract-1.0.0.schema.json"
    return requireNotNull(ContractSchema::class.java.getResource(name)) { "The jar has no '$name'" }.readText()
}
