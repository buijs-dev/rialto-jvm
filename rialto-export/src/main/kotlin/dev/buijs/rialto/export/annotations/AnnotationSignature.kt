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

package dev.buijs.rialto.export.annotations

import dev.buijs.rialto.export.jvmsource.Argument

/**
 * The parameters of an annotation of Rialto, in the order in which `rialto-annotations` declares them.
 *
 * They determine which arguments Kotlin and Java accept. An argument belongs to the parameter with its name, or without
 * a name to the parameter at its position. A vararg takes every unnamed argument from its own position on.
 *
 * @property annotation the simple name of the annotation
 * @property declaration the declaration as a hint shows it, such as `@Length(minLength = …, maxLength = …)` or
 *   `@RequiredWhen(property, vararg members)`
 */
internal class AnnotationSignature private constructor(
    val annotation: String,
    private val parameters: List<Parameter>,
    val declaration: String,
) {
    private val byName = parameters.associateBy { it.name }
    private val positions = parameters.withIndex().associate { (index, parameter) -> parameter.name to index }

    /** Returns the position at which an argument without a name belongs to the parameter [name]. */
    fun position(name: String): Int = positions.getValue(name)

    /** A parameter of an annotation. */
    data class Parameter(
        val name: String,
        val kind: Kind,
    )

    enum class Kind {
        /** A parameter without a default. Kotlin and Java require an argument for it. */
        REQUIRED,

        /** A parameter with a default. */
        OPTIONAL,

        /** A `vararg`, which takes any number of arguments, including none. */
        VARARG,
    }

    /**
     * Checks whether the parameter [name] refuses an empty string.
     *
     * A parameter without a default does, and so does a vararg.
     */
    fun refusesEmpty(name: String): Boolean = byName.getValue(name).kind != Kind.OPTIONAL

    /**
     * Returns the mistakes in [arguments] that Kotlin or Java would refuse, one message for `RIALTO-E003` each.
     *
     * There are three kinds of mistakes:
     *
     * - an argument that belongs to no parameter
     * - a parameter that is given twice
     * - a parameter without a default that is not given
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

    /**
     * Returns the parameter that an argument belongs to, or null when there is none.
     *
     * The argument is passed as [name], or without a name at the position [index].
     */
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
     * Checks whether [arguments] give [parameter] more than once.
     *
     * A vararg can take several arguments by position. It only counts as given twice when at least one of them is
     * passed by name.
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
         * Each signature is written as it is declared there, with ` = …` after a parameter that has a default.
         */
        val ALL: Map<String, AnnotationSignature> =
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
        private fun parse(declaration: String): AnnotationSignature {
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

            return AnnotationSignature(declaration.substringBefore('('), parameters, "@$declaration")
        }
    }
}
