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

package dev.buijs.rialto.core.profiles.domain

import dev.buijs.rialto.core.document.shortText
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.PropertyRelation
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.schema.Ecma262
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.ContractTypes
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import java.math.BigDecimal
import java.util.Base64
import java.util.UUID

/**
 * Decides whether a default value fits its property (D3.1).
 *
 * **Rules.** The default must be a JSON value of the type of the property (K2). It may be null only when the property
 * is nullable. It must also meet the bounds, `pattern`, `multipleOf` and `uniqueItems` of the property.
 *
 * **Enums.** The default must be a member of the enum, even when the enum is extensible.
 *
 * **Structured values.** Each property of an object must fit in the same way. A union value is checked as the variant
 * that its discriminator names.
 *
 * **Collections.** The elements of a set must differ as JSON values, where `1` and `1.0` are equal. The keys of a map
 * must fit the key type.
 *
 * **References.** A property with `relation: reference` holds the identity of its target. This also applies to
 * properties inside a structured value. The entity that the identity refers to is not checked.
 */
internal class DomainDefaults(
    private val contract: Contract,
) {
    private val types = ContractTypes(contract)
    private val identities = DomainIdentities(contract)

    /** Returns why [value] does not fit [property], or null when it fits. */
    fun misfit(
        value: JsonNode,
        property: Property,
    ): String? {
        if (value.isNull) {
            return if (property.nullable) null else "null, but the property is not nullable"
        }

        return typeMisfit(value, property.typeExpression, isReference(property)) ?: constraintMisfit(value, property)
    }

    private fun isReference(property: Property): Boolean = property.relation == PropertyRelation.REFERENCE

    /**
     * Returns why [value] is not a value of [type], or null when it is.
     *
     * @param reference whether [value], or each element of a collection, must be the identity of its target instead of
     *   the target itself, see [identityMisfit]
     */
    private fun typeMisfit(
        value: JsonNode,
        type: TypeExpression,
        reference: Boolean = false,
    ): String? =
        when (type) {
            is TypeExpression.Scalar -> {
                scalarMisfit(value, type)
            }
            is TypeExpression.Named -> {
                if (reference) {
                    identityMisfit(value, type.name)
                } else {
                    namedMisfit(value, type.name)
                }
            }
            is TypeExpression.ListOf -> {
                listMisfit(value, Elements(type.element, type.nullableElements, reference))
            }
            is TypeExpression.SetOf -> {
                listMisfit(value, Elements(type.element, type.nullableElements, reference))
                    ?: duplicateMisfit(value, type.element, reference)
            }
            is TypeExpression.MapOf -> {
                mapMisfit(value, type, reference)
            }
        }

    /**
     * The elements of a collection or the values of a map.
     *
     * @property type the type of each element
     * @property nullable whether an element may be null
     * @property reference whether each element is the identity of its target instead of a value of [type]
     */
    private class Elements(
        val type: TypeExpression,
        val nullable: Boolean,
        val reference: Boolean,
    )

    private fun listMisfit(
        value: JsonNode,
        elements: Elements,
    ): String? {
        if (!value.isArray) {
            return "${value.shortText()} is not a list"
        }

        return value.values().firstNotNullOfOrNull { elementMisfit(it, elements) }
    }

    private fun mapMisfit(
        value: JsonNode,
        type: TypeExpression.MapOf,
        reference: Boolean,
    ): String? {
        if (!value.isObject) {
            return "${value.shortText()} is not a map"
        }

        val elements = Elements(type.value, type.nullableValues, reference)
        return value.properties().firstNotNullOfOrNull { (key, item) ->
            keyMisfit(key, type.key) ?: elementMisfit(item, elements)
        }
    }

    private fun elementMisfit(
        item: JsonNode,
        elements: Elements,
    ): String? =
        if (item.isNull) {
            "null, but the elements are not nullable".takeUnless { elements.nullable }
        } else {
            typeMisfit(item, elements.type, elements.reference)
        }

    /**
     * Returns why the map [key] does not fit the key [type], or null when it fits.
     *
     * Every map key is a string in JSON (K2). An integer key must be written as its plain digits, so `01` and `+1` do
     * not fit.
     */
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
                objectMisfit(value, "'$name'", propertiesOf(name))
            }
        }
    }

    /**
     * Returns why [value] is not a reference to the type [name], or null when it is.
     *
     * A reference is written as the identity of its target (D3.1). What that is depends on the target:
     * - For an entity it is the value of its identity property. With several identity properties it is an object of
     *   them.
     * - For a union of entities it is the identity of any of its variants.
     * - For a value object that is the identity type of an entity, it is a value of that type (D3.9).
     *
     * When an identity does not resolve, any value is accepted, because the identity is already reported as
     * `RIALTO-P001`.
     */
    private fun identityMisfit(
        value: JsonNode,
        name: String,
    ): String? {
        val identity = identities.of(name) ?: return namedMisfit(value, name)
        val subject = "the identity of '$name'"
        val misfits =
            identity.map { properties ->
                when (properties.size) {
                    0 -> null
                    1 -> misfit(value, properties.values.single())?.let { "$subject: $it" }
                    else -> objectMisfit(value, subject, properties)
                }
            }

        return if (null in misfits) null else misfits.firstOrNull()
    }

    /**
     * Returns why [value] is not a value of the union [name], or null when it is.
     *
     * The value is checked as the variant that its discriminator names.
     */
    private fun unionMisfit(
        value: JsonNode,
        name: String,
        union: TypeDecl.Union,
    ): String? {
        val variant =
            union.variantOf(value)
                ?: return "${value.shortText()} names no variant of '$name' in '${union.discriminator}'"

        return objectMisfit(value, "'$variant'", propertiesOf(variant), union.discriminator)
    }

    /**
     * Returns the properties of the type [name].
     *
     * The result is empty for a projection whose sources go round in a circle. The format checks reject such a
     * projection before any default is checked.
     */
    private fun propertiesOf(name: String): Map<String, Property> = types.propertiesOf(name).orEmpty()

    /**
     * Returns why [value] is not an object with [properties], or null when it is.
     *
     * The object may only have keys from [properties] and the [discriminator]. Each value must fit its property. A
     * property may only be missing when it is nullable or has a default.
     *
     * @param subject the description of the type in the message, such as `'Point'` or `the identity of 'Order'`
     * @param discriminator the key that names the variant of a union, or null when the object is not a variant
     */
    private fun objectMisfit(
        value: JsonNode,
        subject: String,
        properties: Map<String, Property>,
        discriminator: String? = null,
    ): String? {
        if (!value.isObject) {
            return "${value.shortText()} is not an object of $subject"
        }

        val unknown = value.properties().map { it.key }.firstOrNull { it !in properties && it != discriminator }
        if (unknown != null) {
            return "'$unknown' is not a property of $subject"
        }

        return properties.entries.firstNotNullOfOrNull { (key, property) ->
            val item = value.get(key)
            if (item == null) {
                "'$key' of $subject is missing".takeUnless { property.nullable || property.default != null }
            } else {
                misfit(item, property)?.let { "'$key' of $subject: $it" }
            }
        }
    }

    private fun scalarMisfit(
        value: JsonNode,
        scalar: TypeExpression.Scalar,
    ): String? {
        val fits =
            when (scalar.name) {
                TypeExpression.Scalar.DECIMAL -> decimal(value, scalar)
                else -> SCALARS.getValue(scalar.name)(value)
            }

        return when {
            !fits -> "${value.shortText()} is not ${withArticle(scalar.name)}"
            scalar.name == TypeExpression.Scalar.FLOAT64 && !binary64(value) -> "the number is too large for a float64"
            else -> null
        }
    }

    /** Returns [name] with its article. For example: `an instant` or `a uuid`. */
    private fun withArticle(name: String): String = if (name.first() in "aeio") "an $name" else "a $name"

    /**
     * Checks whether [value] is a `decimal(p,s)`, written as a JSON number or as a string (K2.2).
     *
     * The number is judged as if it is written with exactly `s` fraction digits. It must not lose a digit that way, and
     * must have at most `p` digits. Zeros at the end of the fraction do not count, so `1.50` is a `decimal(2,1)`.
     *
     * A `decimal` without precision accepts any number.
     */
    private fun decimal(
        value: JsonNode,
        scalar: TypeExpression.Scalar,
    ): Boolean {
        val number = numberOf(value) ?: return false
        val precision = scalar.precision ?: return true
        val scale = scalar.scale.orBug("A decimal with a precision has a scale")
        val exact = number.withoutTrailingZeros()
        val fraction = maxOf(exact.scale(), 0)
        // Zero has no digits before the point, although its precision is 1.
        val whole = if (exact.signum() == 0) 0 else exact.precision() - exact.scale().toLong()
        return fraction <= scale && whole <= precision - scale
    }

    /**
     * Returns why [value] does not meet the declarative constraints of [property], or null when it does.
     *
     * A `decimal` may be written as a string, but it is still a number (K2). The numeric bounds therefore also apply to
     * that string, even when the `decimal` is wrapped.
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
            multipleOf != null && !number.isMultipleOf(multipleOf) -> {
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
            property.uniqueItems -> duplicateMisfit(value, property.typeExpression.single, isReference(property))
            else -> null
        }
    }

    /**
     * Returns a message when the array [value] holds two equal elements, or null when all elements differ.
     *
     * Two elements are equal when their JSON values are equal, see [jsonValue]. Two entities are equal when their
     * identities are equal, also when they are variants of a union (D3.8).
     *
     * @param element the type of each element
     * @param reference whether each element is already the identity of its entity
     */
    private fun duplicateMisfit(
        value: JsonNode,
        element: TypeExpression,
        reference: Boolean,
    ): String? {
        val keys =
            value.values().map { item ->
                val identity = if (reference) null else identities.valuesOf(item, element)
                identity?.map(::jsonValue) ?: jsonValue(item)
            }

        return "it has two equal items".takeIf { keys.distinct().size < keys.size }
    }

    private companion object {
        val NODES: JsonNodeFactory = JsonNodeFactory.instance

        /** The ranges of an `int32` and an `int64`. */
        val INT32 = BigDecimal(Int.MIN_VALUE)..BigDecimal(Int.MAX_VALUE)
        val INT64 = BigDecimal(Long.MIN_VALUE)..BigDecimal(Long.MAX_VALUE)

        /**
         * For each scalar except `decimal`, a function that checks whether a JSON value is a value of that scalar (K2).
         */
        @JvmField
        val SCALARS: Map<String, (JsonNode) -> Boolean> =
            mapOf<String, (JsonNode) -> Boolean>(
                TypeExpression.Scalar.BOOLEAN to { it.isBoolean },
                TypeExpression.Scalar.INT32 to { integer(it, INT32) },
                TypeExpression.Scalar.INT64 to { integer(it, INT64) },
                TypeExpression.Scalar.FLOAT64 to { it.isNumber },
                TypeExpression.Scalar.STRING to { it.isString },
                TypeExpression.Scalar.UUID to { parses(it, ::uuid) },
                TypeExpression.Scalar.BYTES to { parses(it, ::base64) },
                TypeExpression.Scalar.JSON to { true },
                // A binary has no JSON representation, so no default either.
                TypeExpression.Scalar.BINARY to { false },
            ) + DomainDateTimes.READERS.mapValues { (_, reads) -> dateTime(reads) }

        /**
         * Returns a function that checks whether a JSON value is a string that [reads] accepts as a date or time.
         *
         * A default may have any form that generated code reads (K2.13). Its value must be one that every platform
         * holds (K2.14), and the zone of a `zonedDateTime` must fit its offset (K2.15).
         */
        fun dateTime(reads: (String) -> Boolean): (JsonNode) -> Boolean = { it.isString && reads(it.asString()) }

        /**
         * Checks whether [value] is a JSON number without a fraction that lies in [range].
         *
         * This follows the `integer` type of JSON Schema. For example: `1.0` and `1e2` are integers, but `1.5` and the
         * string `"1"` are not.
         */
        fun integer(
            value: JsonNode,
            range: ClosedRange<BigDecimal>,
        ): Boolean = value.canConvertToExactIntegral() && value.decimalValue() in range

        /**
         * Checks whether [text] is a UUID in its canonical form, in upper or lower case.
         *
         * @throws IllegalArgumentException when [text] cannot be read as a UUID at all
         */
        fun uuid(text: String): Boolean = UUID.fromString(text).toString() == text.lowercase()

        /**
         * Checks whether [text] is base64 with its padding (RFC 4648 §4).
         *
         * @throws IllegalArgumentException when [text] cannot be read as base64 at all
         */
        fun base64(text: String): Boolean {
            Base64.getDecoder().decode(text)
            return text.length % 4 == 0
        }

        /**
         * Checks whether [value] is a string that [parse] accepts.
         *
         * A text is rejected when [parse] returns false or fails with a runtime exception.
         */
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

        /**
         * Returns [node] as a value that can be compared the way JSON Schema compares values.
         *
         * Two results are equal exactly when their JSON values are equal:
         * - Numbers are compared by value, so `1`, `1.0` and `1e0` are equal, also inside an array or an object.
         * - The order of the members of an object does not matter, but the order of the elements of an array does.
         * - A string is never equal to a number.
         */
        fun jsonValue(node: JsonNode): Any =
            when {
                node.isNumber -> node.decimalValue().withoutTrailingZeros()
                node.isArray -> node.values().map(::jsonValue)
                node.isObject -> node.properties().associate { (key, item) -> key to jsonValue(item) }
                else -> node
            }

        /**
         * Checks whether the number [value] is small enough for a `float64` (K2).
         *
         * The document holds every number exactly, so it can hold numbers that are too large for binary64.
         */
        fun binary64(value: JsonNode): Boolean = value.decimalValue().toDouble().isFinite()

        /** Returns the number in [value], written as a JSON number or as a string, or null when there is none. */
        fun numberOf(value: JsonNode): BigDecimal? =
            when {
                value.isNumber -> value.decimalValue()
                value.isString -> value.asString().toBigDecimalOrNull()
                else -> null
            }
    }
}
