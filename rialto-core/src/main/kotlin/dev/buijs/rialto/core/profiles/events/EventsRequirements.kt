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

package dev.buijs.rialto.core.profiles.events

import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.api.Requirement
import dev.buijs.rialto.core.capabilities.api.RequirementSide
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the events capabilities for publishing, consuming, content modes and streams.
 *
 * The content mode of an event only counts when the event is published or consumed.
 */
internal fun eventsRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.EVENTS, RequirementSide.SERVER) {
        val used = published(contract) + consumed(contract)
        used.forEach { name ->
            contract.events[name]?.let {
                add(
                    capability = "mode.${it.mode}",
                    pointer = Pointer.of(ContractKeys.EVENTS, name, ContractKeys.MODE),
                )
            }
        }

        // A stream has a server end and a client end (A5.2).
        contract.streams.forEach { (name, stream) ->
            add(
                capability = "stream.${stream.transport}",
                pointer = Pointer.of(ContractKeys.STREAMS, name, ContractKeys.TRANSPORT),
                side = null,
            )
        }
    }

/**
 * Adds publishing for each operation and transition rule that emits events.
 *
 * @return the emitted events, in the order found
 */
private fun RequirementCollector.published(contract: Contract): Set<String> {
    val events = mutableSetOf<String>()
    contract.operations.filterValues { it.emits.isNotEmpty() }.forEach { (name, operation) ->
        add("publish", Pointer.of(ContractKeys.OPERATIONS, name, ContractKeys.EMITS))
        events += operation.emits
    }

    // A rule's events are published whichever operation performs it (L5.10).
    contract.types.forEach { (name, type) ->
        val rules = (type as? TypeDecl.Entity)?.transitions?.rules.orEmpty()
        rules.filterValues { it.emits.isNotEmpty() }.forEach { (rule, declaration) ->
            add(
                "publish",
                Pointer.of(
                    ContractKeys.TYPES,
                    name,
                    ContractKeys.TRANSITIONS,
                    ContractKeys.RULES,
                    rule,
                    ContractKeys.EMITS,
                ),
            )
            events += declaration.emits
        }
    }

    return events
}

/**
 * Adds consuming for each subscription.
 *
 * @return the consumed events, in the order of the subscriptions
 */
private fun RequirementCollector.consumed(contract: Contract): Set<String> {
    contract.subscriptions.keys.forEach { add("consume", Pointer.of(ContractKeys.SUBSCRIPTIONS, it)) }
    return contract.subscriptions.values
        .map { it.event }
        .toSet()
}
