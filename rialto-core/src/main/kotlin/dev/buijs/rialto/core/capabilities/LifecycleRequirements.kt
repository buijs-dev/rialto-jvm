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

import dev.buijs.rialto.core.model.As
import dev.buijs.rialto.core.model.Command
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Operation
import dev.buijs.rialto.core.model.Shape
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.UpdateStrategy
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.Pointer

/** Finds the lifecycle capabilities of commands, operations and entities. */
internal fun lifecycleRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.LIFECYCLE) {
        contract.shapes.forEach { (name, shape) -> command(Pointer.of(Keys.SHAPES, name), shape) }
        contract.operations.forEach { (name, operation) -> operation(Pointer.of(Keys.OPERATIONS, name), operation) }
        contract.types.forEach { (name, type) ->
            (type as? TypeDecl.Entity)?.let { entity(Pointer.of(Keys.TYPES, name), it) }
        }
    }

private fun Found.command(
    at: Pointer,
    shape: Shape,
) {
    when {
        shape.command == Command.CREATE -> add("create", at / Keys.COMMAND)
        shape.strategy == UpdateStrategy.MERGE_PATCH -> add("update.merge-patch", at / Keys.STRATEGY)
        shape.strategy == UpdateStrategy.REPLACE -> add("update.replace", at / Keys.STRATEGY)
    }

    // A reference the create command links or creates (L1.7).
    shape.properties.filterValues { it.asForm == As.IDENTITY_OR_COMMAND }.keys.forEach {
        add("reference-or-create", at / Keys.PROPERTIES / it / Keys.AS)
    }
}

private fun Found.operation(
    at: Pointer,
    operation: Operation,
) {
    if (operation.lifecycle == Values.DELETE) {
        add("delete", at / Keys.LIFECYCLE)
    }

    if (operation.lifecycle == Values.RESTORE) {
        add("restore", at / Keys.LIFECYCLE)
    }

    if (operation.idempotency != null) {
        add("idempotency", at / Keys.IDEMPOTENCY)
    }

    if (operation.batch != null) {
        add("batch", at / Keys.BATCH)
    }

    transition(at, operation)
    if (operation.link != null) {
        add("link", at / Keys.LINK)
    }
}

/**
 * Adds the transition an operation performs.
 *
 * That is either a transition by a rule, or a delete that is allowed only from certain states (`from`).
 */
private fun Found.transition(
    at: Pointer,
    operation: Operation,
) {
    operation.transitionRef?.let { transition ->
        add(TRANSITION, at / Keys.TRANSITION)
        if (transition.select != null) {
            add("transition.select", at / Keys.TRANSITION)
        }

        if (operation.lifecycle == Values.CREATE) {
            add("transition.create", at / Keys.TRANSITION)
        }
    }

    if (operation.from.isNotEmpty()) {
        add(TRANSITION, at / Keys.FROM)
        add("transition.delete", at / Keys.FROM)
    }
}

private fun Found.entity(
    at: Pointer,
    entity: TypeDecl.Entity,
) {
    entity.transitions?.rules?.filterValues { it.sets.isNotEmpty() }?.keys?.forEach {
        val setsAt = at / Keys.TRANSITIONS / Keys.RULES / it / Keys.SETS
        add(TRANSITION, setsAt)
        add("transition.sets", setsAt)
    }

    entity.properties.filterValues { it.immutable }.keys.forEach {
        add("immutable", at / Keys.PROPERTIES / it / Keys.IMMUTABLE)
    }
}

/** The capability of a transition: `lifecycle.transition`. */
private const val TRANSITION = "transition"
