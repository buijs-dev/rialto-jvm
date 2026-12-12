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

import dev.buijs.rialto.export.jvmsource.ClassKind
import dev.buijs.rialto.export.jvmsource.Expr
import dev.buijs.rialto.export.jvmsource.PropertyDecl
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.jvmsource.TypeRef

/**
 * Computes the values of annotation arguments as the compiler would.
 *
 * An argument may be a literal, a constant of the sources, or `+`, `-`, `*`, `/` and `%` over those. A constant is a
 * Kotlin `const val`, at the top level or in an object or companion, or a Java field that is `static final` or of an
 * interface, of a [ConstantType].
 *
 * A value has the type its language gives it, and is computed with the arithmetic of the JVM in that type: an `Int`
 * overflows as one, `7 / 2` is `3`, `0.1 + 0.2` is `0.30000000000000004`, and a `Double` in a string is written as
 * Java writes it, `1.0`. Java promotes a `char`, `byte` or `short` to `int` and converts the value of a field to its
 * declared type, so `char C = 65` is `'A'`. Kotlin adds an `Int` to a `Char` and takes a sign before an integer
 * literal as part of it, so `-2147483648` is an `Int`. An expression the compiler computes no value of has none here
 * either, with the reason, such as a whole number divided by 0 or an operator its operands do not have.
 *
 * A name is found as the compiler of its language finds it from its [Scope] (docs/annotations.md). In Kotlin: a
 * constant of the class it is written in, of its companion or of an enclosing object or companion, also one of the
 * companion of a superclass; then one imported by its name; then one at the top level of the same package; then one
 * imported with `*`. In Java: a field of the class it is written in or of an enclosing class, also one it inherits;
 * then one imported by name with `import static`; then one imported with `import static` and `*`. A qualified name,
 * `Limits.MAX`, finds its class the same way. The value of a constant is computed in its own scope.
 */
