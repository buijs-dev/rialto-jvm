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

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.PropertyRelation
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.core.document.shortText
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
 * Decides whether a default value fits its property (D3.1).
 *
 * A default fits when its JSON representation is a value of the type (K2), it is null only when the property is
 * nullable, and the declarative constraints admit it: the bounds, `pattern`, `multipleOf`, `uniqueItems` and the
 * members of an enum, also of an extensible one. A structured value fits property by property in the same way, and a
 * union value through the variant its discriminator names. The elements of a set must differ as JSON values (`1` and
 * `1.0` are equal), and the keys of a map must fit the key type.
 *
 * A reference (`relation: reference`) is written as the identity of its target, wherever it is declared: on the
 * property with the default, or on a property of a structured value. The entity it refers to is not looked into.
 */
internal class DomainDefaultChecks(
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
     * With [reference], a named type is referred to rather than held: the value, or each element of a collection, is
     * then the identity of its target, see [identityMisfit].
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

    /** The elements of a collection or the values of a map: their [type], whether one may be null, and [reference]. */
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
     * A map key is written in its string form (K2): an integer as its digits, and any other key as the string itself.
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
     * A reference is written as the identity of its target (D3.1). For an entity that is the value of its identity
     * property, or an object of them when there are several; for a union of entities it is the identity of any one
     * of its variants. A value object that is the identity type of an entity (D3.9) is that identity already, and fits
     * as its own type. An identity that is not resolved is reported as `RIALTO-P001` and accepts any value here.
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

    /** Returns why [value] is not a value of the union [name], judged as the variant its discriminator names. */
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
     * A projection whose sources go round in a circle has none; the format checks reject it before any default is
     * looked at.
     */
    private fun propertiesOf(name: String): Map<String, Property> = types.propertiesOf(name).orEmpty()

    /**
     * Returns why [value] is not an object of [subject] with [properties], or null when it is.
     *
     * [subject] names the type for the message, as `'Point'` or the identity of one. The object may hold no keys
     * other than [properties] and the [discriminator], each value must fit its property, and each property that is
     * neither nullable nor has a default must be present.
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
            !fits -> "${value.shortText()} is not a ${scalar.name}"
            scalar.name == TypeExpression.Scalar.FLOAT64 && !binary64(value) -> "the number is too large for a float64"
            else -> null
        }
    }

    /**
     * Whether [value] is a `decimal(p, s)`: a number, or a string holding one, with at most `p` digits of which at most
     * `s` after the point.
     *
     * A `decimal` without precision accepts any number.
     */
    private fun decimal(
        value: JsonNode,
        scalar: TypeExpression.Scalar,
    ): Boolean {
        val number = numberOf(value) ?: return false
        val precision = scalar.precision ?: return true
        val scale = scalar.scale!!
        val exact = number.withoutTrailingZeros()
        val fraction = maxOf(exact.scale(), 0)
        // Zero has no digits before the point, although its precision is 1.
        val whole = if (exact.signum() == 0) 0 else exact.precision() - exact.scale().toLong()
        return fraction <= scale && whole <= precision - scale
    }

    /**
     * Returns why [value] does not meet the declarative constraints of [property], or null when it does.
     *
     * A `decimal` written as a string is a number (K2), so the numeric bounds hold for it as well, also through a
     * wrapper.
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
     * Returns a message when the array [value] holds two equal elements of type [element], or null when it does not.
     *
     * Two elements are equal when their JSON values are, see [jsonValue], and two entities when their identities are
     * (D3.8), also as variants of a union. With [reference], each element already is the identity of its entity.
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

        /** The values an `int32` and an `int64` hold. */
        val INT32 = BigDecimal(Int.MIN_VALUE)..BigDecimal(Int.MAX_VALUE)
        val INT64 = BigDecimal(Long.MIN_VALUE)..BigDecimal(Long.MAX_VALUE)

        /**
         * The forms of RFC 3339 that values must have.
         *
         * Java alone reads more loosely: it lets the seconds be left out and a year be longer than four digits.
         */
        private const val DATE = "[0-9]{4}-[0-9]{2}-[0-9]{2}"
        private const val TIME = "[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?"
        private const val DATE_TIME = "$DATE[Tt]$TIME"
        private const val OFFSET = "([Zz]|[+-][0-9]{2}:[0-9]{2})"

        /** For each scalar except `decimal`, a test of whether a JSON value is a value of that scalar (K2). */
        @JvmField
        val SCALARS: Map<String, (JsonNode) -> Boolean> =
            mapOf(
                TypeExpression.Scalar.BOOLEAN to { it.isBoolean },
                TypeExpression.Scalar.INT32 to { integer(it, INT32) },
                TypeExpression.Scalar.INT64 to { integer(it, INT64) },
                TypeExpression.Scalar.FLOAT64 to { it.isNumber },
                TypeExpression.Scalar.STRING to { it.isString },
                TypeExpression.Scalar.UUID to { parses(it, ::uuid) },
                TypeExpression.Scalar.DATE to { parses(it, written(DATE, LocalDate::parse)) },
                TypeExpression.Scalar.TIME to { parses(it, written(TIME, LocalTime::parse)) },
                TypeExpression.Scalar.LOCAL_DATE_TIME to { parses(it, written(DATE_TIME, LocalDateTime::parse)) },
                // K2.3: an instant is in UTC with `Z`, and a zonedDateTime names its zone, as in `[Europe/Amsterdam]`.
                TypeExpression.Scalar.INSTANT to { parses(it, written("${DATE_TIME}Z", OffsetDateTime::parse)) },
                TypeExpression.Scalar.OFFSET_DATE_TIME to
                    { parses(it, written("$DATE_TIME$OFFSET", OffsetDateTime::parse)) },
                TypeExpression.Scalar.ZONED_DATE_TIME to
                    { parses(it, written("$DATE_TIME$OFFSET\\[.+]", ZonedDateTime::parse)) },
                TypeExpression.Scalar.DURATION to { parses(it, Duration::parse) },
                TypeExpression.Scalar.PERIOD to { parses(it, ::period) },
                TypeExpression.Scalar.BYTES to { parses(it, ::base64) },
                TypeExpression.Scalar.JSON to { true },
                // A binary has no JSON representation, so no default either.
                TypeExpression.Scalar.BINARY to { false },
            )

        /**
         * Whether [value] is a JSON number without a fraction that lies in [range].
         *
         * This is what JSON Schema calls an `integer`: `1.0` and `1e2` count, `1.5` does not, and neither does a string
         * that holds a number.
         */
        fun integer(
            value: JsonNode,
            range: ClosedRange<BigDecimal>,
        ): Boolean = value.canConvertToExactIntegral() && value.decimalValueOpt().map { it in range }.orElse(false)

        /** Whether [text] is a UUID in its canonical form, in either letter case; throws when it is none at all. */
        fun uuid(text: String): Boolean = UUID.fromString(text).toString() == text.lowercase()

        /** Returns [parse] for a text that matches the regular expression [form], and false for any other text. */
        fun written(
            form: String,
            parse: (String) -> Any,
        ): (String) -> Any = { text -> if (Regex(form).matches(text)) parse(text) else false }

        /** Whether [text] is a period of years, months and days, without weeks; throws when it is none at all. */
        fun period(text: String): Boolean {
            Period.parse(text)
            return !text.contains('W', ignoreCase = true)
        }

        /** Whether [text] is base64 with its padding (RFC 4648 §4); throws when it is none at all. */
        fun base64(text: String): Boolean {
            Base64.getDecoder().decode(text)
            return text.length % 4 == 0
        }

        /** Whether [value] is a string that [parse] reads without throwing and without returning false. */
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
         * Returns [node] as a value that equals another exactly when their JSON values are equal, as JSON Schema
         * compares them.
         *
         * A number counts by its value, so `1`, `1.0` and `1e0` are equal, also inside an array or an object. The
         * members of an object have no order; the elements of an array do. A string is never equal to a number.
         */
        fun jsonValue(node: JsonNode): Any =
            when {
                node.isNumber -> node.decimalValue().withoutTrailingZeros()
                node.isArray -> node.values().map(::jsonValue)
                node.isObject -> node.properties().associate { (key, item) -> key to jsonValue(item) }
                else -> node
            }

        /** Whether the number [value] is finite in binary64 (K2); the document holds it exactly, however large. */
        fun binary64(value: JsonNode): Boolean = value.decimalValue().toDouble().isFinite()

        /** Returns the number [value] holds, as a JSON number or a string; null when it holds none. */
        fun numberOf(value: JsonNode): BigDecimal? =
            when {
                value.isNumber -> value.decimalValue()
                value.isString -> value.asString().toBigDecimalOrNull()
                else -> null
            }
    }
}
