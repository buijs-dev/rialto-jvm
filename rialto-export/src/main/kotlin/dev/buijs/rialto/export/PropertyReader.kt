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

package dev.buijs.rialto.export

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.PropertyDefault
import dev.buijs.rialto.core.api.model.PropertyDefaultPhase
import dev.buijs.rialto.core.api.model.PropertyRelation
import dev.buijs.rialto.core.api.model.ShapeProperty
import dev.buijs.rialto.core.api.model.ShapeRole
import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.export.annotations.AnnotationArguments
import dev.buijs.rialto.export.annotations.AnnotationNames
import dev.buijs.rialto.export.annotations.RialtoAnnotation
import dev.buijs.rialto.export.constants.SourceConstants
import dev.buijs.rialto.export.jvmsource.Argument
import dev.buijs.rialto.export.jvmsource.Parameter
import dev.buijs.rialto.export.jvmsource.TypeRef
import dev.buijs.rialto.export.names.JvmTypeMeaning
import dev.buijs.rialto.export.names.JvmTypes
import dev.buijs.rialto.export.names.SourceScope
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal

/** The constraints that a property and a shape property share, read from the annotations of one parameter (D3.5). */
internal data class Constraints(
    val minLength: Int?,
    val maxLength: Int?,
    val minimum: BigDecimal?,
    val maximum: BigDecimal?,
    val exclusiveMinimum: BigDecimal?,
    val exclusiveMaximum: BigDecimal?,
    val multipleOf: BigDecimal?,
    val minItems: Int?,
    val maxItems: Int?,
    val uniqueItems: Boolean,
    val pattern: String?,
    val format: String?,
)

/**
 * Reads the constructor parameters or record components of an exported class as properties.
 *
 * The contract type comes from the Kotlin or Java type. Everything else comes from the annotations of Rialto.
 *
 * A mistake in an argument is reported as `RIALTO-E003`. A type without a contract type is reported as `RIALTO-E001`.
 * Both findings point at the line of the property.
 *
 * @param meet returns what a type written in a scope stands for, and exports the type when it is an enum class
 */
