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

package dev.buijs.rialto.export.jvmsource

import java.nio.file.Path

/** The language of a [SourceFile]. */
internal enum class SourceLanguage {
    KOTLIN,
    JAVA,
}

/**
 * A Kotlin or Java source file, read as far as an export needs it: its package, imports, classes and properties.
 *
 * Functions and the bodies of functions are read past, except that a Java method without parameters becomes a
 * [PropertyDecl]. An initializer that is no simple constant expression is kept only as [Expr.Other].
 *
 * @property properties its top-level properties; always empty for Java
 * @property modules the modules of its Java module imports, `import module a.b;`, which bring in every type of the
 *   packages a module exports
 * @property aliases its top-level Kotlin type aliases, whose names can shadow a class
 */
internal data class SourceFile(
    val path: Path,
    val language: SourceLanguage,
    val packageName: String,
    val imports: List<Import>,
    val classes: List<ClassDecl>,
    val properties: List<PropertyDecl>,
    val modules: List<String> = emptyList(),
    val aliases: List<AliasDecl> = emptyList(),
)

/**
 * A Kotlin type alias, `typealias Code = String`; only its name is kept, not the type it stands for.
 *
 * @property private whether it is `private`, which at the top level makes it visible in its own file only
 */
internal data class AliasDecl(
    val name: String,
    val private: Boolean = false,
)

/**
 * An import: `import a.b.C`, `import a.b.C as D` or `import a.b.*`.
 *
 * In Java also `import static a.b.C.D` and `import static a.b.C.*`, whose names can shadow others as well.
 *
 * @property path the imported name, `a.b.C`, or for [all] the package or class `a.b`
 * @property alias the name after `as`; Kotlin only
 * @property all whether it imports every name in [path] (`.*`)
 * @property static whether it is a Java `import static`, the only Java import that brings in a field
 */
internal data class Import(
    val path: String,
    val alias: String? = null,
    val all: Boolean = false,
    val static: Boolean = false,
) {
    /** The simple name the import brings in; only meaningful when [all] is false. */
    val name: String
        get() = alias ?: path.substringAfterLast('.')
}

internal enum class ClassKind {
    CLASS,
    INTERFACE,
    OBJECT,

    /** A Java `record`: its components are its [ClassDecl.constructor]. */
    RECORD,
}

/**
 * A class, interface, object, enum, record or annotation declaration.
 *
 * A Kotlin `enum class` or `annotation class` keeps `enum` or `annotation` among its [modifiers]; the Java parser adds
 * them for a Java `enum` (kind [ClassKind.CLASS]) and an `@interface` (kind [ClassKind.INTERFACE]).
 *
 * @property line the line of its keyword: `class`, `interface`, `object`, or in Java `enum` or `record`
 * @property doc its documentation comment, as written; null without one
 * @property constructor the parameters of its primary constructor, or the components of a record; null without one
 * @property entries the entries of an `enum class` or the constants of a Java `enum`, in declaration order
 * @property classes the classes declared in its body
 * @property properties the properties declared in its body
 * @property typeParameters the names of its type parameters, `<T, U>`, which can shadow a class name
 * @property aliases the Kotlin type aliases declared in its body
 */
internal data class ClassDecl(
    val kind: ClassKind,
    val name: String,
    val line: Int,
    val modifiers: Set<String>,
    val annotations: List<Annotation>,
    val doc: String?,
    val constructor: List<Parameter>?,
    val supertypes: List<TypeRef>,
    val entries: List<String>,
    val classes: List<ClassDecl>,
    val properties: List<PropertyDecl>,
    val typeParameters: List<String> = emptyList(),
    val aliases: List<AliasDecl> = emptyList(),
) {
    /** Returns this class and every class nested in it, depth first, each before the classes in its body. */
    fun withNested(): List<ClassDecl> = listOf(this) + classes.flatMap { it.withNested() }
}

/**
 * A property: a Kotlin `val` or `var`, or a Java constant field or parameterless method.
 *
 * In Java, a constant is a `static final` field or any field of an interface, and gets the modifier `const`. A Java
 * method with a body that takes no parameters and does not return `void` counts as a property, like a Kotlin getter.
 *
 * @property initializer its value after `=`, or the value its getter (`get() = …`) or Java method returns when the
 *   body is only `return …;`; null otherwise
 * @property type its type as written after its name, or the return type of a method; null when Kotlin infers it or
 *   only a getter declares it
 */
internal data class PropertyDecl(
    val name: String,
    val line: Int,
    val modifiers: Set<String>,
    val initializer: Expr?,
    val type: TypeRef?,
)

