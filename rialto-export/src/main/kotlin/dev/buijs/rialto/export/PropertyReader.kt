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

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.Location
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.model.Default
import dev.buijs.rialto.core.model.DefaultPhase
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.Relation
import dev.buijs.rialto.core.model.Role
import dev.buijs.rialto.core.model.ShapeProperty
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.export.jvmsource.Argument
import dev.buijs.rialto.export.jvmsource.Parameter
import dev.buijs.rialto.export.jvmsource.TypeRef
import tools.jackson.core.JacksonException
import java.math.BigDecimal

/** The constraints a property and a shape property share (D3.5), as the annotations of one parameter declare them. */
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
 * Reads the constructor parameters or record components of an exported class as properties: the type from the
 * Kotlin or Java type, the rest from the annotations of Rialto. A mistake in an argument is `RIALTO-E003`, and a type
 * without a contract type is `RIALTO-E001`, both at the line of the property.
 *
 * @param meet meets a type written in a scope: what its name stands for; an enum it meets is exported
 */
internal class PropertyReader(
    private val constants: Constants,
    private val diagnostics: Diagnostics,
    private val meet: (TypeRef, Scope) -> Met,
) {
    /** The property of [param] of the class [owner], with its [annotations]. */
    fun property(
        owner: Declared,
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
            default = at.annotation("Default")?.let { default(at, it) },
            requiredWhen = condition(at, "RequiredWhen"),
            absentWhen = condition(at, "AbsentWhen"),
            minimumOf = at.annotation("MinimumOf")?.let { at.arguments.text(it, "property") },
            maximumOf = at.annotation("MaximumOf")?.let { at.arguments.text(it, "property") },
        )
    }

    /**
     * The contract type that [param] of [owner], a shape or projection, declares; null without one, which is
     * reported. The contract takes the type from the source, so it is only held against it.
     */
    fun typeOf(
        owner: Declared,
        param: Parameter,
        annotations: Map<String, RialtoAnnotation>,
    ): String? = type(Site(owner, param, annotations))

    /** The shape property of [param] of the shape class [owner]: its role and its narrower constraints (D3.5). */
    fun shapeProperty(
        owner: Declared,
        param: Parameter,
        annotations: Map<String, RialtoAnnotation>,
    ): ShapeProperty {
        val at = Site(owner, param, annotations)
        val constraints = constraints(at)
        val annotation = at.annotation("Role")
        val role = annotation?.let { role(at, it) }
        val provider = annotation?.let { at.arguments.text(it, "provider") }
        role?.let { checkProvider(at, it, provider) }
        return ShapeProperty(
            role = role ?: Role.CALLER,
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
     * The scalar that the wrapper [owner] wraps through its one property [param], such as `string`, or
     * `decimal(p,s)` with `@Decimal`; null when its type is no scalar. A wrapper of a scalar that may be null is
     * `RIALTO-E001`: the contract has no such wrapper, only a property of the wrapper that may be absent.
     */
    fun wraps(
        owner: Declared,
        param: Parameter,
        annotations: Map<String, RialtoAnnotation>,
    ): String? {
        val at = Site(owner, param, annotations)
        val decimal = at.annotation("Decimal")?.let { decimal(at, it) }
        // A vararg is an array of the type it names.
        val scalar = JvmTypes.scalar(at.meet(param.type), decimal, owner.dialect).takeUnless { param.vararg }
        if (scalar != null && param.type.nullable) {
            unsupported(
                at = at,
                message = "a wrapper wraps a value, which cannot be null",
                hint = "A property of the type ${owner.name} that may be absent has ${owner.dialect.nullable}",
            )
        }

        return scalar
    }

    /** Where a property is read: the parameter of a class, and the class a finding about it points at. */
    private inner class Site(
        val owner: Declared,
        val param: Parameter,
        val annotations: Map<String, RialtoAnnotation>,
    ) {
        val name: String
            get() = "${owner.name}.${param.name}"

        val location: Location
            get() = owner.location(param.name)

        val arguments = Arguments(constants, owner.inside) { invalid(at = this, message = it) }

        fun annotation(name: String): RialtoAnnotation? = annotations[name]

        /** Meets [type], written in the body of the class, which sees its nested classes. */
        fun meet(type: TypeRef): Met = meet(type, owner.inside)
    }

    /**
     * The contract type of the property at [at]; a type without one, reported, is null. A primitive that is nullable
     * is reported too.
     */
    private fun type(at: Site): String? {
        val decimal = at.annotation("Decimal")?.let { decimal(at, it) }
        val dialect = at.owner.dialect
        val declared = at.param.type
        if (at.param.vararg) {
            unsupported(
                at = at,
                message = "a vararg is an array of $declared, which has no contract type",
                hint = "Use a List<$declared>",
            )
            return null
        }

        val type = JvmTypes.contractType(declared, decimal, dialect, at::meet)
        when {
            type == null -> {
                unsupported(at = at, message = "the type '$declared' has no contract type", hint = hint(at, declared))
            }
            declared.nullable && declared.name in dialect.primitives -> {
                unsupported(
                    at = at,
                    message = "the primitive '${declared.name}' cannot be null",
                    hint = PRIMITIVE_HINT,
                )
            }
        }

        return type
    }

    /** What to do about [type] at [at], which has no contract type. */
    private fun hint(
        at: Site,
        type: TypeRef,
    ): String {
        val met = JvmTypes.all(type, at::meet)
        val alias = met.filterIsInstance<Met.Alias>().firstOrNull()
        val parameter = met.filterIsInstance<Met.TypeParameter>().firstOrNull()
        val unexported = met.filterIsInstance<Met.Unexported>().firstOrNull()
        val collection = JvmTypes.collectionHint(type, at.owner.dialect, at::meet)
        val list = at.owner.dialect.listFor(type)
        return when {
            type.outerArguments.isNotEmpty() -> "Declare ${type.simpleName} as a class that is not inner, or on its own"
            alias != null -> hint(alias)
            parameter != null -> hint(parameter)
            collection != null -> collection
            unexported != null -> hint(unexported)
            list != null -> "An array has no contract type: use a $list"
            type.simpleName == "Optional" -> "A value that may be absent has ${at.owner.dialect.nullable}"
            else -> TYPE_HINT
        }
    }

    /** What to do about the class [unexported], which is named as a type and exports none. */
    private fun hint(unexported: Met.Unexported): String =
        if (unexported.shape) {
            "${unexported.name} is a shape, which is no type: name its source, or another class annotated as a type"
        } else {
            "Annotate ${unexported.name} for export, such as with @Value"
        }

    private fun hint(alias: Met.Alias): String =
        "${alias.name} is a typealias, which the export does not read: write the type it stands for"

    /** What to do about the type parameter [parameter], which is named as a type and stands for any. */
    private fun hint(parameter: Met.TypeParameter): String =
        "${parameter.name} is a type parameter, which stands for no type of the contract: " +
            "write the type the property holds, in a class of its own for each"

    private fun unsupported(
        at: Site,
        message: String,
        hint: String,
    ) {
        diagnostics.error(
            code = Code.UNSUPPORTED_TYPE,
            message = "${at.name}: $message",
            location = at.location,
            hint = hint,
        )
    }

    /**
     * `@Decimal(precision, scale)` as the arguments of `decimal(p,s)`: a precision of 1 to 38 and a scale of 0 to the
     * precision (K2.12); any other is reported. One that is missing is reported with the declaration of the annotation.
     */
    private fun decimal(
        at: Site,
        annotation: RialtoAnnotation,
    ): Pair<String, String>? {
        val precision = at.arguments.whole(annotation, "precision") ?: return null
        val scale = at.arguments.whole(annotation, "scale") ?: return null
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
        val length = at.annotation("Length")
        val range = at.annotation("Range")
        val items = at.annotation("Items")
        val arguments = at.arguments
        return Constraints(
            minLength = length?.let { arguments.count(it, "min") },
            maxLength = length?.let { arguments.count(it, "max") },
            minimum = range?.let { bound(at, it, "min") },
            maximum = range?.let { bound(at, it, "max") },
            exclusiveMinimum = range?.let { bound(at, it, "exclusiveMin") },
            exclusiveMaximum = range?.let { bound(at, it, "exclusiveMax") },
            multipleOf = range?.let { bound(at, it, "multipleOf") },
            minItems = items?.let { arguments.count(it, "min") },
            maxItems = items?.let { arguments.count(it, "max") },
            uniqueItems = items?.let { arguments.flag(it, "unique") } == true,
            pattern = at.annotation("Pattern")?.let { arguments.text(it, "regex") },
            format = at.annotation("Format")?.let { arguments.text(it, "name") },
        )
    }

    /** A number of `@Range`, such as `min = "0.5"`, written as text so integers and decimals both fit. */
    private fun bound(
        at: Site,
        annotation: RialtoAnnotation,
        name: String,
    ): BigDecimal? {
        val text = at.arguments.text(annotation, name) ?: return null
        val bound = text.toBigDecimalOrNull()
        if (bound == null) {
            invalid(at = at, message = "@${annotation.name}($name = \"$text\") is not a number")
        }

        return bound
    }

    /** `@Owned` or `@Reference`; a property with both is reported, as it is either owned or referred to (D3.9). */
    private fun relation(at: Site): Relation? {
        val owned = at.annotation("Owned") != null
        val reference = at.annotation("Reference") != null
        if (owned && reference) {
            invalid(
                at = at,
                message = "@Owned and @Reference exclude each other: a property is owned or referred to, not both",
            )
            return null
        }

        return when {
            owned -> Relation.OWNED
            reference -> Relation.REFERENCE
            else -> null
        }
    }

    /** `@Default(value = "<json>", phase = Phase.DECODE)` as `default: {value, phase}`. */
    private fun default(
        at: Site,
        annotation: RialtoAnnotation,
    ): Default? {
        // One that is missing is reported with the declaration of the annotation.
        val given = annotation.argument("value") != null && annotation.argument("phase") != null
        if (!given) {
            return null
        }

        val phase =
            at.arguments.entry(annotation, "phase", enum = "Phase")?.let { name ->
                DefaultPhase.entries.firstOrNull { it.name == name }
            }

        // Empty or no string, it is reported where it is read.
        val text = at.arguments.text(annotation, "value") ?: return null
        val value = json(text)
        if (phase == null || value == null) {
            invalid(at = at, message = "@Default needs a value in JSON and a phase: $PHASES")
            return null
        }

        return Default(value = value, phase = phase)
    }

    /** [text] as JSON; null when it is none, or holds no value at all, as blank text does. */
    private fun json(text: String) =
        try {
            ContractMapper.json.readTree(text).takeUnless { it.isMissingNode }
        } catch (_: JacksonException) {
            null
        }

    /** `@Role(RoleKind.APPLICATION, provider = "…")` as the role of a shape property (D4). */
    private fun role(
        at: Site,
        annotation: RialtoAnnotation,
    ): Role? {
        // Missing, it is reported with the declaration of the annotation.
        if (annotation.argument("value") == null) {
            return null
        }

        val name = at.arguments.entry(annotation, "value", enum = "RoleKind")
        val role = DOMAIN_ROLES.firstOrNull { it.name == name }
        if (role == null) {
            invalid(at = at, message = "@Role needs a role: $ROLES")
        }

        return role
    }

    /** Reports a [provider] that [role] does not fit: `APPLICATION` needs one, and no other role has one (D4). */
    private fun checkProvider(
        at: Site,
        role: Role,
        provider: String?,
    ) {
        val application = role == Role.APPLICATION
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
     * `@RequiredWhen("winCondition", "score")` as `{winCondition: [score]}` (D3.6): the property by name or first,
     * the members as an array by name or else by position, where `*` spreads an array. A rule without members is
     * reported, never dropped; one without a property, with the declaration of the annotation.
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
        val read =
            when (val array = annotation.named("members")) {
                null -> {
                    annotation.positional
                        .drop(if (named == null) 1 else 0)
                        .map { member(at, annotation, it) }
                }
                else -> {
                    listOf(at.arguments.texts(annotation, "members", array) ?: return emptyMap())
                }
            }

        // A member that does not read is reported where it is read.
        if (null in read) {
            return emptyMap()
        }

        val members = read.filterNotNull().flatten()
        if (members.isEmpty()) {
            invalid(at = at, message = "@$name needs at least one member")
            return emptyMap()
        }

        return mapOf(property to members)
    }

    /** A member passed by position: a string, or with `*` an array of them; null when it is neither. */
    private fun member(
        at: Site,
        annotation: RialtoAnnotation,
        argument: Argument,
    ): List<String>? =
        if (argument.spread) {
            at.arguments.texts(annotation, "members", argument.value)
        } else {
            at.arguments.text(annotation, "members", argument.value)?.let(::listOf)
        }

    private fun invalid(
        at: Site,
        message: String,
    ) {
        diagnostics.error(
            code = Code.ANNOTATION_ARGUMENT,
            message = "${at.name}: $message",
            location = at.location,
        )
    }

    private companion object {
        /** The roles of the domain profile; `ACTOR` comes with the auth profile (S4.6). */
        val DOMAIN_ROLES = listOf(Role.CALLER, Role.APPLICATION, Role.STORAGE, Role.DERIVED)

        /** The entries of `Phase` and of `RoleKind`, as a finding names them. */
        const val PHASES = "Phase.DECODE, Phase.BUSINESS or Phase.STORAGE"
        const val ROLES = "RoleKind.CALLER, RoleKind.APPLICATION, RoleKind.STORAGE or RoleKind.DERIVED"

        const val TYPE_HINT = "Use a supported scalar, a collection of them, an enum, or a class annotated for export"

        /** The type of a property without one: the finding stops the export, this only keeps the other findings coming. */
        const val PLACEHOLDER = "string"
        const val PRIMITIVE_HINT = "Use its wrapper type, such as Integer for int, for a property that may be absent"
    }
}
