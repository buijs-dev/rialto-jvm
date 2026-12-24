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

package dev.buijs.rialto.core.profiles.versioning

import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.api.Requirement
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Operation
import dev.buijs.rialto.core.model.api.OperationRest
import dev.buijs.rialto.core.model.api.SourceKind
import dev.buijs.rialto.core.model.api.SourceStatus
import dev.buijs.rialto.core.validation.Pointer

/** Finds the versioning capabilities, which cover multiple OpenAPI sources and deprecation. */
internal fun versioningRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.VERSIONING) { versions(contract) }

private fun RequirementCollector.versions(contract: Contract) {
    val openApi = contract.sources.filterValues { it.kind == SourceKind.OPENAPI }
    if (openApi.size > 1) {
        add("multi-source", Pointer.of(ContractKeys.SOURCES))
    }

    contract.operations.forEach { (name, operation) -> operation(Pointer.of(ContractKeys.OPERATIONS, name), operation) }
    openApi.filterValues { it.status == SourceStatus.DEPRECATED }.keys.forEach {
        add("deprecation", Pointer.of(ContractKeys.SOURCES, it, ContractKeys.STATUS))
    }
}

private fun RequirementCollector.operation(
    at: Pointer,
    operation: Operation,
) {
    if (operation.rest is OperationRest.PerSource) {
        add("multi-source", at / ContractKeys.REST)
    }

    operation.deprecated?.let { add("deprecation", at / ContractKeys.DEPRECATED) }
}
