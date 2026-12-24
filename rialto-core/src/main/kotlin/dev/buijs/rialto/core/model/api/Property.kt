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

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/**
 * The `relation` of a property to the type it points at (D3.9).
 *
 * @property label the value as written in the contract
 */
public enum class PropertyRelation(
    public val label: String,
) {
    @JsonProperty(ContractValues.OWNED)
    OWNED(ContractValues.OWNED),

    @JsonProperty(ContractValues.REFERENCE)
    REFERENCE(ContractValues.REFERENCE),
}

/** The moment at which a missing value gets its default. */
public enum class PropertyDefaultPhase {
    @JsonProperty(ContractValues.DECODE)
    DECODE,

    @JsonProperty(ContractValues.BUSINESS)
    BUSINESS,

    @JsonProperty(ContractValues.STORAGE)
    STORAGE,
}

/** The value that a property gets when none is given. */
public data class PropertyDefault(
    /** The default value. A JSON `null` is a null node, and an empty list, object or string is written too. */
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    val value: JsonNode,

    val phase: PropertyDefaultPhase,
)

/**
 * The lower and upper bounds that a [Property] or a [ShapeProperty] can declare.
 *
 * A bound that is not declared is null.
 */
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
 * The constraints hold everywhere the property is used, so on the wire, in storage and in a form. A [Shape] can narrow
 * them for one use, but never widen them.
 *
 * [type] is the type expression as written, and [typeExpression] is its parsed form.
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

    /** Whether a `list<T>` must have no two equal elements (D3.8). Only written when true. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val uniqueItems: Boolean = false,

    val pattern: String? = null,
    val format: String? = null,
    /** For a `binary`, the largest size in bytes. [mediaTypes] lists the media types it can have (K2.11). */
    val maxSize: Long? = null,
    val mediaTypes: List<String> = emptyList(),
    val relation: PropertyRelation? = null,
    val default: PropertyDefault? = null,

    /** Whether the value is set at creation and never changes afterwards (L1.6). Only written when true. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val immutable: Boolean = false,

    /**
     * The enum values that require this property to have a value (D3.6).
     *
     * The key is an enum property of the same type, and the value lists members of that enum. For example: with
     * `{winCondition: [score]}`, this property must not be null while `winCondition` is `score`.
     */
    val requiredWhen: Map<String, List<String>> = emptyMap(),

    /**
     * The enum values that require this property to be null (D3.6).
     *
     * The key is an enum property of the same type, and the value lists members of that enum.
     */
    val absentWhen: Map<String, List<String>> = emptyMap(),

    /** The name of another property of the same type, whose value is the minimum for this property (D3.7). */
    val minimumOf: String? = null,

    /** The name of another property of the same type, whose value is the maximum for this property (D3.7). */
    val maximumOf: String? = null,

    val description: String? = null,
) : Bounded {
    /**
     * The parsed form of [type], which is always available once the contract has passed validation.
     *
     * @throws IllegalArgumentException when [type] is not a valid type expression
     */
    @get:JsonIgnore
    val typeExpression: TypeExpression
        get() = requireNotNull(TypeExpression.parse(type)) { "Invalid type '$type'" }
}
