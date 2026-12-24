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

package dev.buijs.rialto.core.model.api

import com.fasterxml.jackson.annotation.JsonProperty
import dev.buijs.rialto.core.model.ContractValues

/**
 * The `auth` section (auth profile, S).
 *
 * It describes who issues tokens ([providers]), which clients sign in ([clients]) and how claims identify the caller
 * ([claims]). It also declares the [scopes] and [apiKeys] that operations can require.
 */
public data class Auth(
    val providers: Map<String, AuthProvider>,
    val clients: Map<String, AuthClient> = emptyMap(),
    val claims: AuthClaims? = null,
    val scopes: Map<String, AuthScope> = emptyMap(),
    val apiKeys: Map<String, AuthApiKey> = emptyMap(),
)

/** A party that issues access tokens, with the URL of its [issuer]. */
public data class AuthProvider(
    val issuer: String,
    /** How the access tokens of the provider are verified. Null means [AuthVerification.JWT]. */
    val verification: AuthVerification? = null,
)

/** How a server verifies access tokens of a provider (S3.1, S6.4). */
public enum class AuthVerification {
    @JsonProperty(ContractValues.JWT)
    JWT,

    @JsonProperty(ContractValues.INTROSPECTION)
    INTROSPECTION,
}

/**
 * An API key with which services sign in (S6).
 *
 * @property scheme the `apiKey` security scheme in OpenAPI
 * @property lookup a reference to the hand-written code that looks up a key
 */
public data class AuthApiKey(
    val scheme: String,
    val lookup: String,
)

/** The OAuth 2 flow with which a client gets its tokens. */
public enum class AuthFlow {
    @JsonProperty(ContractValues.AUTHORIZATION_CODE)
    AUTHORIZATION_CODE,

    @JsonProperty(ContractValues.CLIENT_CREDENTIALS)
    CLIENT_CREDENTIALS,
}

/** An application that signs in at [provider] with [flow], and asks for [scopes]. */
public data class AuthClient(
    val provider: String,
    val clientId: String,
    val flow: AuthFlow,
    val scopes: List<String> = emptyList(),
)

/** The claims of a token that say who the caller is. */
public data class AuthClaims(
    val subject: String? = null,
    val roles: List<String> = emptyList(),
    val tenant: String? = null,
    val service: String? = null,
)

/**
 * A permission that an operation can require.
 *
 * @property scheme the security scheme in OpenAPI that declares the scope
 */
public data class AuthScope(
    val description: String? = null,
    val scheme: String,
)