/**
 * A parameter of a primary constructor, or a component of a record; its default value is not kept.
 *
 * @property vararg whether it is a Kotlin `vararg`, whose [type] is that of one element; a Java `T...` component has
 *   the array type `T[]` instead and is never `vararg`
 * @property property whether it declares a property: in Kotlin with `val` or `var`, in Java always
 * @property doc the documentation comment right before it, as written; null without one (always null in Java)
 */
internal data class Parameter(
    val name: String,
    val line: Int,
    val type: TypeRef,
    val annotations: List<Annotation>,
    val vararg: Boolean = false,
    val property: Boolean = true,
    val doc: String? = null,
)

/**
 * An annotation, such as `@Length(maxLength = 80)`.
 *
 * @property name the name as written, qualified or not, without a use-site target such as `param:`
 */
internal data class Annotation(
    val name: String,
    val line: Int,
    val arguments: List<Argument>,
)

/**
 * An argument of an annotation.
 *
 * @property name the parameter it is passed for; in Kotlin null when passed by position, in Java `value` then, the
 *   only parameter Java lets one pass without a name
 * @property spread whether Kotlin's spread operator, `*`, passes the array [value] as the elements of a vararg
 */
internal data class Argument(
    val name: String?,
    val value: Expr,
    val spread: Boolean = false,
)

/**
 * A type as written: `String`, `java.time.LocalDate`, `Map<String, List<Int>?>`.
 *
 * A star projection or a bare Java wildcard `?` is the type `*`; a bounded wildcard, `? extends T` or `? super T`, is
 * its bound `T`. A function type is one type with its whole signature as [name], such as `(Int,String)->Unit`, and a
 * Java array is one type too: `byte[]`.
 *
 * @property arguments the type arguments of the last part of [name]
 * @property outerArguments the type arguments of a part before the last, by its index among the dotted parts of
 *   [name]: those of an inner class of a generic class, `Holder<String>.Item`
 */
internal data class TypeRef(
    val name: String,
    val arguments: List<TypeRef> = emptyList(),
    val nullable: Boolean = false,
    val outerArguments: Map<Int, List<TypeRef>> = emptyMap(),
) {
    val simpleName: String
        get() = name.substringAfterLast('.')

    /** Returns the type without spaces, as findings show it: `Map<String,Thread>`, `Holder<String>.Item`. */
    override fun toString(): String {
        val parts = name.split('.').mapIndexed { at, part -> part + listed(outerArguments[at].orEmpty()) }
        val written = if (outerArguments.isEmpty()) name else parts.joinToString(".")
        return written + listed(arguments) + if (nullable) "?" else ""
    }

    private fun listed(types: List<TypeRef>): String = if (types.isEmpty()) "" else types.joinToString(",", "<", ">")
}

/**
 * An expression, as far as an annotation argument or a constant needs one; any other expression is [Other].
 *
 * @property text the expression's tokens as written, joined without white space except one space between two
 *   adjacent names or literals; a multi-line string literal keeps its own line breaks
 */
internal sealed interface Expr {
    val text: String

    /**
     * A literal value: a [String], [Char], [Boolean] or null, or a number.
     *
     * A number has the type its language gives the literal as written: an [Int], [Long], [Float] or [Double].
     */
    data class Literal(
        val value: Any?,
        override val text: String,
    ) : Expr

    /** A Kotlin string with templates: its [parts], each text as a [Literal] and each template as its expression. */
    data class Template(
        val parts: List<Expr>,
        override val text: String,
    ) : Expr

    /** A name, simple or qualified: `MAX`, `Limits.CODE`, `Phase.DECODE`. */
    data class Name(
        val path: List<String>,
        override val text: String,
    ) : Expr

    /** A class literal, `Shipment::class` or `Shipment.class`. */
    data class ClassLiteral(
        val path: List<String>,
        override val text: String,
    ) : Expr

    /** An array: `["a", "b"]`, `arrayOf("a", "b")` (or `intArrayOf`, ...) or Java's `{"a", "b"}`. */
    data class Array(
        val items: List<Expr>,
        override val text: String,
    ) : Expr

    data class Unary(
        val operator: String,
        val operand: Expr,
        override val text: String,
    ) : Expr

    data class Binary(
        val operator: String,
        val left: Expr,
        val right: Expr,
        override val text: String,
    ) : Expr

    /** Any other expression, such as a call. */
    data class Other(
        override val text: String,
    ) : Expr
}
