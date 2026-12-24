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
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.treeToValue

/** The state property of an entity and its allowed transitions (L5). */
public data class Transitions(
    val property: String,
    val rules: Map<String, TransitionRule>,
)

/** One allowed change of state, from any state in [from] to the state [to] (L5). */
public data class TransitionRule(
    val from: List<String>,
    val to: String,

    /**
     * Per property, the value that the transition writes together with the new state [to] (L5.7).
     *
     * The value is `now`, `actor`, or `null` to clear the property. Entries with `null` are written too, although the
     * YAML mapper normally leaves out empty values.
     */
    @get:JsonInclude(value = JsonInclude.Include.NON_EMPTY, content = JsonInclude.Include.ALWAYS)
    val sets: Map<String, String?> = emptyMap(),

    /** Events published when this rule commits, whichever operation performs it (L5.10). */
    val emits: List<String> = emptyList(),
)

/**
 * The `transition` that an operation performs (L5).
 *
 * The contract writes one [rule] as `<Type>.<rule>`, or a choice of rule as `{select, rules}` (L5.6). For a choice, the
 * JSON Pointer [select] points to a value in the request body. That value picks the rule from [rules].
 */
public data class TransitionRef(
    val rule: String? = null,
    val select: String? = null,
    val rules: Map<String, String> = emptyMap(),
) {
    /** Every `<Type>.<rule>` the operation can perform. */
    @get:JsonIgnore
    val performed: List<String>
        get() = listOfNotNull(rule) + rules.values.distinct()

    /** The entity of the first rule in [performed], or null when the operation performs no rule. */
    @get:JsonIgnore
    val entity: String?
        get() = performed.firstOrNull()?.substringBefore('.')

    @JsonValue
    public fun json(): Any = rule ?: mapOf(ContractKeys.SELECT to select, ContractKeys.RULES to rules)

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): TransitionRef =
            if (node.isString) {
                TransitionRef(rule = node.asString())
            } else {
                TransitionRef(
                    select = node.path(ContractKeys.SELECT).takeIf { it.isString }?.asString(),
                    rules =
                        node
                            .path(ContractKeys.RULES)
                            .properties()
                            .associate { (value, rule) -> value to rule.asString() },
                )
            }
    }
}

/**
 * A named type of the domain model, declared under `types`.
 *
 * The `kind` of the type determines the subclass. Every other section refers to these types by name. For example,
 * operations take and return them, storage maps them onto tables, and views show them.
 */
public sealed class TypeDecl {
    /**
     * A concept with an [identity] that lives over time, such as an order.
     *
     * The state of an entity can follow [transitions].
     */
    public data class Entity(
        val identity: List<String>,
        val aggregateRoot: Boolean = false,
        val transitions: Transitions? = null,
        val invariant: String? = null,

        // The JSON Schema requires the key, also when an entity has no properties.
        @get:JsonInclude(JsonInclude.Include.ALWAYS)
        val properties: Map<String, Property> = emptyMap(),

        val description: String? = null,
    ) : TypeDecl()

    /**
     * A value without identity, such as an address.
     *
     * Two values are equal when their content is equal. With [wraps], the value is a scalar with a type name of its
     * own.
     */
    public data class Value(
        val wraps: String? = null,
        val invariant: String? = null,
        val properties: Map<String, Property> = emptyMap(),
        val description: String? = null,
    ) : TypeDecl()

    /**
     * A fixed set of [members].
     *
     * An [extensible] enum also accepts members that it does not know yet.
     */
    public data class Enum(
        val members: List<String>,
        val extensible: Boolean = false,
        val description: String? = null,
    ) : TypeDecl()

    /**
     * One of several types, told apart by the value of [discriminator].
     *
     * [variants] holds the type that belongs to each value.
     */
    public data class Union(
        val discriminator: String,
        val variants: Map<String, String>,
        val description: String? = null,
    ) : TypeDecl()

    /**
     * A read-only selection of properties of the type [source], such as a summary row of an order.
     *
     * The properties can also come from nested types.
     *
     * @property paths per property of the projection, the path of its source property, such as
     *   `{id: id, city: destination.city}`. The list form `[id, state]` names each property after its source.
     * @property listed whether the contract writes the properties as a list. The default is true when every property is
     *   named after its source.
     */
    public data class Projection(
        val source: String,

        @get:JsonIgnore
        val paths: Map<String, String>,

        val description: String? = null,

        @get:JsonIgnore
        val listed: Boolean = paths.all { (name, path) -> name == path },
    ) : TypeDecl() {
        /** The properties as the contract writes them, which is a list or a map. */
        @get:JsonProperty(ContractKeys.PROPERTIES)
        val properties: Any
            get() = if (listed) paths.keys.toList() else paths

        public companion object {
            internal fun of(node: JsonNode): Projection {
                val properties = node.path(ContractKeys.PROPERTIES)
                val paths =
                    if (properties.isArray) {
                        properties.associate { it.asString() to it.asString() }
                    } else {
                        properties.properties().associate { (name, path) ->
                            name to path.asString()
                        }
                    }

                return Projection(
                    source = node.path(ContractKeys.SOURCE).asString(),
                    paths = paths,
                    description = node.path(ContractKeys.DESCRIPTION).takeIf { it.isString }?.asString(),
                    listed = properties.isArray,
                )
            }
        }
    }

    public companion object {
        /**
         * Reads a type from its node, where the `kind` chooses the subclass.
         *
         * The other keys are the fields of that subclass.
         *
         * @throws IllegalArgumentException when the `kind` is unknown
         * @throws tools.jackson.core.JacksonException when the other keys do not fit the subclass
         */
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: ObjectNode): TypeDecl {
            val fields = node.deepCopy()
            fields.remove(ContractKeys.KIND)
            val kind = node.path(ContractKeys.KIND).asString()
            if (kind == ContractValues.ENTITY) {
                return ContractMapper.json.treeToValue<Entity>(fields)
            }

            if (kind == ContractValues.VALUE) {
                return ContractMapper.json.treeToValue<Value>(fields)
            }

            if (kind == ContractValues.ENUM) {
                return ContractMapper.json.treeToValue<Enum>(fields)
            }

            if (kind == ContractValues.UNION) {
                return ContractMapper.json.treeToValue<Union>(fields)
            }

            if (kind == ContractValues.PROJECTION) {
                return Projection.of(fields)
            }

            throw IllegalArgumentException("Unknown kind '$kind'")
        }
    }

    /** The `kind` of this type in the contract. */
    @get:JsonProperty(ContractKeys.KIND)
    public val kind: String
        get() =
            when (this) {
                is Entity -> ContractValues.ENTITY
                is Value -> ContractValues.VALUE
                is Enum -> ContractValues.ENUM
                is Union -> ContractValues.UNION
                is Projection -> ContractValues.PROJECTION
            }

    /**
     * The properties that this type declares itself.
     *
     * Only an entity or a value object declares properties, so the result is empty for the other kinds. A projection
     * names properties of its source, and a union only has those of its variants.
     */
    @get:JsonIgnore
    public val declared: Map<String, Property>
        get() =
            when (this) {
                is Entity -> properties
                is Value -> properties
                else -> emptyMap()
            }
}
