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

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode

/**
 * The direction in which a mapping converts values (M2.4).
 *
 * @property label the value as written in the contract
 */
public enum class MappingDirection(
    public val label: String,
) {
    /** From the source toward the target. */
    @JsonProperty(ContractValues.TO_TARGET)
    TO_TARGET(ContractValues.TO_TARGET),

    /** From the target toward the source. */
    @JsonProperty(ContractValues.TO_SOURCE)
    TO_SOURCE(ContractValues.TO_SOURCE),

    @JsonProperty(ContractValues.BOTH)
    BOTH(ContractValues.BOTH),
    ;

    /** Whether values go toward the target, which they do in every direction but [TO_SOURCE]. */
    internal val towardTarget: Boolean get() = this != TO_SOURCE

    /** Whether values go toward the source, which they do in every direction but [TO_TARGET]. */
    internal val towardSource: Boolean get() = this != TO_TARGET
}

/** Whether a converter is called with null (M3.9). */
public enum class MappingConverterNulls {
    /** The converter also receives null, and decides what it becomes. */
    @JsonProperty(ContractValues.PASS)
    PASS,

    /** The converter is not called for null. */
    @JsonProperty(ContractValues.SKIP)
    SKIP,
}

/** Whether a converter of a collection converts the whole value or each element. */
public enum class MappingConverterScope {
    @JsonProperty(ContractValues.WHOLE)
    WHOLE,

    @JsonProperty(ContractValues.ELEMENT)
    ELEMENT,
}

/** What happens to equal values when a mapping fills a set or a map (M4.5). */
public enum class MappingDuplicatePolicy {
    /** The mapping fails. */
    @JsonProperty(ContractValues.REJECT)
    REJECT,

    /** The first of the equal values stays, and the others are left out. */
    @JsonProperty(ContractValues.KEEP_FIRST)
    KEEP_FIRST,
}

/** References to hand-written code that converts a value, one for each direction of the mapping. */
public data class MappingConverter(
    val toTarget: String? = null,
    val toSource: String? = null,
    val nulls: MappingConverterNulls? = null,
    val scope: MappingConverterScope? = null,
)

/**
 * The `source` of a mapped property, which is the corresponding path on the source side of the mapping (M2.8).
 *
 * The path is always on the source side, whatever the direction of the mapping. A property that a command carries as
 * `[identity, command]` has one path for each form (L1.7).
 */
public sealed interface MappingSourcePath {
    /** The one path that the contract writes as text. */
    public data class Path(
        @get:JsonValue
        val path: String,
    ) : MappingSourcePath

    /** The path for each form of a property that a command carries as `[identity, command]`. */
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
    val onDuplicate: MappingDuplicatePolicy? = null,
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
    val direction: MappingDirection,
    val properties: Map<String, MappingProperty> = emptyMap(),
    val ignore: List<String> = emptyList(),
    val variants: Map<String, String> = emptyMap(),
)
