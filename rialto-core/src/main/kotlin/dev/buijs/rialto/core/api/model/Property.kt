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

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/** The `relation` of a property to the type it points at (D3.9); [label] is the value as written in the contract. */
public enum class PropertyRelation(
    public val label: String,
) {
    @JsonProperty(ContractValues.OWNED)
    OWNED(ContractValues.OWNED),

    @JsonProperty(ContractValues.REFERENCE)
    REFERENCE(ContractValues.REFERENCE),
}

public enum class PropertyDefaultPhase {
    @JsonProperty(ContractValues.DECODE)
    DECODE,

    @JsonProperty(ContractValues.BUSINESS)
    BUSINESS,

    @JsonProperty(ContractValues.STORAGE)
    STORAGE,
}

public data class PropertyDefault(
    /** The value; a JSON `null` is a null node. */
    val value: JsonNode,
    val phase: PropertyDefaultPhase,
)

/** The lower and upper bounds a [Property] or a [ShapeProperty] can declare; null where it declares none. */
public interface Bounded {
    public val minLength: Int?
    public val maxLength: Int?
    public val minimum: BigDecimal?
    public val maximum: BigDecimal?
    public val exclusiveMinimum: BigDecimal?
    public val exclusiveMaximum: BigDecimal?
    public val minItems: Int?
    public val maxItems: Int?
}

/**
 * A property of an entity or a value object, with its [type] and constraints.
 *
 * The constraints hold for every representation of the property: on the wire, in storage and in a form. A [Shape]
 * can narrow them for one use, never widen them. [type] is the type expression as written; [typeExpression] is its
 * parsed form.
 */
public data class Property(
    val type: String,
    val nullable: Boolean = false,
    override val minLength: Int? = null,
    override val maxLength: Int? = null,
    override val minimum: BigDecimal? = null,
    override val maximum: BigDecimal? = null,
    override val exclusiveMinimum: BigDecimal? = null,
    override val exclusiveMaximum: BigDecimal? = null,
    val multipleOf: BigDecimal? = null,
    override val minItems: Int? = null,
    override val maxItems: Int? = null,

    /** For a `list<T>`: no two equal elements (D3.8); written only when true. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val uniqueItems: Boolean = false,

    val pattern: String? = null,
    val format: String? = null,
    /** For a binary: the largest size in bytes; [mediaTypes] lists the media types it may have (K2.11). */
    val maxSize: Long? = null,
    val mediaTypes: List<String> = emptyList(),
    val relation: PropertyRelation? = null,
    val default: PropertyDefault? = null,

    /** Set at creation and never changed afterwards (L1.6); written only when true. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val immutable: Boolean = false,

    /** Per enum property of the same type, the members for which this property must not be null (D3.6). */
    val requiredWhen: Map<String, List<String>> = emptyMap(),

    /** Per enum property of the same type, the members for which this property must be null (D3.6). */
    val absentWhen: Map<String, List<String>> = emptyMap(),

    /** The name of another property of the same type that this one must be at least (D3.7). */
    val minimumOf: String? = null,

    /** The name of another property of the same type that this one must be at most (D3.7). */
    val maximumOf: String? = null,

    val description: String? = null,
) : Bounded {
    /** The parsed [type]; only safe to read once the contract passed validation, it throws on an invalid type. */
    @get:JsonIgnore
    val typeExpression: TypeExpression
        get() = requireNotNull(TypeExpression.parse(type)) { "Invalid type '$type'" }
}
