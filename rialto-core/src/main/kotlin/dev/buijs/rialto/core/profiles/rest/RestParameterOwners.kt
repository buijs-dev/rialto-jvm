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
package dev.buijs.rialto.core.profiles.rest

import dev.buijs.rialto.core.model.api.Operation
import dev.buijs.rialto.core.profiles.mapping.MappingContractProperty
import dev.buijs.rialto.core.validation.ContractTypes

/** Finds the property of the contract that a parameter belongs to (R1.5d). */
internal class RestParameterOwners(
    private val types: ContractTypes,
) {
    /**
     * Returns the property that the entry of [parameter] names, on the first type or shape that has it (R1.5d).
     *
     * The result is null when none has it, or when [operation] has no entry for the parameter.
     */
    fun propertyOf(
        operation: Operation,
        parameter: RestParameter,
    ): MappingContractProperty? {
        val path = operation.parameters[parameter.name] ?: return null
        return candidatesFor(operation, parameter)
            .firstOrNull { types.resolvePath(it, path) != null }
            ?.let { MappingContractProperty(it, path) }
    }

    /**
     * Returns the types and shapes that can have the property of a parameter, in the order in which they count (R1.5d).
     *
     * A parameter in the path of an operation with a subject belongs to the subject.
     */
    fun candidatesFor(
        operation: Operation,
        parameter: RestParameter,
    ): List<String> {
        val subject = operation.subject?.type
        return if (subject != null && parameter.inPath) {
            listOf(subject)
        } else {
            listOfNotNull(
                operation.input,
                subject,
                operation.outputType,
                operation.transitionRef?.entity,
                operation.link?.owner,
            ).distinct()
        }
    }
}