internal class Constants(
    files: List<SourceFile>,
    val classes: Classes,
) {
    /**
     * A constant of the sources.
     *
     * @property scope where its initializer is computed
     * @property qualified its name with its package and class, as a finding shows it
     */
    private class Constant(
        val property: PropertyDecl,
        val scope: Scope,
        val qualified: String,
    ) {
        val name: String
            get() = property.name

        val initializer: Expr
            get() = property.initializer!!
    }

    /**
     * The value of an expression, or why it has none.
     *
     * @property value the value: of a [ConstantType], or a [List] for an array; null when there is none
     * @property problem why there is no value, when that is known; null otherwise
     */
    class Value(
        val value: Any?,
        val problem: String?,
    )

    /**
     * The constants each class declares itself: in Java its constant fields, in Kotlin those of an object.
     *
     * The constants of a companion are named after the class around it, as Kotlin writes them: `q.Order.MAX`.
     */
    private val own: Map<Located, List<Constant>> =
        classes.all.associateWith { located ->
            val holds = located.isJava || located.declaration.kind == ClassKind.OBJECT
            val owner =
                if ("companion" in located.declaration.modifiers) {
                    located.qualified.substringBeforeLast('.')
                } else {
                    located.qualified
                }

            located.declaration.properties
                .filter { holds && isConstant(it) }
                .map { Constant(it, located.inside, "$owner.${it.name}") }
        }

    /** The constants at the top level of each package, which only Kotlin declares. */
    private val topLevel: Map<String, List<Constant>> =
        files
            .flatMap { file ->
                val prefix = file.packageName.ifEmpty { null }
                file.properties.filter(::isConstant).map {
                    Constant(it, Scope(file, emptyList()), listOfNotNull(prefix, it.name).joinToString("."))
                }
            }.groupBy { it.qualified.substringBeforeLast('.', "") }

    private val all = own.values.flatten() + topLevel.values.flatten()

    /** Computes the value of [expr], written in [scope]. */
    fun value(
        expr: Expr,
        scope: Scope,
    ): Value {
        val evaluation = Evaluation()
        val value = evaluation.evaluate(expr, scope)
        return Value(value, evaluation.problem)
    }

    /**
     * One computation of a value.
     *
     * It tracks the constants it is computing, to end a cycle, and keeps the first problem it meets as [problem].
     */
    private inner class Evaluation {
        private val visiting = linkedSetOf<Constant>()
        var problem: String? = null

        fun evaluate(
            expr: Expr,
            scope: Scope,
        ): Any? =
            when (expr) {
                is Expr.Literal -> expr.value
                is Expr.Template -> expr.parts.map { text(evaluate(it, scope)) ?: return null }.joinToString("")
                is Expr.Name -> constant(expr, scope)
                is Expr.Array -> expr.items.map { evaluate(it, scope) ?: return null }
                is Expr.Unary -> unary(expr, scope)
                is Expr.Binary -> binary(expr, scope)
                is Expr.ClassLiteral, is Expr.Other -> null
            }

        /**
         * Returns the value of the constant that [name] names in [scope].
         *
         * A name that finds no constant, or more than one, has no value. Neither has a constant that refers to itself;
         * that has no reason either.
         */
        private fun constant(
            name: Expr.Name,
            scope: Scope,
        ): Any? {
            val found = find(name.path, scope)
            val constant = found.singleOrNull()
            if (constant == null) {
                report(name.text, found)
                return null
            }

            if (!visiting.add(constant)) {
                return null
            }

            val value = evaluate(constant.initializer, constant.scope)
            visiting.remove(constant)
            return value?.let { declared(constant, it) }
        }

        /**
         * Returns [value] converted to the type that [constant] declares, as its compiler converts it.
         *
         * A Kotlin constant without a declared type has the type of its value. A type that is no [ConstantType], such
         * as `Integer` or an array, makes no constant; that, and a value the type does not hold, has no value.
         */
        private fun declared(
            constant: Constant,
            value: Any,
        ): Any? {
            val written = constant.property.type
            val java = constant.scope.isJava
            val type = if (written == null) ConstantType.of(value) else constantType(written, constant.scope)
            val assigned = type?.assign(value, java)
            when {
                type == null -> {
                    fail("${constant.qualified} is no constant: a constant is of a primitive type or String")
                }
                assigned == null -> {
                    fail(
                        "${constant.qualified} is declared ${type.written(java)}, which does not hold " +
                            describe(value, java),
                    )
                }
            }

            return assigned
        }

        /**
         * Returns the value of `-x` or `+x` of a number, in Java also of a `char`.
         *
         * A `byte`, `short` or `char` becomes an `int`. In Kotlin a sign before an integer literal is part of the
         * literal, see [integerLiteral].
         */
        private fun unary(
            expr: Expr.Unary,
            scope: Scope,
        ): Any? {
            val java = scope.isJava
            if (!java) {
                integerLiteral(expr)?.let { return integer(it) }
            }

            val operand = evaluate(expr.operand, scope) ?: return null
            val type = numeric(operand, java) ?: return undefined(expr, scope)
            val number = type.convert(operand)
            return if (expr.operator == "-") type.convert(type.negate(number)) else number
        }

        /**
         * Returns the value of a binary operator.
         *
         * A string and a value make a [concatenation], a Kotlin `Char` and a value a [character], and two numbers an
         * [arithmetic]. Java also concatenates a value and a string after it, `1 + "a"`, and takes a `char` as a
         * number.
         */
        private fun binary(
            expr: Expr.Binary,
            scope: Scope,
        ): Any? {
            // Both sides first: the problem of the left one is the one that is reported.
            val left = evaluate(expr.left, scope)
            val right = evaluate(expr.right, scope)
            if (left == null || right == null) {
                return null
            }

            val javaText = scope.isJava && right is String
            val value =
                when {
                    left is String || javaText -> concatenation(expr.operator, left, right)
                    left is Char && !scope.isJava -> character(expr.operator, left, right)
                    else -> return arithmetic(expr, left, right, scope)
                }

            return value ?: undefined(expr, scope)
        }

        /**
         * Returns the value of the numbers [left] and [right] under the operator of [expr].
         *
         * It is computed in the larger of their types, at least `Int`. A whole number divided by 0 has no value.
         */
        private fun arithmetic(
            expr: Expr.Binary,
            left: Any,
            right: Any,
            scope: Scope,
        ): Any? {
            val a = numeric(left, scope.isJava) ?: return undefined(expr, scope)
            val b = numeric(right, scope.isJava) ?: return undefined(expr, scope)
            val type = maxOf(a, b)
            val divisor = type.convert(right)
            val divides = type.integral && expr.operator in DIVISIONS
            if (divides && divisor.toLong() == 0L) {
                return fail("${expr.text} divides by zero")
            }

            return type.convert(type.apply(expr.operator, type.convert(left), divisor))
        }

        /** Fails [expr] because its operator does not apply to its operands. */
        private fun undefined(
            expr: Expr,
            scope: Scope,
        ): Any? = fail("${scope.dialect.language} computes no value of ${expr.text}")

        /**
         * Records [problem] as why the value is absent, unless an earlier problem was recorded; always returns null.
         *
         * Inside the value of another constant, the problem names that constant.
         */
        private fun fail(problem: String): Any? {
            val within = visiting.lastOrNull()?.let { " (in the value of ${it.qualified})" }.orEmpty()
            this.problem = this.problem ?: (problem + within)
            return null
        }

        /**
         * Records why the name [text] found no single constant, when the sources tell why.
         *
         * That is when it names two constants, when one constant is declared twice, or when the sources declare a
         * constant of the name that is out of scope here. A name the sources do not declare at all records nothing.
         */
        private fun report(
            text: String,
            found: List<Constant>,
        ) {
            val names = found.map { it.qualified }.distinct()
            val declared = all.map { it.qualified }.filter { it == text || it.endsWith(".$text") }.distinct()
            val elsewhere = declared.joinToString(AND)
            val problem =
                when {
                    names.size > 1 -> "$text is ambiguous: ${names.joinToString(AND)}"
                    names.isNotEmpty() -> "$text is declared more than once, as ${names.single()}"
                    declared.isNotEmpty() -> "$text is not in scope, though the sources declare $elsewhere"
                    else -> return
                }

            fail(problem)
        }
    }

    /**
     * Returns the constants [path] names in [scope], as the compiler of its language finds them.
     *
     * More than one means the name is ambiguous.
     */
    private fun find(
        path: List<String>,
        scope: Scope,
    ): List<Constant> {
        val name = path.last()
        if (path.size > 1) {
            return qualified(path.dropLast(1), name, scope)
        }

        val levels = if (scope.isJava) javaLevels(name, scope) else kotlinLevels(name, scope)
        return levels.map { it().distinct() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    }

    /**
     * Returns the constants a qualified name such as `Limits.MAX` or `q.Limits.MAX` finds.
     *
     * That is a constant of a class, or in Kotlin one at the top level of a package.
     */
    private fun qualified(
        owner: List<String>,
        name: String,
        scope: Scope,
    ): List<Constant> {
        val located = classes.find(owner, scope)
        return when {
            located == null && scope.isJava -> emptyList()
            located == null -> topLevel[owner.joinToString(".")].named(name)
            scope.isJava -> javaMember(located, name)
            else -> statics(located).named(name)
        }
    }

    private fun kotlinLevels(
        name: String,
        scope: Scope,
    ): Sequence<() -> List<Constant>> {
        val imports = scope.file.imports
        val single = imports.filter { !it.all && it.name == name }.map { it.path }
        val onDemand = imports.filter { it.all }.map { it.path }
        val inClasses =
            scope.classes
                .asReversed()
                .asSequence()
                .map { { kotlinMember(classes.of(it), name) } }
        return inClasses +
            sequenceOf(
                { single.flatMap(::kotlinImport) },
                { topLevel[scope.file.packageName].named(name) },
                { onDemand.flatMap { topLevel[it].named(name) + javaStatics(classes.qualified(it)).named(name) } },
            )
    }

    /**
     * Returns the places Java looks for the field [name], in order.
     *
     * After the classes around the name, only `import static` brings a field: one by its name before those with `*`.
     */
    private fun javaLevels(
        name: String,
        scope: Scope,
    ): Sequence<() -> List<Constant>> {
        val imports = scope.file.imports.filter { it.static }
        val single = imports.filter { !it.all && it.name == name }.map { it.path.substringBeforeLast('.') }
        val onDemand = imports.filter { it.all }.map { it.path }
        val inClasses =
            scope.classes
                .asReversed()
                .asSequence()
                .map { { javaMember(classes.of(it), name) } }
        return inClasses + sequenceOf({ javaMembers(single, name) }, { javaMembers(onDemand, name) })
    }

    /**
     * Returns the field [name] of each class of [owners], given by qualified names.
     *
     * A class the sources do not declare has none.
     */
    private fun javaMembers(
        owners: List<String>,
        name: String,
    ): List<Constant> = owners.mapNotNull(classes::qualified).flatMap { javaMember(it, name) }

    /**
     * Returns the constant [name] that the body of [located] sees in Kotlin.
     *
     * That is one of its companion, or of itself as an object, or else of the nearest superclass that has it. The
     * companion of an interface is not inherited.
     */
    private fun kotlinMember(
        located: Located,
        name: String,
    ): List<Constant> =
        classes
            .lineage(located, java = false)
            .asSequence()
            .map { statics(it).named(name) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

    /**
     * Returns the field [name] of [located] in Java: its own, or else the ones it inherits from its supertypes.
     *
     * Two inherited from different supertypes are ambiguous.
     */
    private fun javaMember(
        located: Located,
        name: String,
        seen: MutableSet<Located> = mutableSetOf(),
    ): List<Constant> {
        if (!seen.add(located)) {
            return emptyList()
        }

        return statics(located).named(name).ifEmpty {
            classes.supertypes(located).flatMap { javaMember(it, name, seen) }.distinct()
        }
    }

    /**
     * Returns the constants that `import q.Limits.MAX` or `import q.MAX` brings in Kotlin.
     *
     * That is a constant of an object or of a Java class, or one at the top level. A constant of a companion is not
     * imported by the name of its class: that takes `q.Limits.Companion.MAX`.
     */
    private fun kotlinImport(path: String): List<Constant> {
        val name = path.substringAfterLast('.')
        val owner = path.substringBeforeLast('.', "")
        val located = classes.qualified(owner) ?: return topLevel[owner].named(name)
        val importable = located.isJava || located.declaration.kind == ClassKind.OBJECT
        return own.getValue(located).takeIf { importable }.named(name)
    }

    /** Returns the constants of a Java class, which Kotlin imports with `*`; none for a Kotlin class or object. */
    private fun javaStatics(located: Located?): List<Constant> =
        located?.takeIf { it.isJava }?.let(own::getValue).orEmpty()

    /** Returns the constants a qualified name finds in [located]: its own, and those of its companion. */
    private fun statics(located: Located): List<Constant> =
        own.getValue(located) + located.companion?.let { own.getValue(classes.of(it)) }.orEmpty()

    private fun List<Constant>?.named(name: String): List<Constant> = orEmpty().filter { it.name == name }

    /**
     * Whether [property] is a constant with a value.
     *
     * The Java parser marks a constant field with `const` as well.
     */
    private fun isConstant(property: PropertyDecl): Boolean =
        "const" in property.modifiers && property.initializer != null

    /**
     * Returns the constant type that [type] names in [scope], as the imports of its file find it.
     *
     * That is a primitive type or `String`; null for any other type, such as a class of the sources, `Integer` or an
     * array.
     */
    private fun constantType(
        type: TypeRef,
        scope: Scope,
    ): ConstantType? {
        val path = type.name.split('.')
        if (classes.named(path, scope) != null) {
            return null
        }

        val types = scope.dialect.constantTypes
        return types[classes.outside(path, scope, types.keys)]
    }

    /**
     * Returns the value of an integer literal without `L`, with any signs before it; null for any other expression.
     *
     * Kotlin takes the sign as part of the literal, which it types by its value, so `-2147483648` is an `Int` and
     * `-(-2147483648)` a `Long`.
     */
    private fun integerLiteral(expr: Expr): Long? =
        when (expr) {
            is Expr.Literal -> {
                if (expr.text.endsWith('L')) {
                    null
                } else {
                    (expr.value as? Int)?.toLong()
                        ?: expr.value as? Long
                }
            }
            is Expr.Unary -> {
                integerLiteral(expr.operand)?.let { if (expr.operator == "-") -it else it }
            }
            else -> {
                null
            }
        }

    /** Returns [value] as an [Int] when one holds it, else as a [Long]. */
    private fun integer(value: Long): Number = if (value.toInt().toLong() == value) value.toInt() else value

    /** Returns the arithmetic type of [value]: of a number, or in Java of a `char`; null for any other value. */
    private fun numeric(
        value: Any,
        java: Boolean,
    ): Numeric? {
        val type = ConstantType.of(value)
        return if (type == ConstantType.CHAR && !java) null else NUMERIC[type]
    }

    /** Returns [left] and [right] as one text for `+`; null for another operator, or for an array, which has none. */
    private fun concatenation(
        operator: String,
        left: Any,
        right: Any,
    ): String? {
        val first = text(left) ?: return null
        val second = text(right) ?: return null
        return "$first$second".takeIf { operator == "+" }
    }

    /** Returns a Kotlin `Char` plus or minus an `Int`, or minus a `Char`; null for anything else. */
    private fun character(
        operator: String,
        left: Char,
        right: Any,
    ): Any? =
        when {
            right is Int && operator == "+" -> left + right
            right is Int && operator == "-" -> left - right
            right is Char && operator == "-" -> left - right
            else -> null
        }

    /** Returns [value] as a finding names it, with its type: `the Long 2`, or `an array`. */
    private fun describe(
        value: Any,
        java: Boolean,
    ): String = ConstantType.of(value)?.let { "the ${it.written(java)} ${text(value)}" } ?: "an array"

    /** Returns [value] as a string shows it, the same in Kotlin and Java; null for an array, which has no text. */
    private fun text(value: Any?): String? = value?.takeUnless { it is List<*> }?.toString()

    /**
     * The types that arithmetic computes in, smallest first; two operands go to the larger of their types.
     *
     * A whole type computes in [Long] and a floating-point one in [Double], and [convert] rounds the result to the type
     * as the JVM does. For a [Float] this gives the same result as arithmetic in `float`, as a `double` has more than
     * twice its precision.
     */
    private enum class Numeric(
        val integral: Boolean,
        private val to: (Number) -> Number,
    ) {
        INT(true, Number::toInt),
        LONG(true, Number::toLong),
        FLOAT(false, Number::toFloat),
        DOUBLE(false, Number::toDouble),
        ;

        /** Returns [value], a number or a `char`, as this type. */
        fun convert(value: Any): Number = to((value as? Char)?.code ?: value as Number)

        fun negate(number: Number): Number = if (integral) -number.toLong() else -number.toDouble()

        fun apply(
            operator: String,
            a: Number,
            b: Number,
        ): Number =
            if (integral) {
                WHOLE.getValue(operator)(a.toLong(), b.toLong())
            } else {
                FRACTION.getValue(operator)(a.toDouble(), b.toDouble())
            }
    }

    private companion object {
        const val AND = " and "
        val DIVISIONS = setOf("/", "%")

        /** The arithmetic type of each numeric constant type. */
        private val NUMERIC =
            mapOf(
                ConstantType.BYTE to Numeric.INT,
                ConstantType.SHORT to Numeric.INT,
                ConstantType.CHAR to Numeric.INT,
                ConstantType.INT to Numeric.INT,
                ConstantType.LONG to Numeric.LONG,
                ConstantType.FLOAT to Numeric.FLOAT,
                ConstantType.DOUBLE to Numeric.DOUBLE,
            )

        /** The operators on whole numbers, computed as `long`; overflow wraps around once converted to the type. */
        val WHOLE: Map<String, (Long, Long) -> Long> =
            mapOf("+" to Long::plus, "-" to Long::minus, "*" to Long::times, "/" to Long::div, "%" to Long::rem)

        /** The operators on floating-point numbers, computed as `double`. */
        val FRACTION: Map<String, (Double, Double) -> Double> =
            mapOf(
                "+" to Double::plus,
                "-" to Double::minus,
                "*" to Double::times,
                "/" to Double::div,
                "%" to Double::rem,
            )
    }
}
