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
 * The `source` of a mapped property, which is the corresponding path on the source side of the mapping (M2.8).
 *
 * The path is always on the source side, whatever the direction of the mapping. A property that a command carries as
 * `[identity, command]` has one path for each form (L1.7).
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

    /** All source paths. This is the one path, or the path of each form. */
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

/**
 * How one property of the target corresponds to the source (M2.8).
 *
 * It is declared under `properties` of a mapping, by the name of the target property.
 */
public data class MappingProperty(
    val source: MappingSourcePath? = null,

    /**
     * Whether the entry declares `custom: true`. The schema does not allow `custom: false`, so only true is written.
     */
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
    /**
     * The source property whose presence in the input is recorded by this target property, a boolean flag (M3.11).
     *
     * The flag is true when the source property was present, even when its value was null. For example:
     * `scoreSet: {presence: score}` sets `scoreSet` to true when the input contains `score`.
     */
    val presence: String? = null,
) {
    /** Whether the property carries the stored version (`version: stored`, M2.9). */
    @get:JsonIgnore
    val storedVersion: Boolean get() = version == ContractValues.STORED

    /** Whether other enum values are carried over unchanged (`unknown: keep`, M3.5). */
    @get:JsonIgnore
    val keepsUnknown: Boolean get() = unknown == ContractValues.KEEP

    /** The path of [source], or null when there is no [source] or when it has a path for each form. */
    @get:JsonIgnore
    val sourcePath: String? get() = (source as? MappingSourcePath.Path)?.path
}

/**
 * How one type or external schema converts into another, declared under `mappings` (mapping profile, M).
 *
 * For example, a mapping converts a domain type into the schema of an OpenAPI body, property by property. Because the
 * contract states which properties correspond, the conversion can be checked and generated. Otherwise it would be
 * written by hand in each code base.
 */
public data class Mapping(
    val source: String,
    val target: String,
    val direction: String,
    val properties: Map<String, MappingProperty> = emptyMap(),
    val ignore: List<String> = emptyList(),
    val variants: Map<String, String> = emptyMap(),
)
