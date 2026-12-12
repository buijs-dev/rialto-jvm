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

import dev.buijs.rialto.core.model.Auth
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Flow
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Operation
import dev.buijs.rialto.core.model.Role
import dev.buijs.rialto.core.model.Shape
import dev.buijs.rialto.core.model.Verification
import dev.buijs.rialto.core.validation.Pointer

/** Finds the auth capabilities: enforcement on servers, sign-in on clients and guards in views. */
internal fun authRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.AUTH, Side.SERVER) {
        val auth = contract.auth
        auth?.let { enforcement(it) }
        contract.operations.forEach { (name, operation) -> operation(Pointer.of(Keys.OPERATIONS, name), operation) }
        contract.shapes.forEach { (name, shape) -> actors(Pointer.of(Keys.SHAPES, name, Keys.PROPERTIES), shape) }
        // P6.11: the values of a scope come from the verified tenant or actor (S4.1, S4.2).
        contract.storage.filterValues { it.scope.isNotEmpty() }.keys.forEach {
            add(SERVER, Pointer.of(Keys.STORAGE, it, Keys.SCOPE))
        }

        auth?.let { signIn(contract, it) }
    }

/** Adds what the server verifies with: the auth section itself, an API key and token introspection. */
private fun Found.enforcement(auth: Auth) {
    add(SERVER, Pointer.of(Keys.AUTH))
    auth.apiKeys.keys
        .firstOrNull()
        ?.let { add("server.api-key", Pointer.of(Keys.AUTH, Keys.API_KEYS, it)) }

    auth.providers.entries.firstOrNull { it.value.verification == Verification.INTROSPECTION }?.let {
        add("server.introspection", Pointer.of(Keys.AUTH, Keys.PROVIDERS, it.key, Keys.VERIFICATION))
    }
}

/**
 * Adds `auth.server` when the operation needs the verified principal (R1.8, S4.1).
 *
 * That is the case when it has principals, a policy, or a subject found by actor.
 */
private fun Found.operation(
    at: Pointer,
    operation: Operation,
) {
    val authorized = operation.principals.isNotEmpty() || operation.policy != null
    if (authorized || operation.subject?.actor == true) {
        add(SERVER, at)
    }
}

/** Adds the shape properties that the verified actor fills: by role `actor`, or through `via`. */
private fun Found.actors(
    at: Pointer,
    shape: Shape,
) {
    shape.properties.forEach { (property, declaration) ->
        if (declaration.role == Role.ACTOR) {
            add(SERVER, at / property / Keys.ROLE)
        }

        if (declaration.via != null) {
            add("server.actor-via", at / property / Keys.VIA)
        }
    }
}

/** Adds signing in: the flow of each client, and the guard of the views. */
private fun Found.signIn(
    contract: Contract,
    auth: Auth,
) {
    auth.clients.forEach { (name, client) ->
        val flow =
            when (client.flow) {
                Flow.AUTHORIZATION_CODE -> "client.authorization-code"
                Flow.CLIENT_CREDENTIALS -> "client.client-credentials"
            }

        add(flow, Pointer.of(Keys.AUTH, Keys.CLIENTS, name, Keys.FLOW), Side.CLIENT)
    }

    if (contract.views.isNotEmpty()) {
        add("view", Pointer.of(Keys.VIEWS), Side.VIEW)
    }
}

/** The capability of a server that verifies the principal: `auth.server`. */
private const val SERVER = "server"
