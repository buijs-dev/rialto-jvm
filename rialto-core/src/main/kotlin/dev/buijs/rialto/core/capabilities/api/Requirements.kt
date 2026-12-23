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

package dev.buijs.rialto.core.capabilities.api

import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.ShapeUpdateStrategy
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
 * Finds the capabilities and strategies that a contract uses (K1.4, C8.3).
 *
 * A generator must support these to generate the contract. It only checks the requirements of the profiles it
 * implements and ignores the others.
 *
 * Every shared test contract lists them on its `# capabilities:` line, so a conformance runner can select the test
 * contracts of a level.
 *
 * Each profile finds its own capabilities, in its own package under `dev.buijs.rialto.core.profiles`. This object
 * combines them and adds the strategies.
 */
public object Requirements {
    /**
     * Returns the requirements of [contract], grouped by profile, with the strategies last.
     *
     * Each capability appears once, with the pointer of the first place that uses it.
     *
     * **Not found.** The sources are not read. A capability that only follows from an external schema is therefore
     * missing. An example is `mapping.collection` for a list on the external side alone. The result can then also hold
     * a capability without its prerequisite, such as `mapping.collection.set`.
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
     * Returns the strategies that [contract] selects, each with the concern it is chosen for (C8.3).
     *
     * A strategy appears once per profile and concern, so the same name can appear for two concerns.
     */
    private fun strategies(contract: Contract): List<Requirement> =
        listOf(
            listStrategies(contract),
            shapeStrategies(contract),
            errorStrategies(contract),
            eventStrategies(contract),
            streamStrategies(contract),
        ).flatten()
            // One name may be the strategy of two concerns of a profile: each concern keeps its own.
            .distinctBy { Triple(it.profile, it.concern, it.identifier) }

    private fun listStrategies(contract: Contract): List<Requirement> =
        contract.operations.flatMap { (name, operation) ->
            val list = operation.list ?: return@flatMap emptyList()
            val at = Pointer.of(ContractKeys.OPERATIONS, name, ContractKeys.LIST)
            // A local list has no encodings (Q1.6).
            listOfNotNull(
                strategy(
                    profile = Profiles.QUERY,
                    concern = "pagination",
                    name = list.pagination.strategy,
                    pointer = at / ContractKeys.PAGINATION / ContractKeys.STRATEGY,
                ),
                list.filter?.encoding?.let {
                    strategy(
                        profile = Profiles.QUERY,
                        concern = "filter",
                        name = it,
                        pointer = at / ContractKeys.FILTER / ContractKeys.ENCODING,
                    )
                },
                list.sort?.encoding?.let {
                    strategy(
                        profile = Profiles.QUERY,
                        concern = "sort",
                        name = it,
                        pointer = at / ContractKeys.SORT / ContractKeys.ENCODING,
                    )
                },
            )
        }

    private fun shapeStrategies(contract: Contract): List<Requirement> =
        contract.shapes.mapNotNull { (name, shape) ->
            shape.strategy?.let {
                strategy(
                    profile = Profiles.LIFECYCLE,
                    concern = "update",
                    name = if (it == ShapeUpdateStrategy.MERGE_PATCH) "merge-patch" else "replace",
                    pointer = Pointer.of(ContractKeys.SHAPES, name, ContractKeys.STRATEGY),
                )
            }
        }

    private fun errorStrategies(contract: Contract): List<Requirement> {
        val errors = contract.errors ?: return emptyList()
        return listOf(
            strategy(
                profile = Profiles.ERRORS,
                concern = "identify",
                name = errors.identify,
                pointer = Pointer.of(ContractKeys.ERRORS, ContractKeys.IDENTIFY),
            ),
            strategy(
                profile = Profiles.ERRORS,
                concern = "location",
                name = errors.wire.locationFormat,
                pointer = Pointer.of(ContractKeys.ERRORS, ContractKeys.WIRE, ContractKeys.LOCATION_FORMAT),
            ),
        )
    }

    /**
     * Returns the content mode of each event, as a requirement for the server only.
     *
     * The mode is how a server puts events on a broker. A client of a stream receives them as JSON (A5.1).
     */
    private fun eventStrategies(contract: Contract): List<Requirement> =
        contract.events.map { (name, event) ->
            strategy(
                profile = Profiles.EVENTS,
                concern = "mode",
                name = event.mode,
                pointer = Pointer.of(ContractKeys.EVENTS, name, ContractKeys.MODE),
            ).copy(side = RequirementSide.SERVER)
        }

    private fun streamStrategies(contract: Contract): List<Requirement> =
        contract.streams.map { (name, stream) ->
            strategy(
                profile = Profiles.EVENTS,
                concern = "transport",
                name = stream.transport,
                pointer = Pointer.of(ContractKeys.STREAMS, name, ContractKeys.TRANSPORT),
            )
        }

    /** Returns the strategy [name], chosen at [pointer] for the [concern] of [profile]. */
    private fun strategy(
        profile: String,
        concern: String,
        name: String,
        pointer: Pointer,
    ): Requirement =
        Requirement(
            profile = profile,
            identifier = name,
            pointer = pointer.text,
            strategy = true,
            concern = concern,
        )
}
