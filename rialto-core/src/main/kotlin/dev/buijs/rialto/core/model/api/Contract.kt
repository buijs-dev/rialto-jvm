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

import com.fasterxml.jackson.annotation.JsonAnyGetter
import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonProperty
import dev.buijs.rialto.core.model.ContractValues

/**
 * A Rialto contract as it is written in the document (contract format 1.0.0).
 *
 * **Content.** A contract describes one service or application once, independent of language and framework. The profile
 * that owns a section defines its meaning. The main sections describe:
 *
 * - the data ([types] and [shapes])
 * - how that data travels over REST and events ([operations] and [events])
 * - how the data is stored ([storage])
 * - how the data is shown ([views])
 *
 * **Use.** Validation produces this model, and the checks, `diff` and generators read it. The rules are in the checks,
 * so that the model only represents the document.
 *
 * **Sections.** Each property is one top-level section, named as in the document. An absent section is empty, or null
 * when the section is a single object.
 */
public data class Contract(
    val rialto: String,
    val info: ContractInfo,
    val sources: Map<String, Source> = emptyMap(),
    val auth: Auth? = null,
    val types: Map<String, TypeDecl> = emptyMap(),
    val shapes: Map<String, Shape> = emptyMap(),
    val errors: Errors? = null,
    val operations: Map<String, Operation> = emptyMap(),
    val events: Map<String, Event> = emptyMap(),
    val streams: Map<String, EventStream> = emptyMap(),
    val subscriptions: Map<String, EventSubscription> = emptyMap(),
    val mappings: List<Mapping> = emptyList(),
    val storage: Map<String, Storage> = emptyMap(),
    val views: Map<String, View> = emptyMap(),
    /** The menu of the application (U5.9). */
    val navigation: Navigation? = null,

    /**
     * The top-level extension keys, written `x-<generator>-<name>` (K1.8).
     *
     * They are kept so that they are not lost when the contract is written again.
     */
    @param:JsonAnySetter
    @get:JsonAnyGetter
    val extensions: Map<String, Any?> = emptyMap(),
)

/**
 * The name of what the contract describes, and the version of the contract.
 *
 * @property version the version of the contract itself, not of the contract format
 */
public data class ContractInfo(
    val name: String,
    val version: String,
)

/**
 * The kind of a source.
 *
 * @property label the `kind` as written in the contract
 */
public enum class SourceKind(
    public val label: String,
) {
    @JsonProperty(ContractValues.OPENAPI)
    OPENAPI(ContractValues.OPENAPI),

    @JsonProperty(ContractValues.ASYNCAPI)
    ASYNCAPI(ContractValues.ASYNCAPI),

    @JsonProperty(ContractValues.JSONSCHEMA)
    JSONSCHEMA(ContractValues.JSONSCHEMA),

    @JsonProperty(ContractValues.SQL)
    SQL(ContractValues.SQL),
}

/** Whether a source is the version in use, or an older one that is still supported. */
public enum class SourceStatus {
    @JsonProperty(ContractValues.CURRENT)
    CURRENT,

    @JsonProperty(ContractValues.DEPRECATED)
    DEPRECATED,
}

/**
 * A document that the contract refers to, declared under `sources`.
 *
 * It is an OpenAPI, AsyncAPI, JSON Schema or SQL document. The contract never repeats what such a document already
 * defines. [Sources][dev.buijs.rialto.core.sources.api.Sources] loads the document.
 *
 * @property path a path relative to the contract, an `https` URL (K4), or for SQL a glob over migrations (K1.9)
 * @property dialect the SQL dialect, only for an SQL source
 * @property version the version of the document, for every kind except SQL. A contract can list several versions of an
 *   API.
 * @property status whether this version is current or deprecated, for every kind except SQL
 */
public data class Source(
    val kind: SourceKind,
    val path: String,
    val dialect: String? = null,
    val version: String? = null,
    val status: SourceStatus? = null,
    val deprecated: String? = null,
    val sunset: String? = null,
    val successor: String? = null,
)