internal class PropertyReader(
    private val constants: SourceConstants,
    private val diagnostics: ExportDiagnostics,
    private val meet: (TypeRef, SourceScope) -> JvmTypeMeaning,
) {
    /** Reads [param] of the class [owner], with its [annotations], as a property of a type. */
    fun property(
        owner: ExportClass,
        param: Parameter,
        annotations: Map<String, RialtoAnnotation>,
    ): Property {
        val at = Site(owner, param, annotations)
        val constraints = constraints(at)
        return Property(
            type = type(at) ?: PLACEHOLDER,
            nullable = param.type.nullable,
            minLength = constraints.minLength,
            maxLength = constraints.maxLength,
            minimum = constraints.minimum,
            maximum = constraints.maximum,
            exclusiveMinimum = constraints.exclusiveMinimum,
            exclusiveMaximum = constraints.exclusiveMaximum,
            multipleOf = constraints.multipleOf,
            minItems = constraints.minItems,
            maxItems = constraints.maxItems,
            uniqueItems = constraints.uniqueItems,
            pattern = constraints.pattern,
            format = constraints.format,
            relation = relation(at),
            default = at.annotation(AnnotationNames.DEFAULT)?.let { default(at, it) },
            requiredWhen = condition(at, AnnotationNames.REQUIRED_WHEN),
            absentWhen = condition(at, AnnotationNames.ABSENT_WHEN),
            minimumOf = at.annotation(AnnotationNames.MINIMUM_OF)?.let { at.arguments.text(it, AnnotationNames.VALUE) },
            maximumOf = at.annotation(AnnotationNames.MAXIMUM_OF)?.let { at.arguments.text(it, AnnotationNames.VALUE) },
        )
    }

    /**
     * Returns the contract type that [param] declares in [owner], which is a shape or projection.
     *
     * The result is null when the type has no contract type, which is also reported. The contract takes the type from
     * the source, so this type is only compared with it, see [ExportDerived].
     */
    fun typeOf(
        owner: ExportClass,
        param: Parameter,
        annotations: Map<String, RialtoAnnotation>,
    ): String? = type(Site(owner, param, annotations))

    /**
     * Reads [param] of the shape class [owner] as a shape property, with its role and its narrower constraints (D3.5).
     *
     * The role is `CALLER` when there is no `@Role`.
     */
    fun shapeProperty(
        owner: ExportClass,
        param: Parameter,
        annotations: Map<String, RialtoAnnotation>,
    ): ShapeProperty {
        val at = Site(owner, param, annotations)
        val constraints = constraints(at)
        val annotation = at.annotation(AnnotationNames.ROLE)
        val role = annotation?.let { role(at, it) }
        val provider = annotation?.let { at.arguments.text(it, "provider") }
        role?.let { checkProvider(at, it, provider) }
        return ShapeProperty(
            role = role ?: ShapeRole.CALLER,
            provider = provider,
            minLength = constraints.minLength,
            maxLength = constraints.maxLength,
            minimum = constraints.minimum,
            maximum = constraints.maximum,
            exclusiveMinimum = constraints.exclusiveMinimum,
            exclusiveMaximum = constraints.exclusiveMaximum,
            multipleOf = constraints.multipleOf,
            minItems = constraints.minItems,
            maxItems = constraints.maxItems,
            uniqueItems = constraints.uniqueItems.takeIf { it },
            pattern = constraints.pattern,
            format = constraints.format,
        )
    }

    /**
     * Returns the scalar that the wrapper [owner] wraps through its property [param], or null when it is no scalar.
     *
     * The result is a scalar such as `string`, or `decimal(p,s)` for a property with `@Decimal`. A vararg is an array,
     * so it is not a scalar.
     *
     * A wrapper of a nullable scalar is reported as `RIALTO-E001`. The contract has no such wrapper, but a property
     * that holds the wrapper may be nullable.
     */
    fun wraps(
        owner: ExportClass,
        param: Parameter,
        annotations: Map<String, RialtoAnnotation>,
    ): String? {
        val at = Site(owner, param, annotations)
        val decimal = at.annotation(AnnotationNames.DECIMAL)?.let { decimal(at, it) }
        // A vararg is an array of the type it names.
        val scalar = JvmTypes.scalar(at.meet(param.type), decimal, owner.dialect).takeUnless { param.vararg }
        if (scalar != null && param.type.nullable) {
            report(
                at = at,
                code = Code.UNSUPPORTED_TYPE,
                message = "a wrapper wraps a value, which cannot be null",
                hint = "A property of the type ${owner.name} that may be absent has ${owner.dialect.nullable}",
            )
        }

        return scalar
    }

    /** The parameter that is being read as a property, together with its class. Findings point at this parameter. */
    private inner class Site(
        val owner: ExportClass,
        val param: Parameter,
        val annotations: Map<String, RialtoAnnotation>,
    ) {
        val name: String
            get() = "${owner.name}.${param.name}"

        val location: Location
            get() = owner.location(param.name)

        val arguments = AnnotationArguments(constants, owner.inside) { invalid(at = this, message = it) }

        fun annotation(name: String): RialtoAnnotation? = annotations[name]

        /**
         * Returns what [type] stands for in the body of the class, where the nested classes of the class are visible.
         */
        fun meet(type: TypeRef): JvmTypeMeaning = meet(type, owner.inside)
    }

    /**
     * Returns the contract type of the property at [at], or null when it has none.
     *
     * A type without a contract type is reported as `RIALTO-E001`. That includes every vararg. A nullable primitive is
     * reported too, but the result is still its contract type.
     */
    private fun type(at: Site): String? {
        val decimal = at.annotation(AnnotationNames.DECIMAL)?.let { decimal(at, it) }
        val dialect = at.owner.dialect
        val declared = at.param.type
        if (at.param.vararg) {
            report(
                at = at,
                code = Code.UNSUPPORTED_TYPE,
                message = "a vararg is an array of $declared, which has no contract type",
                hint = "Use a List<$declared>",
            )
            return null
        }

        val type = JvmTypes.contractType(declared, decimal, dialect, at::meet)
        when {
            type == null -> {
                report(
                    at = at,
                    code = Code.UNSUPPORTED_TYPE,
                    message = "the type '$declared' has no contract type",
                    hint = hint(at, declared),
                )
            }
            declared.nullable && declared.name in dialect.primitives -> {
                report(
                    at = at,
                    code = Code.UNSUPPORTED_TYPE,
                    message = "the primitive '${declared.name}' cannot be null",
                    hint = PRIMITIVE_HINT,
                )
            }
        }

        return type
    }

    /** Returns the hint for [type] at [at], which has no contract type. */
    private fun hint(
        at: Site,
        type: TypeRef,
    ): String {
        val met = JvmTypes.all(type, at::meet)
        val alias = met.filterIsInstance<JvmTypeMeaning.Alias>().firstOrNull()
        val parameter = met.filterIsInstance<JvmTypeMeaning.TypeParameter>().firstOrNull()
        val unexported = met.filterIsInstance<JvmTypeMeaning.Unexported>().firstOrNull()
        val collection = JvmTypes.collectionHint(type, at.owner.dialect, at::meet)
        val list = at.owner.dialect.listFor(type)
        return when {
            type.outerArguments.isNotEmpty() -> {
                "Declare ${type.simpleName.substringBefore('[')} as a class that is not inner, or on its own"
            }
            alias != null -> {
                hint(alias)
            }
            parameter != null -> {
                hint(parameter)
            }
            collection != null -> {
                collection
            }
            unexported != null -> {
                hint(unexported)
            }
            list != null -> {
                "An array has no contract type: use a $list"
            }
            type.simpleName == "Optional" -> {
                "A value that may be absent has ${at.owner.dialect.nullable}"
            }
            else -> {
                TYPE_HINT
            }
        }
    }

    /** Returns the hint for the class [unexported], which a property names as a type although it exports none. */
    private fun hint(unexported: JvmTypeMeaning.Unexported): String =
        if (unexported.shape) {
            "${unexported.name} is a shape, which is no type: name its source, or another class annotated as a type"
        } else {
            "Annotate ${unexported.name} for export, such as with @ValueObject"
        }

    private fun hint(alias: JvmTypeMeaning.Alias): String =
        "${alias.name} is a typealias, which the export does not read: write the type it stands for"

    /** Returns the hint for the type parameter [parameter], which a property names as a type. */
    private fun hint(parameter: JvmTypeMeaning.TypeParameter): String =
        "${parameter.name} is a type parameter, which stands for no type of the contract: " +
            "write the type the property holds, in a class of its own for each"

    /**
     * Reads `@Decimal(precision, scale)` as the arguments of `decimal(p,s)`, or null when they are missing or invalid.
     *
     * The precision must be 1 to 38, and the scale 0 to the precision (K2.12). Other values are reported here. A
     * missing argument is reported by the check of the annotation's arguments, see [ExportAnnotationChecks].
     */
    private fun decimal(
        at: Site,
        usage: RialtoAnnotation,
    ): Pair<String, String>? {
        val precision = at.arguments.whole(usage, "precision") ?: return null
        val scale = at.arguments.whole(usage, "scale") ?: return null
        val fits = precision in 1..TypeExpression.MAX_PRECISION && scale in 0..precision
        if (!fits) {
            invalid(
                at = at,
                message =
                    "@Decimal(precision = $precision, scale = $scale) is no decimal(p,s): its precision is 1 to " +
                        "${TypeExpression.MAX_PRECISION}, and its scale 0 to the precision",
            )
            return null
        }

        return precision.toString() to scale.toString()
    }

    private fun constraints(at: Site): Constraints {
        val length = at.annotation(AnnotationNames.LENGTH)
        val range = at.annotation(AnnotationNames.RANGE)
        val items = at.annotation(AnnotationNames.ITEMS)
        val arguments = at.arguments
        return Constraints(
            minLength = length?.let { arguments.count(it, "minLength") },
            maxLength = length?.let { arguments.count(it, "maxLength") },
            minimum = range?.let { bound(at, it, "minimum") },
            maximum = range?.let { bound(at, it, "maximum") },
            exclusiveMinimum = range?.let { bound(at, it, "exclusiveMinimum") },
            exclusiveMaximum = range?.let { bound(at, it, "exclusiveMaximum") },
            multipleOf = range?.let { bound(at, it, "multipleOf") },
            minItems = items?.let { arguments.count(it, "minItems") },
            maxItems = items?.let { arguments.count(it, "maxItems") },
            uniqueItems = items?.let { arguments.flag(it, "uniqueItems") } == true,
            pattern = at.annotation(AnnotationNames.PATTERN)?.let { arguments.text(it, AnnotationNames.VALUE) },
            format = at.annotation(AnnotationNames.FORMAT)?.let { arguments.text(it, AnnotationNames.VALUE) },
        )
    }

    /**
     * Reads a bound of `@Range`, such as `minimum = "0.5"`, or null when it is absent or invalid.
     *
     * The bound is written as text, so that both integers and decimals fit. Text that is not a number is reported.
     */
    private fun bound(
        at: Site,
        usage: RialtoAnnotation,
        name: String,
    ): BigDecimal? {
        val text = at.arguments.text(usage, name) ?: return null
        val bound = text.toBigDecimalOrNull()
        if (bound == null) {
            invalid(at = at, message = "@${usage.name}($name = \"$text\") is not a number")
        }

        return bound
    }

    /**
     * Reads `@Owned` or `@Reference` as the relation of the property, or null when it has neither.
     *
     * A property is either owned or referred to (D3.9). When both annotations are present, that is reported and the
     * result is null.
     */
    private fun relation(at: Site): PropertyRelation? {
        val owned = at.annotation(AnnotationNames.OWNED) != null
        val reference = at.annotation(AnnotationNames.REFERENCE) != null
        if (owned && reference) {
            invalid(
                at = at,
                message = "@Owned and @Reference exclude each other: a property is owned or referred to, not both",
            )
            return null
        }

        return when {
            owned -> PropertyRelation.OWNED
            reference -> PropertyRelation.REFERENCE
            else -> null
        }
    }

    /**
     * Reads `@Default(value = "<json>", phase = Phase.DECODE)` as `default: {value, phase}`.
     *
     * The result is null when an argument is missing or invalid. A missing argument is reported by
     * [ExportAnnotationChecks], and an invalid one while it is read.
     */
    private fun default(
        at: Site,
        usage: RialtoAnnotation,
    ): PropertyDefault? {
        // One that is missing is reported with the declaration of the annotation.
        val given = usage.argument(AnnotationNames.VALUE) != null && usage.argument("phase") != null
        if (!given) {
            return null
        }

        val phase =
            at.arguments.entry(usage, "phase", enum = "Phase")?.let { name ->
                PropertyDefaultPhase.entries.firstOrNull { it.name == name }
            }

        // Empty or no string, it is reported where it is read.
        val text = at.arguments.text(usage, AnnotationNames.VALUE) ?: return null
        val value = json(text)
        if (phase == null || value == null) {
            invalid(at = at, message = "@Default needs a value in JSON and a phase: $PHASES")
            return null
        }

        return PropertyDefault(value = value, phase = phase)
    }

    /**
     * Parses [text] as JSON, or returns null when that fails.
     *
     * This is the case for invalid JSON, for an object that has the same key twice, and for blank text, which holds no
     * value.
     */
    private fun json(text: String) =
        try {
            JSON.readTree(text).takeUnless { it.isMissingNode }
        } catch (_: JacksonException) {
            null
        }

    /**
     * Reads the role of `@Role(RoleKind.APPLICATION, provider = "…")` on a shape property (D4).
     *
     * Only the roles of the domain profile are allowed. Any other value is reported, and the result is null. The result
     * is also null when the argument is missing, which [ExportAnnotationChecks] reports.
     */
    private fun role(
        at: Site,
        usage: RialtoAnnotation,
    ): ShapeRole? {
        // Missing, it is reported with the declaration of the annotation.
        if (usage.argument(AnnotationNames.VALUE) == null) {
            return null
        }

        val name = at.arguments.entry(usage, AnnotationNames.VALUE, enum = "RoleKind")
        val role = DOMAIN_ROLES.firstOrNull { it.name == name }
        if (role == null) {
            invalid(at = at, message = "@Role needs a role: $ROLES")
        }

        return role
    }

    /** Reports a missing [provider] for the role `APPLICATION`, and a superfluous one for any other [role] (D4). */
    private fun checkProvider(
        at: Site,
        role: ShapeRole,
        provider: String?,
    ) {
        val application = role == ShapeRole.APPLICATION
        when {
            application && provider == null -> {
                invalid(at = at, message = "@Role(APPLICATION) needs a provider: the application supplies the value")
            }
            !application && provider != null -> {
                invalid(at = at, message = "@Role(${role.name}) has a provider, which only APPLICATION has")
            }
        }
    }

    /**
     * Reads the annotation [name], which is `@RequiredWhen` or `@AbsentWhen`, as a property with its members (D3.6).
     *
     * For example: `@RequiredWhen("winCondition", "score")` becomes `{winCondition: [score]}`.
     *
     * **Property.** The property is passed by name, or else as the first argument. [ExportAnnotationChecks] reports a
     * missing property.
     *
     * **Members.** The members are an array passed by name, or else the other arguments by position. There, `*` spreads
     * an array. A rule without members is reported, so it is never dropped silently.
     *
     * **Result.** The map is empty when the annotation is absent or has a mistake.
     */
    private fun condition(
        at: Site,
        name: String,
    ): Map<String, List<String>> {
        val annotation = at.annotation(name) ?: return emptyMap()
        val named = annotation.named("property")
        val property =
            at.arguments.text(annotation, "property", named ?: annotation.positional.firstOrNull()?.value)
                ?: return emptyMap()
        // Members that do not read are reported where they are read.
        val members = members(at, annotation, skipped = if (named == null) 1 else 0) ?: return emptyMap()
        if (members.isEmpty()) {
            invalid(at = at, message = "@$name needs at least one member")
            return emptyMap()
        }

        return mapOf(property to members)
    }

    /**
     * Returns the members that [usage] lists, or null when one of them cannot be read, which is reported.
     *
     * The members are the array passed by name. Without that array, they are the arguments by position after the first
     * [skipped].
     */
    private fun members(
        at: Site,
        usage: RialtoAnnotation,
        skipped: Int,
    ): List<String>? {
        val array = usage.named(AnnotationNames.MEMBERS)
        if (array != null) {
            return at.arguments.texts(usage, AnnotationNames.MEMBERS, array)
        }

        val read = usage.positional.drop(skipped).map { member(at, usage, it) }
        return if (null in read) null else read.filterNotNull().flatten()
    }

    /**
     * Reads a member passed by position, which is a string, or an array of strings with `*`.
     *
     * Anything else is reported, and the result is null.
     */
    private fun member(
        at: Site,
        usage: RialtoAnnotation,
        argument: Argument,
    ): List<String>? =
        if (argument.spread) {
            at.arguments.texts(usage, AnnotationNames.MEMBERS, argument.value)
        } else {
            at.arguments.text(usage, AnnotationNames.MEMBERS, argument.value)?.let(::listOf)
        }

    private fun invalid(
        at: Site,
        message: String,
    ) = report(at = at, code = Code.ANNOTATION_ARGUMENT, message = message)

    /** Reports [message] about the property at [at], at its line. */
    private fun report(
        at: Site,
        code: Code,
        message: String,
        hint: String? = null,
    ) {
        diagnostics.error(code = code, message = "${at.name}: $message", location = at.location, hint = hint)
    }

    private companion object {
        /** Reads the value of a default as plain JSON, as the specification defines it. */
        val JSON: JsonMapper = exactJson()

        /**
         * The roles of the domain profile. `ACTOR` is not among them, because it comes with the auth profile (S4.6).
         */
        val DOMAIN_ROLES = listOf(ShapeRole.CALLER, ShapeRole.APPLICATION, ShapeRole.STORAGE, ShapeRole.DERIVED)

        /** The entries of `Phase` and of `RoleKind`, as a finding names them. */
        const val PHASES = "Phase.DECODE, Phase.BUSINESS or Phase.STORAGE"
        const val ROLES = "RoleKind.CALLER, RoleKind.APPLICATION, RoleKind.STORAGE or RoleKind.DERIVED"

        const val TYPE_HINT = "Use a supported scalar, a collection of them, an enum, or a class annotated for export"

        /**
         * The type given to a property that has no contract type.
         *
         * The finding about that property stops the export. The placeholder only lets the export continue to look for
         * other mistakes.
         */
        const val PLACEHOLDER = "string"
        const val PRIMITIVE_HINT = "Use its wrapper type, such as Integer for int, for a property that may be absent"
    }
}

/**
 * Returns a mapper that reads numbers with all their digits.
 *
 * A `Double` holds only about 16 digits, so the mapper uses `BigDecimal`. It refuses an object that has the same key
 * twice, because neither value is the right one to choose.
 */
private fun exactJson(): JsonMapper =
    JsonMapper
        .builder()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build()
