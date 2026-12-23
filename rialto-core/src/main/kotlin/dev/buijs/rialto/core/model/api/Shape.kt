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
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/** Who provides the value of a property in a shape. */
public enum class ShapeRole {
    @JsonProperty(ContractValues.CALLER)
    CALLER,

    @JsonProperty(ContractValues.APPLICATION)
    APPLICATION,

    @JsonProperty(ContractValues.STORAGE)
    STORAGE,

    @JsonProperty(ContractValues.DERIVED)
    DERIVED,

    @JsonProperty(ContractValues.ACTOR)
    ACTOR,
}

/**
 * How a command carries a property (L1.2).
 *
 * The contract writes one form, or the list `[identity, command]`.
 */
public enum class ShapeAs(
    /** The form as written in the contract and in diagnostics. */
    public val label: String,
) {
    VALUE(ContractValues.VALUE),
    IDENTITY(ContractValues.IDENTITY),
    COMMAND(ContractValues.COMMAND),

    /** The list `[identity, command]`, for a reference that a create command either links or creates (L1.7). */
    IDENTITY_OR_COMMAND("[identity, command]"),
    ;

    @JsonValue
    public fun json(): Any =
        if (this == IDENTITY_OR_COMMAND) {
            listOf(IDENTITY.label, COMMAND.label)
        } else {
            label
        }

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): ShapeAs {
            // The schema allows only the list of both forms, in either order.
            return if (node.isArray) {
                IDENTITY_OR_COMMAND
            } else {
                entries.first { it.label == node.asString() }
            }
        }
    }
}

/**
 * A property of a shape, with constraints that narrow those of the source property (D3.5).
 *
 * The constraints apply in this shape only.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public data class ShapeProperty(
    val role: ShapeRole,
    val provider: String? = null,

    /**
     * For the role `actor`, a reference to the hand-written code that turns the verified principal into the value
     * (S4.6).
     */
    val via: String? = null,

    @JsonProperty(ContractKeys.AS)
    val asForm: ShapeAs? = null,

    val shape: String? = null,
    override val minLength: Int? = null,
    override val maxLength: Int? = null,
    override val minimum: BigDecimal? = null,
    override val maximum: BigDecimal? = null,
    override val exclusiveMinimum: BigDecimal? = null,
    override val exclusiveMaximum: BigDecimal? = null,
    val multipleOf: BigDecimal? = null,
    override val minItems: Int? = null,
    override val maxItems: Int? = null,

    /**
     * Whether a `list<T>` must have no two equal elements in this shape (D3.8). Null when the shape does not declare
     * it.
     */
    val uniqueItems: Boolean? = null,

    val pattern: String? = null,
    val format: String? = null,
) : Bounded

/** The kind of command that a shape is the input of. */
public enum class ShapeCommand {
    @JsonProperty(ContractValues.CREATE)
    CREATE,

    @JsonProperty(ContractValues.UPDATE)
    UPDATE,
}

/** Whether an update changes only the properties that are sent, or replaces them all. */
public enum class ShapeUpdateStrategy {
    @JsonProperty(ContractValues.MERGE_PATCH)
    MERGE_PATCH,

    @JsonProperty(ContractValues.REPLACE)
    REPLACE,
}

/**
 * The form a type takes for one use, such as the input of a create command.
 *
 * A shape is declared under `shapes` and names its [source] type. Each of its [properties] says who provides the value
 * ([ShapeProperty.role]), and can narrow the constraints.
 *
 * This way, one entity can have a create, an update and a read form without declaring its properties again.
 */
public data class Shape(
    val source: String,
    val partial: Boolean = false,
    val command: ShapeCommand? = null,
    val strategy: ShapeUpdateStrategy? = null,

    // The JSON Schema requires the key, also when a shape has no properties.
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    val properties: Map<String, ShapeProperty> = emptyMap(),

    val description: String? = null,
)
