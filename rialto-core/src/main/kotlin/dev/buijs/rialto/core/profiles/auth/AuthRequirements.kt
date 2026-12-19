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

package dev.buijs.rialto.core.profiles.auth

import dev.buijs.rialto.core.api.capabilities.Requirement
import dev.buijs.rialto.core.api.capabilities.RequirementSide
import dev.buijs.rialto.core.api.model.Auth
import dev.buijs.rialto.core.api.model.AuthFlow
import dev.buijs.rialto.core.api.model.AuthVerification
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Operation
import dev.buijs.rialto.core.api.model.Shape
import dev.buijs.rialto.core.api.model.ShapeRole
import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.Pointer

/** Finds the auth capabilities: enforcement on servers, sign-in on clients and guards in views. */
internal fun authRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.AUTH, RequirementSide.SERVER) {
        val auth = contract.auth
        auth?.let { enforcement(it) }
        contract.operations.forEach { (name, operation) ->
            operation(Pointer.of(ContractKeys.OPERATIONS, name), operation)
        }

        contract.shapes.forEach { (name, shape) ->
            actors(Pointer.of(ContractKeys.SHAPES, name, ContractKeys.PROPERTIES), shape)
        }

        // P6.11: the values of a scope come from the verified tenant or actor (S4.1, S4.2).
        contract.storage.filterValues { it.scope.isNotEmpty() }.keys.forEach {
            add(SERVER, Pointer.of(ContractKeys.STORAGE, it, ContractKeys.SCOPE))
        }

        auth?.let { signIn(contract, it) }
    }

/** Adds what the server verifies with: the auth section itself, an API key and token introspection. */
private fun RequirementCollector.enforcement(auth: Auth) {
    add(SERVER, Pointer.of(ContractKeys.AUTH))
    auth.apiKeys.keys
        .firstOrNull()
        ?.let { add("server.api-key", Pointer.of(ContractKeys.AUTH, ContractKeys.API_KEYS, it)) }

    auth.providers.entries.firstOrNull { it.value.verification == AuthVerification.INTROSPECTION }?.let {
        add(
            "server.introspection",
            Pointer.of(ContractKeys.AUTH, ContractKeys.PROVIDERS, it.key, ContractKeys.VERIFICATION),
        )
    }
}

/**
 * Adds `auth.server` when the operation needs the verified principal (R1.8, S4.1).
 *
 * That is the case when it has principals, a policy, or a subject found by actor.
 */
private fun RequirementCollector.operation(
    at: Pointer,
    operation: Operation,
) {
    val authorized = operation.principals.isNotEmpty() || operation.policy != null
    if (authorized || operation.subject?.actor == true) {
        add(SERVER, at)
    }
}

/** Adds the shape properties that the verified actor fills: by role `actor`, or through `via`. */
private fun RequirementCollector.actors(
    at: Pointer,
    shape: Shape,
) {
    shape.properties.forEach { (property, declaration) ->
        if (declaration.role == ShapeRole.ACTOR) {
            add(SERVER, at / property / ContractKeys.ROLE)
        }

        if (declaration.via != null) {
            add("server.actor-via", at / property / ContractKeys.VIA)
        }
    }
}

/** Adds signing in: the flow of each client, and the guard of the views. */
private fun RequirementCollector.signIn(
    contract: Contract,
    auth: Auth,
) {
    auth.clients.forEach { (name, client) ->
        val flow =
            when (client.flow) {
                AuthFlow.AUTHORIZATION_CODE -> "client.authorization-code"
                AuthFlow.CLIENT_CREDENTIALS -> "client.client-credentials"
            }

        add(flow, Pointer.of(ContractKeys.AUTH, ContractKeys.CLIENTS, name, ContractKeys.FLOW), RequirementSide.CLIENT)
    }

    if (contract.views.isNotEmpty()) {
        add("view", Pointer.of(ContractKeys.VIEWS), RequirementSide.VIEW)
    }
}

/** The capability of a server that verifies the principal: `auth.server`. */
private const val SERVER = "server"
