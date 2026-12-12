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
 * The values of expressions in annotation arguments, as the compiler would compute them: literals, the constants of
 * the sources, and `+`, `-`, `*`, `/` and `%` over those. A constant is a Kotlin `const val`, at the top level or in
 * an object, or a Java field that is `static final` or of an interface, of a [ConstantType].
 *
 * A value has the type its language gives it, and is computed with the arithmetic of the JVM in that type: an `Int`
 * overflows as one, `7 / 2` is `3`, `0.1 + 0.2` is `0.30000000000000004`, and a `Double` in a string is written as
 * Java writes it, `1.0`. Java promotes a `char`, `byte` or `short` to `int` and converts the value of a field to its
 * declared type, so `char C = 65` is `'A'`; Kotlin adds an `Int` to a `Char` and takes a sign before an integer
 * literal as part of it, so `-2147483648` is an `Int`. An expression the compiler computes no value of has none here
 * either, with the reason: a whole number divided by 0, or an operator its operands do not have.
 *
 * A name is found as the compiler of the language it is written in finds it, from its [Scope] (docs/annotations.md).
 * In Kotlin: a constant of the class it is written in, of its companion or of an enclosing object or companion, also
 * one of the companion of a superclass; then one imported by its name; then one at the top level of the same package;
 * then one of a package imported with `*`. In Java: a field of the class it is written in or of an enclosing class,
 * also one it inherits; then one imported by `import static` by its name; then one imported with `*`. A qualified
 * name, `Limits.MAX`, names a class the same way. The value of a constant is computed in its own scope.
 */
