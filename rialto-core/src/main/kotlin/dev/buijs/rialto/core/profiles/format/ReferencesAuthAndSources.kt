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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.validation.Pointer

/**
 * Returns the references of the `auth` section.
 *
 * Each client refers to its provider. Each scope and API key refers to a security scheme in an OpenAPI source.
 */
internal fun Contract.authReferences(): List<Reference> =
    collectReferences {
        val auth = auth ?: return@collectReferences
        val at = Pointer.of(ContractKeys.AUTH)
        auth.clients.forEach { (name, client) ->
            name(ReferenceKind.PROVIDER, client.provider, at / ContractKeys.CLIENTS / name / ContractKeys.PROVIDER)
        }

        auth.scopes.forEach { (scope, declaration) ->
            external(
                reference = declaration.scheme,
                at = at / ContractKeys.SCOPES / scope / ContractKeys.SCHEME,
                use = ReferenceSourceUse.OPENAPI,
            )
        }

        auth.apiKeys.forEach { (key, declaration) ->
            external(
                reference = declaration.scheme,
                at = at / ContractKeys.API_KEYS / key / ContractKeys.SCHEME,
                use = ReferenceSourceUse.OPENAPI,
            )
        }
    }

/**
 * Returns the references of the `sources` section.
 *
 * These are the successors of the sources, which must be declared sources themselves.
 */
internal fun Contract.sourceReferences(): List<Reference> =
    collectReferences {
        sources.forEach { (name, source) ->
            name(ReferenceKind.SOURCE, source.successor, Pointer.of(ContractKeys.SOURCES, name, ContractKeys.SUCCESSOR))
        }
    }
