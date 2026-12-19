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

package dev.buijs.rialto.core.api.capabilities

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.ShapeUpdateStrategy
import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.profiles.auth.authRequirements
import dev.buijs.rialto.core.profiles.domain.domainRequirements
import dev.buijs.rialto.core.profiles.errors.errorsRequirements
import dev.buijs.rialto.core.profiles.events.eventsRequirements
import dev.buijs.rialto.core.profiles.lifecycle.lifecycleRequirements
import dev.buijs.rialto.core.profiles.mapping.mappingRequirements
import dev.buijs.rialto.core.profiles.persistence.persistenceRequirements
import dev.buijs.rialto.core.profiles.presentation.presentationRequirements
import dev.buijs.rialto.core.profiles.query.queryRequirements
import dev.buijs.rialto.core.profiles.rest.restRequirements
import dev.buijs.rialto.core.profiles.versioning.versioningRequirements
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the capabilities and strategies a contract uses (K1.4, C8.3): what a generator must support to generate it.
 *
 * A generator checks only the requirements of the profiles it implements and ignores the others. Every shared test
 * contract lists these on its `# capabilities:` line, so a conformance runner can select the test contracts of a
 * level. This object is the one place that decides what a contract uses; each profile finds its own capabilities in
 * its own file of this package.
 */
public object Requirements {
    /**
     * Returns the requirements of [contract], grouped by profile, with the strategies last.
     *
     * Each capability appears once, with the pointer of the first place that uses it.
     */
    public fun of(contract: Contract): List<Requirement> =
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

    /**
     * Returns the strategies a contract selects explicitly (C8.3), each with the concern it is chosen for.
     *
     * Each strategy appears once per profile and concern, so one name can be listed for two concerns.
     */
    private fun strategies(contract: Contract): List<Requirement> {
        val found = mutableListOf<Requirement>()

        fun add(
            profile: String,
            concern: String,
            strategy: String,
            pointer: Pointer,
            side: RequirementSide? = null,
        ) {
            found += Requirement(profile, strategy, pointer.text, strategy = true, side = side, concern = concern)
        }

        contract.operations.forEach { (name, operation) ->
            val list = operation.list ?: return@forEach
            val listAt = Pointer.of(ContractKeys.OPERATIONS, name, ContractKeys.LIST)
            add(
                Profiles.QUERY,
                "pagination",
                list.pagination.strategy,
                listAt / ContractKeys.PAGINATION / ContractKeys.STRATEGY,
            )
            // A local list has no encodings (Q1.6).
            list.filter?.encoding?.let {
                add(
                    Profiles.QUERY,
                    "filter",
                    it,
                    listAt / ContractKeys.FILTER / ContractKeys.ENCODING,
                )
            }

            list.sort?.encoding?.let {
                add(
                    Profiles.QUERY,
                    "sort",
                    it,
                    listAt / ContractKeys.SORT / ContractKeys.ENCODING,
                )
            }
        }

        contract.shapes.forEach { (name, shape) ->
            shape.strategy?.let {
                val strategy = if (it == ShapeUpdateStrategy.MERGE_PATCH) "merge-patch" else "replace"
                add(
                    Profiles.LIFECYCLE,
                    "update",
                    strategy,
                    Pointer.of(ContractKeys.SHAPES, name, ContractKeys.STRATEGY),
                )
            }
        }

        contract.errors?.let {
            add(
                profile = Profiles.ERRORS,
                concern = "identify",
                strategy = it.identify,
                pointer = Pointer.of(ContractKeys.ERRORS, ContractKeys.IDENTIFY),
            )
            add(
                profile = Profiles.ERRORS,
                concern = "location",
                strategy = it.wire.locationFormat,
                pointer = Pointer.of(ContractKeys.ERRORS, ContractKeys.WIRE, ContractKeys.LOCATION_FORMAT),
            )
        }

        // The content mode is how a server puts events on a broker; a stream client receives them as JSON (A5.1).
        contract.events.forEach { (name, event) ->
            add(
                Profiles.EVENTS,
                "mode",
                event.mode,
                Pointer.of(ContractKeys.EVENTS, name, ContractKeys.MODE),
                RequirementSide.SERVER,
            )
        }

        contract.streams.forEach { (name, stream) ->
            add(
                Profiles.EVENTS,
                "transport",
                stream.transport,
                Pointer.of(ContractKeys.STREAMS, name, ContractKeys.TRANSPORT),
            )
        }

        // One name may be the strategy of two concerns of a profile: each concern keeps its own.
        return found.distinctBy { Triple(it.profile, it.concern, it.identifier) }
    }
}
