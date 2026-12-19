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
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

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

/** How a command carries a property (L1.2): one form, or the list `[identity, command]`. */
public enum class ShapeAs(
    /** The form as written in the contract and in diagnostics. */
    public val label: String,
) {
    VALUE(ContractValues.VALUE),
    IDENTITY(ContractValues.IDENTITY),
    COMMAND(ContractValues.COMMAND),

    /** `[identity, command]`: a reference a create command links or creates (L1.7). */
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

/** A property of a shape; its constraints narrow those of the source property, in this shape only (D3.5). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public data class ShapeProperty(
    val role: ShapeRole,
    val provider: String? = null,

    /** For role actor: the authored seam that derives the value from the verified principal (S4.6). */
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

    /** For a `list<T>`: no two equal elements in this shape (D3.8); null unless true. */
    val uniqueItems: Boolean? = null,

    val pattern: String? = null,
    val format: String? = null,
) : Bounded

public enum class ShapeCommand {
    @JsonProperty(ContractValues.CREATE)
    CREATE,

    @JsonProperty(ContractValues.UPDATE)
    UPDATE,
}

public enum class ShapeUpdateStrategy {
    @JsonProperty(ContractValues.MERGE_PATCH)
    MERGE_PATCH,

    @JsonProperty(ContractValues.REPLACE)
    REPLACE,
}

/**
 * A shape under `shapes`: the form a type takes for one use, such as the input of a create command.
 *
 * It names its [source] type and, per property, its [ShapeProperty.role] (who provides the value) and narrower
 * constraints. This way one entity can have a 'create', an 'update' and a 'read' form without declaring its
 * properties again.
 */
public data class Shape(
    val source: String,
    val partial: Boolean = false,
    val command: ShapeCommand? = null,
    val strategy: ShapeUpdateStrategy? = null,
    val properties: Map<String, ShapeProperty> = emptyMap(),
    val description: String? = null,
)
