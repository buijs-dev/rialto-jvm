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
 * The parameters of an annotation of Rialto, in order, as `rialto-annotations` declares them: what Kotlin and Java
 * accept as its arguments. An argument is for the parameter of its name, or else of its position; a vararg takes
 * every argument by position from its own on.
 * @property declaration the declaration as a hint shows it: `@Length(min = …, max = …)` or `@RequiredWhen(property,
 *   vararg members)`
 */
internal class Signature private constructor(
    val annotation: String,
    private val parameters: List<Parameter>,
    val declaration: String,
) {
    private val byName = parameters.associateBy { it.name }
    private val positions = parameters.withIndex().associate { (index, parameter) -> parameter.name to index }

    /** The position of the parameter [name], where an argument passed without its name is for it. */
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

    /** Whether the parameter [name] takes no empty string: one without a default, or a vararg of members. */
    fun refusesEmpty(name: String): Boolean = byName.getValue(name).kind != Kind.OPTIONAL

    /**
     * What Kotlin or Java would refuse in [arguments]: an argument without a parameter, a parameter given twice, a
     * parameter without a default that is not given. Each is a message for `RIALTO-E003`.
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

    /** The parameter of the argument passed as [name], or else at [index]; null when there is none. */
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

    /** Whether [parameter] is given more than once: a vararg only when one of [arguments] names it. */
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
         * Every annotation of Rialto, by its name in `dev.buijs.rialto.annotations`: as it is declared there, with
         * ` = …` for a parameter with a default.
         */
        val ALL: Map<String, Signature> =
            listOf(
                "AbsentWhen(property, vararg members)",
                "Decimal(precision, scale)",
                "Default(value, phase)",
                "Entity(aggregateRoot = …, invariant = …)",
                "Enum(extensible = …)",
                "Format(name)",
                "From(path)",
                "Identity()",
                "Items(min = …, max = …, unique = …)",
                "Length(min = …, max = …)",
                "MaximumOf(property)",
                "MinimumOf(property)",
                "Owned()",
                "Pattern(regex)",
                "Projection(source)",
                "Range(min = …, max = …, exclusiveMin = …, exclusiveMax = …, multipleOf = …)",
                "Reference()",
                "RequiredWhen(property, vararg members)",
                "Role(value, provider = …)",
                "Shape(source, partial = …)",
                "Union(discriminator)",
                "Value(invariant = …, wraps = …)",
                "Variant(value)",
            ).map(::parse).associateBy { it.annotation }

        /** The signature of [declaration], such as `Length(min = …, max = …)`. */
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
