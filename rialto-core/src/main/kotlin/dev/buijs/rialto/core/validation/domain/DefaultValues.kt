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

package dev.buijs.rialto.core.validation.domain

import dev.buijs.rialto.core.document.shortText
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.Relation
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.schema.Ecma262
import dev.buijs.rialto.core.validation.ContractTypes
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.Period
import java.time.ZonedDateTime
import java.util.Base64
import java.util.UUID

/**
 * Whether a default value fits its property (D3.1): its JSON representation is one of the type (K2), null only when
 * the property is nullable, and the declarative constraints admit it: the bounds, `pattern`, `multipleOf`,
 * `uniqueItems` and the members of an enum, also of an extensible one.
 *
 * A structured value fits property by property, the same way; a union through the variant its discriminator names.
 * The elements of a set differ, and the keys of a map fit the key type. A reference to an entity is not looked into.
 */
internal class DefaultValues(
    private val contract: Contract,
) {
    private val types = ContractTypes(contract)

    /** Why [value] does not fit [property], or null when it fits. */
    fun misfit(
        value: JsonNode,
        property: Property,
    ): String? {
        if (value.isNull) {
            return if (property.nullable) null else "null, but the property is not nullable"
        }

        return typeMisfit(value, property.typeExpression) ?: constraintMisfit(value, property)
    }

    private fun typeMisfit(
        value: JsonNode,
        type: TypeExpression,
    ): String? =
        when (type) {
            is TypeExpression.Scalar -> {
                scalarMisfit(value, type)
            }
            is TypeExpression.Named -> {
                namedMisfit(value, type.name)
            }
            is TypeExpression.ListOf -> {
                listMisfit(value, type.element, type.nullableElements)
            }
            is TypeExpression.SetOf -> {
                listMisfit(value, type.element, type.nullableElements) ?: duplicateMisfit(value, type.element)
            }
            is TypeExpression.MapOf -> {
                mapMisfit(value, type)
            }
        }

    private fun listMisfit(
        value: JsonNode,
        element: TypeExpression,
        nullable: Boolean,
    ): String? {
        if (!value.isArray) {
            return "${value.shortText()} is not a list"
        }

        return value.values().firstNotNullOfOrNull { elementMisfit(it, element, nullable) }
    }

    private fun mapMisfit(
        value: JsonNode,
        type: TypeExpression.MapOf,
    ): String? {
        if (!value.isObject) {
            return "${value.shortText()} is not a map"
        }

        return value.properties().firstNotNullOfOrNull { (key, item) ->
            keyMisfit(key, type.key) ?: elementMisfit(item, type.value, type.nullableValues)
        }
    }

    private fun elementMisfit(
        item: JsonNode,
        type: TypeExpression,
        nullable: Boolean,
    ): String? =
        if (item.isNull) {
            "null, but the elements are not nullable".takeUnless { nullable }
        } else {
            typeMisfit(item, type)
        }

    /** A map key is written as its string form (K2): an integer as its digits, any other key as the string itself. */
    private fun keyMisfit(
        key: String,
        type: TypeExpression,
    ): String? {
        val fits =
            when ((type as? TypeExpression.Scalar)?.name) {
                TypeExpression.Scalar.INT32 -> key.toIntOrNull()?.toString() == key
                TypeExpression.Scalar.INT64 -> key.toLongOrNull()?.toString() == key
                else -> typeMisfit(NODES.stringNode(key), type) == null
            }

        return "the key '$key' does not fit the key type".takeUnless { fits }
    }

    private fun namedMisfit(
        value: JsonNode,
        name: String,
    ): String? {
        // A value object that wraps a scalar is written as that scalar.
        val wrapped = types.scalarOf(TypeExpression.Named(name))
        if (wrapped != null) {
            return scalarMisfit(value, wrapped)
        }

        return when (val type = contract.types.getValue(name)) {
            is TypeDecl.Enum -> {
                "${value.shortText()} is not a member of '$name'".takeUnless {
                    value.isString && value.asString() in type.members
                }
            }
            is TypeDecl.Union -> {
                unionMisfit(value, name, type)
            }
            else -> {
                objectMisfit(value, name, propertiesOf(name))
            }
        }
    }

    /** A union value is one of its variant, which its discriminator names. */
    private fun unionMisfit(
        value: JsonNode,
        name: String,
        union: TypeDecl.Union,
    ): String? {
        val tag = value.get(union.discriminator)?.takeIf { it.isString }?.asString()
        val variant =
            union.variants[tag]
                ?: return "${value.shortText()} names no variant of '$name' in '${union.discriminator}'"

        return objectMisfit(value, variant, propertiesOf(variant), union.discriminator)
    }

    /**
     * The properties of the type [name]; none for a projection whose sources go round in a circle, which the format
     * checks reject before any default is looked at.
     */
    private fun propertiesOf(name: String): Map<String, Property> = types.propertiesOf(name).orEmpty()

    /**
     * An object of the type [name] with [properties]: no other keys than those and the [discriminator], each value
     * fits its property, and a property that is neither nullable nor has a default is there.
     */
    private fun objectMisfit(
        value: JsonNode,
        name: String,
        properties: Map<String, Property>,
        discriminator: String? = null,
    ): String? {
        if (!value.isObject) {
            return "${value.shortText()} is not an object of '$name'"
        }

        val unknown = value.properties().map { it.key }.firstOrNull { it !in properties && it != discriminator }
        if (unknown != null) {
            return "'$unknown' is not a property of '$name'"
        }

        return properties.entries.firstNotNullOfOrNull { (key, property) ->
            val item = value.get(key)
            when {
                item == null -> {
                    "'$key' of '$name' is missing".takeUnless { property.nullable || property.default != null }
                }
                // A reference is written as the identity of its target, which is not looked into here.
                property.relation == Relation.REFERENCE -> {
                    null
                }
                else -> {
                    misfit(item, property)?.let { "'$key' of '$name': $it" }
                }
            }
        }
    }

    private fun scalarMisfit(
        value: JsonNode,
        scalar: TypeExpression.Scalar,
    ): String? {
        // The document reads a number beyond binary64, such as 1e1000, as infinite: it has no value of any scalar.
        if (value.isNumber && !value.asDouble().isFinite()) {
            return "the number is too large for a ${scalar.name}"
        }

        val fits =
            when (scalar.name) {
                TypeExpression.Scalar.DECIMAL -> decimal(value, scalar)
                else -> SCALARS.getValue(scalar.name)(value)
            }

        return "${value.shortText()} is not a ${scalar.name}".takeUnless { fits }
    }

    /** A number, or a string of one, with at most `p` digits of which `s` after the point. */
    private fun decimal(
        value: JsonNode,
        scalar: TypeExpression.Scalar,
    ): Boolean {
        val number = numberOf(value) ?: return false
        val precision = scalar.precision ?: return true
        val scale = scalar.scale!!
        val exact = number.stripTrailingZeros()
        val fraction = maxOf(exact.scale(), 0)
        // Zero has no digits before the point, although its precision is 1.
        val whole = if (exact.signum() == 0) 0 else exact.precision() - exact.scale()
        return fraction <= scale && whole <= precision - scale
    }

    /**
     * Whether [value] meets the constraints of [property]. A `decimal` written as a string is a number (K2), so its
     * numeric bounds hold for it as well, also through a wrapper.
     */
    private fun constraintMisfit(
        value: JsonNode,
        property: Property,
    ): String? =
        when {
            value.isNumber -> {
                numberMisfit(value.decimalValue(), property)
            }
            value.isString && types.scalarOf(property.typeExpression)?.name == TypeExpression.Scalar.DECIMAL -> {
                numberMisfit(value.asString().toBigDecimal(), property)
            }
            value.isString -> {
                textMisfit(value.asString(), property)
            }
            value.isArray -> {
                itemsMisfit(value, property)
            }
            else -> {
                null
            }
        }

    private fun textMisfit(
        text: String,
        property: Property,
    ): String? {
        val length = text.codePointCount(0, text.length)
        return when {
            property.minLength != null && length < property.minLength -> "'$text' is shorter than minLength"
            property.maxLength != null && length > property.maxLength -> "'$text' is longer than maxLength"
            // The JSON Schema accepted the pattern as ECMA-262 (K2.6), so it reads here.
            property.pattern != null && !Ecma262.matches(property.pattern, text) -> "'$text' does not match the pattern"
            else -> null
        }
    }

    private fun numberMisfit(
        number: BigDecimal,
        property: Property,
    ): String? {
        fun below(bound: BigDecimal?) = bound != null && number < bound

        fun above(bound: BigDecimal?) = bound != null && number > bound

        fun atOrBelow(bound: BigDecimal?) = bound != null && number <= bound

        fun atOrAbove(bound: BigDecimal?) = bound != null && number >= bound

        val multipleOf = property.multipleOf
        return when {
            below(property.minimum) -> {
                "$number is below the minimum"
            }
            above(property.maximum) -> {
                "$number is above the maximum"
            }
            atOrBelow(property.exclusiveMinimum) -> {
                "$number is not above the exclusiveMinimum"
            }
            atOrAbove(property.exclusiveMaximum) -> {
                "$number is not below the exclusiveMaximum"
            }
            multipleOf != null && number.remainder(multipleOf).signum() != 0 -> {
                "$number is not a multiple of $multipleOf"
            }
            else -> {
                null
            }
        }
    }

    private fun itemsMisfit(
        value: JsonNode,
        property: Property,
    ): String? {
        val size = value.size()
        return when {
            property.minItems != null && size < property.minItems -> "it has fewer items than minItems"
            property.maxItems != null && size > property.maxItems -> "it has more items than maxItems"
            property.uniqueItems -> duplicateMisfit(value, property.typeExpression.single)
            else -> null
        }
    }

    /**
     * Two elements are equal when their JSON representations are, and two entities when their identities are (D3.8).
     */
    private fun duplicateMisfit(
        value: JsonNode,
        element: TypeExpression,
    ): String? {
        val entity = (element as? TypeExpression.Named)?.let { contract.types[it.name] } as? TypeDecl.Entity
        val keys = value.values().map { item -> entity?.identity?.map { item.get(it) } ?: item }
        return "it has two equal items".takeIf { keys.distinct().size < keys.size }
    }

    private companion object {
        val NODES: JsonNodeFactory = JsonNodeFactory.instance

        /** Whether a JSON value is a value of each scalar but `decimal` (K2). */
        @JvmField
        val SCALARS: Map<String, (JsonNode) -> Boolean> =
            mapOf(
                TypeExpression.Scalar.BOOLEAN to { it.isBoolean },
                TypeExpression.Scalar.INT32 to { it.isIntegralNumber && it.canConvertToInt() },
                TypeExpression.Scalar.INT64 to { it.isIntegralNumber && it.canConvertToLong() },
                TypeExpression.Scalar.FLOAT64 to { it.isNumber },
                TypeExpression.Scalar.STRING to { it.isString },
                TypeExpression.Scalar.UUID to { parses(it, ::uuid) },
                TypeExpression.Scalar.DATE to { parses(it, LocalDate::parse) },
                TypeExpression.Scalar.TIME to { parses(it, LocalTime::parse) },
                TypeExpression.Scalar.LOCAL_DATE_TIME to { parses(it, LocalDateTime::parse) },
                TypeExpression.Scalar.INSTANT to { parses(it, ::utcInstant) },
                TypeExpression.Scalar.OFFSET_DATE_TIME to { parses(it, OffsetDateTime::parse) },
                TypeExpression.Scalar.ZONED_DATE_TIME to { parses(it, ::zoned) },
                TypeExpression.Scalar.DURATION to { parses(it, Duration::parse) },
                TypeExpression.Scalar.PERIOD to { parses(it, Period::parse) },
                TypeExpression.Scalar.BYTES to { parses(it, Base64.getDecoder()::decode) },
                TypeExpression.Scalar.JSON to { true },
                // A binary has no JSON representation, so no default either.
                TypeExpression.Scalar.BINARY to { false },
            )

        /** Whether [text] is a UUID, in any case; throws when it is none at all. */
        fun uuid(text: String): Boolean = UUID.fromString(text).toString() == text.lowercase()

        /** Whether [text] is an instant written in UTC with `Z` (K2.3); throws when it is no date-time at all. */
        fun utcInstant(text: String): Boolean {
            OffsetDateTime.parse(text)
            return text.endsWith('Z')
        }

        /**
         * Whether [text] is a date-time that names its zone, as in `…+01:00[Europe/Amsterdam]` (K2.3); throws when
         * it is no date-time at all.
         */
        fun zoned(text: String): Boolean {
            ZonedDateTime.parse(text)
            return text.endsWith(']')
        }

        /** Whether [value] is a string that [parse] reads; a value it rejects or returns false for does not. */
        fun parses(
            value: JsonNode,
            parse: (String) -> Any,
        ): Boolean =
            value.isString &&
                try {
                    parse(value.asString()) != false
                } catch (_: RuntimeException) {
                    false
                }

        /** The number [value] holds, as a JSON number or a string. */
        fun numberOf(value: JsonNode): BigDecimal? =
            when {
                value.isNumber -> value.decimalValue()
                value.isString -> value.asString().toBigDecimalOrNull()
                else -> null
            }
    }
}
