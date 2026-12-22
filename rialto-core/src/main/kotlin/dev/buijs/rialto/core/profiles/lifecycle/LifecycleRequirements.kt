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

package dev.buijs.rialto.core.profiles.lifecycle

import dev.buijs.rialto.core.api.capabilities.Requirement
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Operation
import dev.buijs.rialto.core.api.model.Shape
import dev.buijs.rialto.core.api.model.ShapeAs
import dev.buijs.rialto.core.api.model.ShapeCommand
import dev.buijs.rialto.core.api.model.ShapeUpdateStrategy
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.Pointer

/** Finds the lifecycle capabilities of commands, operations and entities. */
internal fun lifecycleRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.LIFECYCLE) {
        contract.shapes.forEach { (name, shape) -> command(Pointer.of(ContractKeys.SHAPES, name), shape) }
        contract.operations.forEach { (name, operation) ->
            operation(Pointer.of(ContractKeys.OPERATIONS, name), operation)
        }

        contract.types.forEach { (name, type) ->
            (type as? TypeDecl.Entity)?.let { entity(Pointer.of(ContractKeys.TYPES, name), it) }
        }
    }

private fun RequirementCollector.command(
    at: Pointer,
    shape: Shape,
) {
    when {
        shape.command == ShapeCommand.CREATE -> add("create", at / ContractKeys.COMMAND)
        shape.strategy == ShapeUpdateStrategy.MERGE_PATCH -> add("update.merge-patch", at / ContractKeys.STRATEGY)
        shape.strategy == ShapeUpdateStrategy.REPLACE -> add("update.replace", at / ContractKeys.STRATEGY)
    }

    // A reference the create command links or creates (L1.7).
    shape.properties.filterValues { it.asForm == ShapeAs.IDENTITY_OR_COMMAND }.keys.forEach {
        add("reference-or-create", at / ContractKeys.PROPERTIES / it / ContractKeys.AS)
    }
}

private fun RequirementCollector.operation(
    at: Pointer,
    operation: Operation,
) {
    if (operation.lifecycle == ContractValues.DELETE) {
        add("delete", at / ContractKeys.LIFECYCLE)
    }

    if (operation.lifecycle == ContractValues.RESTORE) {
        add("restore", at / ContractKeys.LIFECYCLE)
    }

    if (operation.idempotency != null) {
        add("idempotency", at / ContractKeys.IDEMPOTENCY)
    }

    if (operation.batch != null) {
        add("batch", at / ContractKeys.BATCH)
    }

    transition(at, operation)
    if (operation.link != null) {
        add("link", at / ContractKeys.LINK)
    }
}

/**
 * Adds the transition that an operation performs.
 *
 * An operation performs a transition through a rule, or as a delete that is allowed only from certain states (`from`).
 */
private fun RequirementCollector.transition(
    at: Pointer,
    operation: Operation,
) {
    operation.transitionRef?.let { transition ->
        add(TRANSITION, at / ContractKeys.TRANSITION)
        if (transition.select != null) {
            add("transition.select", at / ContractKeys.TRANSITION)
        }

        if (operation.lifecycle == ContractValues.CREATE) {
            add("transition.create", at / ContractKeys.TRANSITION)
        }
    }

    if (operation.from.isNotEmpty()) {
        add(TRANSITION, at / ContractKeys.FROM)
        add("transition.delete", at / ContractKeys.FROM)
    }
}

private fun RequirementCollector.entity(
    at: Pointer,
    entity: TypeDecl.Entity,
) {
    entity.transitions?.rules?.filterValues { it.sets.isNotEmpty() }?.keys?.forEach {
        val setsAt = at / ContractKeys.TRANSITIONS / ContractKeys.RULES / it / ContractKeys.SETS
        add(TRANSITION, setsAt)
        add("transition.sets", setsAt)
    }

    entity.properties.filterValues { it.immutable }.keys.forEach {
        add("immutable", at / ContractKeys.PROPERTIES / it / ContractKeys.IMMUTABLE)
    }
}

/** The capability `lifecycle.transition`, without the prefix of its profile. */
private const val TRANSITION = "transition"
