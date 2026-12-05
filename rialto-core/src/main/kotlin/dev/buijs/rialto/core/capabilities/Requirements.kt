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
import dev.buijs.rialto.core.model.UpdateStrategy
import dev.buijs.rialto.core.validation.Pointer

/**
 * The capabilities and strategies a contract uses (K1.4, C8.3), per profile: what a generator must support to
 * generate from it. A generator checks only the requirements of the profiles it implements; it ignores the others.
 *
 * Every shared test contract names these on its `# capabilities:` line, so a conformance runner can select the test
 * contracts of a level. This object is the one place that decides what a contract uses; each profile finds its own
 * capabilities in a file of this package.
 */
object Requirements {
    /** The requirements of [contract], per profile; each capability once, at the first place that uses it. */
    fun of(contract: Contract): List<Requirement> =
        buildList {
            addAll(mappingRequirements(contract))
            addAll(domainRequirements(contract))
            addAll(lifecycleRequirements(contract))
            addAll(persistenceRequirements(contract))
            addAll(errorsRequirements(contract))
            addAll(authRequirements(contract))
            addAll(eventsRequirements(contract))
            addAll(versioningRequirements(contract))
            addAll(queryRequirements(contract))
            addAll(restRequirements(contract))
            addAll(presentationRequirements(contract))
            addAll(strategies(contract))
        }

    /** The strategies a contract selects explicitly (C8.3), each with the concern it is chosen for. */
    private fun strategies(contract: Contract): List<Requirement> {
        val found = mutableListOf<Requirement>()

        fun add(
            profile: String,
            concern: String,
            strategy: String,
            pointer: Pointer,
            side: Side? = null,
        ) {
            found += Requirement(profile, strategy, pointer.text, strategy = true, side = side, concern = concern)
        }

        contract.operations.forEach { (name, operation) ->
            val list = operation.list ?: return@forEach
            val listAt = Pointer.of(Keys.OPERATIONS, name, Keys.LIST)
            add("query", "pagination", list.pagination.strategy, listAt / Keys.PAGINATION / Keys.STRATEGY)
            // A local list has no encodings (Q1.6).
            list.filter?.encoding?.let { add("query", "filter", it, listAt / Keys.FILTER / Keys.ENCODING) }
            list.sort?.encoding?.let { add("query", "sort", it, listAt / Keys.SORT / Keys.ENCODING) }
        }

        contract.shapes.forEach { (name, shape) ->
            shape.strategy?.let {
                val strategy = if (it == UpdateStrategy.MERGE_PATCH) "merge-patch" else "replace"
                add("lifecycle", "update", strategy, Pointer.of(Keys.SHAPES, name, Keys.STRATEGY))
            }
        }

        contract.errors?.let {
            add("errors", "identify", it.identify, Pointer.of(Keys.ERRORS, Keys.IDENTIFY))
            add("errors", "location", it.wire.locationFormat, Pointer.of(Keys.ERRORS, Keys.WIRE, Keys.LOCATION_FORMAT))
        }

        // The content mode is how a server puts events on a broker; a stream client receives them as JSON (A5.1).
        contract.events.forEach { (name, event) ->
            add("events", "mode", event.mode, Pointer.of(Keys.EVENTS, name, Keys.MODE), Side.SERVER)
        }

        contract.streams.forEach { (name, stream) ->
            add("events", "transport", stream.transport, Pointer.of(Keys.STREAMS, name, Keys.TRANSPORT))
        }

        // One name may be the strategy of two concerns of a profile: each concern keeps its own.
        return found.distinctBy { Triple(it.profile, it.concern, it.identifier) }
    }
}
