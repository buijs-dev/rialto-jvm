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
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the events capabilities: publishing, consuming, content modes and streams.
 *
 * A content mode counts only for events that are published or consumed.
 */
internal fun eventsRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.EVENTS, Side.SERVER) {
        val used = published(contract) + consumed(contract)
        used.forEach { name ->
            contract.events[name]?.let { add("mode.${it.mode}", Pointer.of(Keys.EVENTS, name, Keys.MODE)) }
        }

        // A stream has a server end and a client end (A5.2).
        contract.streams.forEach { (name, stream) ->
            add("stream.${stream.transport}", Pointer.of(Keys.STREAMS, name, Keys.TRANSPORT), side = null)
        }
    }

/**
 * Adds publishing where operations and transition rules emit events.
 *
 * @return the events they emit, in the order found
 */
private fun Found.published(contract: Contract): Set<String> {
    val events = mutableSetOf<String>()
    contract.operations.filterValues { it.emits.isNotEmpty() }.forEach { (name, operation) ->
        add("publish", Pointer.of(Keys.OPERATIONS, name, Keys.EMITS))
        events += operation.emits
    }

    // A rule's events are published whichever operation performs it (L5.10).
    contract.types.forEach { (name, type) ->
        val rules = (type as? TypeDecl.Entity)?.transitions?.rules.orEmpty()
        rules.filterValues { it.emits.isNotEmpty() }.forEach { (rule, declaration) ->
            add("publish", Pointer.of(Keys.TYPES, name, Keys.TRANSITIONS, Keys.RULES, rule, Keys.EMITS))
            events += declaration.emits
        }
    }

    return events
}

/**
 * Adds consuming at each subscription.
 *
 * @return the events the subscriptions consume, in their order
 */
private fun Found.consumed(contract: Contract): Set<String> {
    contract.subscriptions.keys.forEach { add("consume", Pointer.of(Keys.SUBSCRIPTIONS, it)) }
    return contract.subscriptions.values
        .map { it.event }
        .toSet()
}
