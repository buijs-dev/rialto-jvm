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

package dev.buijs.rialto.core.api.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode

public data class MappingConverter(
    val toTarget: String? = null,
    val toSource: String? = null,
    val nulls: String? = null,
    val scope: String? = null,
)

/**
 * The `source` of a mapped property: the path on the source side that corresponds to the target property (M2.8).
 *
 * The path is on the source side whatever the direction of the mapping. A property carried as `[identity, command]`
 * has a path per form instead (L1.7).
 */
public sealed interface MappingSourcePath {
    public data class Path(
        @get:JsonValue
        val path: String,
    ) : MappingSourcePath

    public data class Forms(
        val identity: String,
        val command: String,
    ) : MappingSourcePath

    /** Every source path: the one path, or that of each form. */
    @get:JsonIgnore
    public val paths: List<String> get() =
        when (this) {
            is Path -> listOf(path)
            is Forms -> listOf(identity, command)
        }

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): MappingSourcePath =
            if (node.isString) {
                Path(node.asString())
            } else {
                Forms(node.path(ContractKeys.IDENTITY).asString(), node.path(ContractKeys.COMMAND).asString())
            }
    }
}

/** The entry of one target property under `properties` of a mapping: where its value comes from, and how (M2.8). */
public data class MappingProperty(
    val source: MappingSourcePath? = null,

    /** Only ever written as `true` (the schema has no `custom: false`). */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val custom: Boolean = false,

    val converter: MappingConverter? = null,
    val members: Map<String, String> = emptyMap(),
    val fallback: String? = null,
    /** With `keep`, an enum value outside [members] is carried over unchanged (M3.5). */
    val unknown: String? = null,
    val onDuplicate: String? = null,
    /** With `stored`, the property carries the stored version of the entity on the other side (M2.9). */
    val version: String? = null,
    /** The name of a boolean flag that is true when this source property was present in the input (M3.11). */
    val presence: String? = null,
) {
    /** Whether the property carries the stored version (`version: stored`, M2.9). */
    @get:JsonIgnore
    val storedVersion: Boolean get() = version == ContractValues.STORED

    /** Whether other enum values are carried over unchanged (`unknown: keep`, M3.5). */
    @get:JsonIgnore
    val keepsUnknown: Boolean get() = unknown == ContractValues.KEEP

    /** The path of [source] in its path form; null without [source] or for `{identity, command}`. */
    @get:JsonIgnore
    val sourcePath: String? get() = (source as? MappingSourcePath.Path)?.path
}

/**
 * A mapping under `mappings` (mapping profile, M): how one type or external schema converts into another.
 *
 * An example is a domain type converted into the schema of an OpenAPI body, property by property. Stating the
 * correspondence in the contract lets it be checked and generated instead of written by hand in each code base.
 */
public data class Mapping(
    val source: String,
    val target: String,
    val direction: String,
    val properties: Map<String, MappingProperty> = emptyMap(),
    val ignore: List<String> = emptyList(),
    val variants: Map<String, String> = emptyMap(),
)
