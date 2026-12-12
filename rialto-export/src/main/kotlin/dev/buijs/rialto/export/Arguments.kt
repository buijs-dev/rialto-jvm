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

import dev.buijs.rialto.export.jvmsource.Expr

/**
 * Reads the arguments of Rialto annotations written in [scope]: each a literal, a constant of the sources or an
 * expression of those ([Constants]). An argument without such a value, or with one of a type its parameter does not
 * take as its language converts it ([ConstantType.assign]), is reported through [invalid], as its message, and read
 * as absent: an `Int` parameter takes in Java a `char`, `byte` or `short` too, and in Kotlin only an `Int`.
 */
internal class Arguments(
    private val constants: Constants,
    private val scope: Scope,
    private val invalid: (String) -> Unit,
) {
    /**
     * The string argument [name], passed by name or at its position; null when absent or empty. Empty, an argument
     * without a default is reported: it has no value, where for one with a default it is the default.
     */
    fun text(
        annotation: RialtoAnnotation,
        name: String,
    ): String? = text(annotation, name, annotation.argument(name))

    /** The string [expr], the argument [name] of [annotation], as [text] reads it. */
    fun text(
        annotation: RialtoAnnotation,
        name: String,
        expr: Expr?,
    ): String? {
        if (expr == null) {
            return null
        }

        val text = read(annotation, name, expr, "a string") { it as? String }
        val empty = text?.isEmpty() == true
        if (empty && annotation.signature.refusesEmpty(name)) {
            invalid("@${annotation.name}($name = ${expr.text}) is empty")
        }

        return text?.takeIf { it.isNotEmpty() }
    }

    /** A count, such as `@Length(max = 80)`: 0 or more; null when absent or -1, its default, which is no bound. */
    fun count(
        annotation: RialtoAnnotation,
        name: String,
    ): Int? {
        val count =
            read(annotation, name, annotation.argument(name), COUNT) { value ->
                int(value)?.takeIf { it >= NO_BOUND }
            }

        return count?.takeIf { it != NO_BOUND }
    }

    /** A whole number, an `Int`, such as the precision of `@Decimal`. */
    fun whole(
        annotation: RialtoAnnotation,
        name: String,
    ): Int? = read(annotation, name, annotation.argument(name), "an ${ConstantType.INT.written(scope.isJava)}", ::int)

    /** Whether the boolean argument [name] is `true`; false when absent. */
    fun flag(
        annotation: RialtoAnnotation,
        name: String,
    ): Boolean = read(annotation, name, annotation.argument(name), "true or false") { it as? Boolean } == true

    /** [value] as an `Int` parameter takes it in the language of [scope]. */
    private fun int(value: Any): Int? = ConstantType.INT.assign(value, scope.isJava) as Int?

    /**
     * The strings of the array [expr], the members of a vararg [name] of [annotation]; null when one is no string,
     * or is empty, which is no member. One string is an array of one, as Java writes it without braces.
     */
    fun texts(
        annotation: RialtoAnnotation,
        name: String,
        expr: Expr,
    ): List<String>? {
        val texts =
            read(annotation, name, expr, "an array of strings") { value ->
                when (value) {
                    is String -> listOf(value)
                    is List<*> -> value.filterIsInstance<String>().takeIf { it.size == value.size }
                    else -> null
                }
            }

        if (texts?.contains("") == true) {
            invalid("@${annotation.name}($name = ${expr.text}) holds an empty string")
            return null
        }

        return texts
    }

    /**
     * The argument [name] of the enum [enum] of Rialto, as the name of its entry: `Phase.DECODE`, where `Phase` is
     * that enum as the imports tell it and no class of the sources, or `DECODE` alone, where an import brings the
     * entry; null when absent or anything else, such as an entry of another enum.
     */
    fun entry(
        annotation: RialtoAnnotation,
        name: String,
        enum: String,
    ): String? {
        val path = (annotation.argument(name) as? Expr.Name)?.path ?: return null
        val qualified = "${JavaModules.RIALTO}.$enum"
        val owner = path.dropLast(1)
        if (owner.isEmpty()) {
            return imported(path.last(), qualified)
        }

        val classes = constants.classes
        val outside = classes.named(owner, scope) == null
        return path.last().takeIf { outside && classes.outside(owner, scope, setOf(qualified)) == qualified }
    }

    /**
     * The entry of the enum [qualified] that an import brings as [name]: one of the entry by its name, in Kotlin also
     * with an alias, or one of all of the enum with `*`. In Java only a static import brings an entry.
     */
    private fun imported(
        name: String,
        qualified: String,
    ): String? {
        val imports = scope.file.imports.filter { it.static == scope.isJava }
        val named = imports.firstOrNull { !it.all && it.name == name }
        return when {
            named != null -> named.path.substringAfterLast('.').takeIf { named.path == "$qualified.$it" }
            imports.any { it.all && it.path == qualified } -> name
            else -> null
        }
    }

    /** A class argument such as `Shipment::class`, as the name of the class as written; null when absent or another. */
    fun classLiteral(
        annotation: RialtoAnnotation,
        name: String,
    ): List<String>? {
        val expr = annotation.argument(name) ?: return null
        val literal = expr as? Expr.ClassLiteral
        if (literal == null) {
            invalid("@${annotation.name}($name = ${expr.text}) is not a class literal")
        }

        return literal?.path
    }

    /** The value of [expr] as [kind] by [cast]; null when absent, and reported when it has no such value. */
    private fun <T> read(
        annotation: RialtoAnnotation,
        name: String,
        expr: Expr?,
        kind: String,
        cast: (Any) -> T?,
    ): T? {
        if (expr == null) {
            return null
        }

        val computed =
            try {
                constants.value(expr, scope)
            } catch (_: StackOverflowError) {
                // A value is computed by descending into its expression: reported, not thrown, and not shown whole.
                invalid("@${annotation.name}($name = …) nests too deeply to compute")
                return null
            }

        val value = computed.value
        if (value == null) {
            val argument = "@${annotation.name}($name = ${expr.text})"
            invalid(
                computed.problem?.let { "$argument: $it" } ?: "$argument is not a literal or a constant of the sources",
            )
            return null
        }

        val read = cast(value)
        if (read == null) {
            invalid("@${annotation.name}($name = ${expr.text}) is not $kind")
        }

        return read
    }

    private companion object {
        const val COUNT = "a count: 0 or more, or -1 for no bound"
        const val NO_BOUND = -1
    }
}

/** [this] with a lower-case first letter: the default discriminator value of a variant, or wire value of a member. */
internal fun String.lowerFirst(): String = first().lowercase() + drop(1)
