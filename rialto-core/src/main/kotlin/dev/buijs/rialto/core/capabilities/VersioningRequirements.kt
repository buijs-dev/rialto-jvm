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

package dev.buijs.rialto.core.capabilities

import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Operation
import dev.buijs.rialto.core.model.RestRef
import dev.buijs.rialto.core.model.SourceKind
import dev.buijs.rialto.core.model.SourceStatus
import dev.buijs.rialto.core.validation.Pointer

/** Finds the versioning capabilities: several OpenAPI sources, and deprecation. */
internal fun versioningRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.VERSIONING) { versions(contract) }

private fun Found.versions(contract: Contract) {
    val openApi = contract.sources.filterValues { it.kind == SourceKind.OPENAPI }
    if (openApi.size > 1) {
        add("multi-source", Pointer.of(Keys.SOURCES))
    }

    contract.operations.forEach { (name, operation) -> operation(Pointer.of(Keys.OPERATIONS, name), operation) }
    openApi.filterValues { it.status == SourceStatus.DEPRECATED }.keys.forEach {
        add("deprecation", Pointer.of(Keys.SOURCES, it, Keys.STATUS))
    }
}

private fun Found.operation(
    at: Pointer,
    operation: Operation,
) {
    if (operation.rest is RestRef.PerSource) {
        add("multi-source", at / Keys.REST)
    }

    operation.deprecated?.let { add("deprecation", at / Keys.DEPRECATED) }
}
