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

import dev.buijs.rialto.export.jvmsource.Argument

/**
 * The parameters of an annotation of Rialto, in order, as `rialto-annotations` declares them.
 *
 * They tell what Kotlin and Java accept as its arguments. An argument is for the parameter of its name, or else of its
 * position; a vararg takes every argument by position from its own on.
 *
 * @property annotation the simple name of the annotation
 * @property declaration the declaration as a hint shows it: `@Length(minLength = …, maxLength = …)` or
 *   `@RequiredWhen(property, vararg members)`
 */
internal class Signature private constructor(
    val annotation: String,
    private val parameters: List<Parameter>,
    val declaration: String,
) {
    private val byName = parameters.associateBy { it.name }
    private val positions = parameters.withIndex().associate { (index, parameter) -> parameter.name to index }

    /** Returns the position of the parameter [name], where an argument passed without a name is for it. */
    fun position(name: String): Int = positions.getValue(name)

    /** A parameter of an annotation. */
    data class Parameter(
        val name: String,
        val kind: Kind,
    )

    enum class Kind {
        /** Without a default: an argument Kotlin and Java need. */
        REQUIRED,

        /** With a default. */
        OPTIONAL,

        /** A `vararg`, of none or more arguments. */
        VARARG,
    }

    /** Whether the parameter [name] refuses an empty string: it has no default, or it is a vararg of members. */
    fun refusesEmpty(name: String): Boolean = byName.getValue(name).kind != Kind.OPTIONAL

    /**
     * Returns what Kotlin or Java would refuse in [arguments], one message for `RIALTO-E003` each.
     *
     * These are an argument without a parameter, a parameter given twice and a parameter without a default that is not
     * given.
     */
    fun mistakes(arguments: List<Argument>): List<String> {
        val mistakes = mutableListOf<String>()
        val given = mutableListOf<Pair<Parameter, Argument>>()
        arguments.forEachIndexed { index, argument ->
            val parameter = parameter(argument.name, index)
            if (parameter == null) {
                mistakes += unknown(argument.name, index)
            } else {
                given += parameter to argument
            }
        }

        given
            .groupBy({ it.first }, { it.second })
            .filter { (parameter, arguments) -> isTwice(parameter, arguments) }
            .keys
            .forEach { mistakes += "@$annotation has ${it.name} twice" }
        parameters
            .filter { parameter -> parameter.kind == Kind.REQUIRED && given.none { it.first == parameter } }
            .forEach { mistakes += "@$annotation needs the argument ${it.name}" }
        return mistakes
    }

    /** Returns the parameter of the argument passed as [name], or else at [index]; null when there is none. */
    private fun parameter(
        name: String?,
        index: Int,
    ): Parameter? =
        when {
            name != null -> byName[name]
            index < parameters.size -> parameters[index]
            else -> parameters.lastOrNull()?.takeIf { it.kind == Kind.VARARG }
        }

    private fun unknown(
        name: String?,
        index: Int,
    ): String =
        if (name == null) {
            "@$annotation has no argument at position ${index + 1}"
        } else {
            "@$annotation has no argument $name"
        }

    /**
     * Whether [parameter] is given more than once by [arguments].
     *
     * A vararg takes several arguments by position, so it counts as given twice only when one of them names it.
     */
    private fun isTwice(
        parameter: Parameter,
        arguments: List<Argument>,
    ): Boolean {
        if (arguments.size < 2) {
            return false
        }

        return parameter.kind != Kind.VARARG || arguments.any { it.name != null }
    }

    companion object {
        private const val VARARG = "vararg "
        private const val DEFAULT = " = …"

        /**
         * The signature of every annotation of Rialto, by its simple name in `dev.buijs.rialto.annotations`.
         *
         * Each is written as it is declared there, with ` = …` for a parameter with a default.
         */
        val ALL: Map<String, Signature> =
            listOf(
                "AbsentWhen(property, vararg members)",
                "Decimal(precision, scale)",
                "Default(value, phase)",
                "Entity(aggregateRoot = …, invariant = …)",
                "Enumeration(extensible = …)",
                "Format(value)",
                "Identity()",
                "Items(minItems = …, maxItems = …, uniqueItems = …)",
                "Length(minLength = …, maxLength = …)",
                "MaximumOf(value)",
                "MinimumOf(value)",
                "Owned()",
                "Pattern(value)",
                "Projection(source)",
                "Range(minimum = …, maximum = …, exclusiveMinimum = …, exclusiveMaximum = …, " +
                    "multipleOf = …)",
                "Reference()",
                "RequiredWhen(property, vararg members)",
                "Role(value, provider = …)",
                "Shape(source, partial = …)",
                "Source(value)",
                "Union(discriminator)",
                "ValueObject(invariant = …, wraps = …)",
                "Variant(value)",
            ).map(::parse).associateBy { it.annotation }

        /** Parses the signature of [declaration], such as `Length(minLength = …, maxLength = …)`. */
        private fun parse(declaration: String): Signature {
            val parameters =
                declaration
                    .substringAfter('(')
                    .removeSuffix(")")
                    .split(", ")
                    .filter(String::isNotEmpty)
                    .map { parameter ->
                        when {
                            parameter.startsWith(VARARG) -> Parameter(parameter.removePrefix(VARARG), Kind.VARARG)
                            parameter.endsWith(DEFAULT) -> Parameter(parameter.removeSuffix(DEFAULT), Kind.OPTIONAL)
                            else -> Parameter(parameter, Kind.REQUIRED)
                        }
                    }

            return Signature(declaration.substringBefore('('), parameters, "@$declaration")
        }
    }
}