internal class Constants(
    files: List<SourceFile>,
    val classes: Classes,
) {
    /** A constant of the sources, its value computed in [scope]; [qualified] names it with its package and class. */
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

    /** The value of an expression, or else why it has none, when a name says why: null when it does not. */
    class Value(
        val value: Any?,
        val problem: String?,
    )

    /** The constants each class declares itself: in Java its constant fields, in Kotlin those of an object. */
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

    /** The value of [expr], written in [scope]: of a [ConstantType], or a [List] of an array. */
    fun value(
        expr: Expr,
        scope: Scope,
    ): Value {
        val evaluation = Evaluation()
        val value = evaluation.evaluate(expr, scope)
        return Value(value, evaluation.problem)
    }

    /** One computation of a value: the constants it is computing, to end a cycle, and the first problem it met. */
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

        /** The value of the constant [name] names in [scope]; a constant that refers to itself has none. */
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
         * [value] as the type [constant] declares, converted as its compiler converts it; a Kotlin constant without
         * one has the type of its value. A type that is no [ConstantType], such as `Integer` or an array, makes no
         * constant.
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

        /** `-x` or `+x` of a number, in Java also of a `char`; a `Byte`, `Short` or `char` becomes an `int`. */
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
         * `+` of a string and a value, the string on the left, or in Java on either side; or arithmetic of two numbers
         * in the larger of their types, at least `Int`. In Kotlin a `Char` adds or subtracts an `Int`, or subtracts a
         * `Char`; Java takes a `char` as a number. A whole number divided by 0 has no value.
         */
        private fun binary(
            expr: Expr.Binary,
            scope: Scope,
        ): Any? {
            val java = scope.isJava
            val left = evaluate(expr.left, scope)
            val right = evaluate(expr.right, scope)
            if (left == null || right == null) {
                return null
            }

            // Java also concatenates a value and a string after it, `1 + "a"`.
            val javaText = java && right is String
            if (left is String || javaText) {
                val text = text(right)?.let { "$left$it" }
                return text.takeIf { expr.operator == "+" } ?: undefined(expr, scope)
            }

            if (!java && left is Char) {
                return character(expr.operator, left, right) ?: undefined(expr, scope)
            }

            val a = numeric(left, java) ?: return undefined(expr, scope)
            val b = numeric(right, java) ?: return undefined(expr, scope)
            val type = maxOf(a, b)
            val divisor = type.convert(right)
            val divides = type.integral && expr.operator in DIVISIONS
            if (divides && divisor.toLong() == 0L) {
                return fail("${expr.text} divides by zero")
            }

            return type.convert(type.apply(expr.operator, type.convert(left), divisor))
        }

        /** No value for [expr], as its operator does not apply to its operands. */
        private fun undefined(
            expr: Expr,
            scope: Scope,
        ): Any? = fail("${scope.dialect.language} computes no value of ${expr.text}")

        /** Notes [problem] as why the value is absent, when no other problem was first; returns no value. */
        private fun fail(problem: String): Any? {
            val within = visiting.lastOrNull()?.let { " (in the value of ${it.qualified})" }.orEmpty()
            this.problem = this.problem ?: (problem + within)
            return null
        }

        /** Why [text] has no value, when the sources say why: it names two constants, or one out of scope. */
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

    /** The constants [path] names in [scope], as the compiler of its language finds them; two are ambiguous. */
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

    /** `Limits.MAX` or `q.Limits.MAX`: a constant of a class, or in Kotlin one at the top level of a package. */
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

    /** In Java only `import static` brings a field: one by its name before those with `*`. */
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

    /** The field [name] of each class of [owners], qualified names; none of a class the sources do not declare. */
    private fun javaMembers(
        owners: List<String>,
        name: String,
    ): List<Constant> = owners.mapNotNull(classes::qualified).flatMap { javaMember(it, name) }

    /**
     * The constant [name] of the body of [located] in Kotlin: of its companion, or of itself as an object, or else of
     * the nearest superclass that has it. The companion of an interface is not inherited.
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
     * The field [name] of [located] in Java: its own, or else the ones it inherits from its supertypes; two inherited
     * from different supertypes are ambiguous.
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
     * What `import q.Limits.MAX` or `import q.MAX` brings in Kotlin: a constant of an object or of a Java class, or one
     * at the top level. Not one of a companion by the name of its class: that takes `q.Limits.Companion.MAX`.
     */
    private fun kotlinImport(path: String): List<Constant> {
        val name = path.substringAfterLast('.')
        val owner = path.substringBeforeLast('.', "")
        val located = classes.qualified(owner) ?: return topLevel[owner].named(name)
        val importable = located.isJava || located.declaration.kind == ClassKind.OBJECT
        return own.getValue(located).takeIf { importable }.named(name)
    }

    /** The constants of a Java class, which Kotlin imports with `*`; none of a Kotlin class or object. */
    private fun javaStatics(located: Located?): List<Constant> =
        located?.takeIf { it.isJava }?.let(own::getValue).orEmpty()

    /** The constants a qualified name finds in [located]: its own, and those of its companion. */
    private fun statics(located: Located): List<Constant> =
        own.getValue(located) + located.companion?.let { own.getValue(classes.of(it)) }.orEmpty()

    private fun List<Constant>?.named(name: String): List<Constant> = orEmpty().filter { it.name == name }

    /** Whether [property] is a constant with a value. */
    private fun isConstant(property: PropertyDecl): Boolean =
        "const" in property.modifiers && property.initializer != null

    /**
     * The constant type [type] names in [scope]: a primitive type or `String`, as the imports of its file find it; null
     * for any other, such as a class of the sources, `Integer` or an array.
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
     * The value of an integer literal without `L`, or of a sign before one: Kotlin takes the sign as part of the
     * literal, which it types by its value, so `-2147483648` is an `Int` and `-(-2147483648)` a `Long`.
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

    /** [value] as an [Int] when one holds it, else as a [Long]. */
    private fun integer(value: Long): Number = if (value.toInt().toLong() == value) value.toInt() else value

    /** The arithmetic type of [value]: of a number, or in Java of a `char`; null for any other value. */
    private fun numeric(
        value: Any,
        java: Boolean,
    ): Numeric? {
        val type = ConstantType.of(value)
        return if (type == ConstantType.CHAR && !java) null else NUMERIC[type]
    }

    /** `Kotlin`'s `Char` adds or subtracts an `Int`, or subtracts a `Char`; null for anything else. */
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

    /** [value] as a finding names it, with its type: `the Long 2`, or `an array`. */
    private fun describe(
        value: Any,
        java: Boolean,
    ): String = ConstantType.of(value)?.let { "the ${it.written(java)} ${text(value)}" } ?: "an array"

    /** [value] as a string shows it, the same in Kotlin and Java; null for an array, which has no constant text. */
    private fun text(value: Any?): String? = value?.takeUnless { it is List<*> }?.toString()

    /**
     * The types arithmetic computes in, smallest first: two operands go to the larger of theirs. A whole type computes
     * in [Long] and a floating-point one in [Double], and [convert] rounds the result to the type as the JVM does:
     * for a [Float] this gives the same result as arithmetic in `float`, which a `double` holds twice over.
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

        /** [value], a number or a `char`, as this type. */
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

        /** The arithmetic types of the types of constants that are numbers. */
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

        /** The operators on whole numbers, which the JVM computes as `long`: overflow wraps around. */
        val WHOLE: Map<String, (Long, Long) -> Long> =
            mapOf("+" to Long::plus, "-" to Long::minus, "*" to Long::times, "/" to Long::div, "%" to Long::rem)

        /** The operators on floating-point numbers, which the JVM computes as `double`. */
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
