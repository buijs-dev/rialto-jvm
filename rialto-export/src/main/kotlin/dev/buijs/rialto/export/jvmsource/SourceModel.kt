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
 * A Kotlin or Java source file, read as far as an export needs it: its package, its imports, and its declarations
 * of classes and properties. Functions, bodies of functions and initializers other than constant ones are read past.
 *
 * @property modules the modules of its Java module imports, `import module a.b;`, which bring every type of the
 *   packages a module exports
 * @property aliases its Kotlin type aliases at the top level, which hide a class as a name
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
 * A Kotlin type alias, `typealias Code = String`, read as far as its name: the type it stands for is read past.
 *
 * @property private whether it is `private`: at the top level, known in its own file only
 */
internal data class AliasDecl(
    val name: String,
    val private: Boolean = false,
)

/**
 * `import a.b.C`, `import a.b.C as D` or `import a.b.*`; in Java also `import static a.b.C.D` and `import static
 * a.b.C.*`, which can hide a name as well.
 *
 * @property path the imported name, `a.b.C`, or for [all] the package `a.b`
 * @property alias the name after `as`
 * @property all whether the import is of every name of [path]
 * @property static whether it is a Java `import static`, the only Java import that brings a field
 */
internal data class Import(
    val path: String,
    val alias: String? = null,
    val all: Boolean = false,
    val static: Boolean = false,
) {
    /** The name the import brings in, for an import of one name. */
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
 * A class, interface, object or record declaration.
 *
 * @property line the line of its keyword, `class`, `interface`, `object`, `enum` or `record`
 * @property doc its documentation comment, as written
 * @property constructor the parameters of its primary constructor, or the components of a record; null without one
 * @property entries the entries of an `enum class` or the constants of a Java `enum`, in declaration order
 * @property classes the classes declared in its body
 * @property properties the properties declared in its body
 * @property typeParameters the names of its type parameters, `<T, U>`, which hide a class as a name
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
    /** [this] and every class nested in it, each before the classes in its body. */
    fun withNested(): List<ClassDecl> = listOf(this) + classes.flatMap { it.withNested() }
}

/**
 * A property, `val` or `var`, declared at the top level or in a body; in Java a constant field, or a method with a
 * body that takes no parameters and returns a value, with that value when its body only returns it.
 *
 * @property initializer its value after `=`, or the value its getter or method returns; null without one
 * @property type its type as written after its name, or the return type of a method; null without one, as when
 *   Kotlin infers it or a getter declares it
 */
internal data class PropertyDecl(
    val name: String,
    val line: Int,
    val modifiers: Set<String>,
    val initializer: Expr?,
    val type: TypeRef?,
)

/**
 * A parameter of a primary constructor, or a component of a record; its default value is read past.
 *
 * @property vararg whether it is a Kotlin `vararg`, whose [type] is that of one element; the type of a Java `T...`
 *   is the array `T[]`
 * @property property whether it declares a property: in Kotlin with `val` or `var`, in Java always
 * @property doc the documentation comment right before it, as written; null without one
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
 * An annotation, such as `@Length(max = 80)`.
 *
 * @property name the name as written, qualified or not; a use-site target, such as `param:`, is left out
 */
internal data class Annotation(
    val name: String,
    val line: Int,
    val arguments: List<Argument>,
)

/**
 * An argument of an annotation.
 *
 * @property name the parameter it is passed for: null in Kotlin for one passed by position; in Java `value`, the
 *   name of the one parameter that may be passed by position
 * @property spread whether Kotlin's spread operator, `*`, passes the array [value] as the elements of a vararg
 */
internal data class Argument(
    val name: String?,
    val value: Expr,
    val spread: Boolean = false,
)

/**
 * A type as written: `String`, `java.time.LocalDate`, `Map<String, List<Int>?>`. A star projection or a Java
 * wildcard `?` is the type `*`; a function type is one type, named as written, and so is a Java array: `byte[]`.
 *
 * @property arguments the type arguments of the last part of [name]
 * @property outerArguments the type arguments of a part before the last, by its position in [name]: those of an
 *   inner class of a generic class, `Holder<String>.Item`
 */
internal data class TypeRef(
    val name: String,
    val arguments: List<TypeRef> = emptyList(),
    val nullable: Boolean = false,
    val outerArguments: Map<Int, List<TypeRef>> = emptyMap(),
) {
    val simpleName: String
        get() = name.substringAfterLast('.')

    /** The type without spaces, as findings show it: `Map<String,Thread>`, `Holder<String>.Item`. */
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
 * @property text the expression as written, without line breaks
 */
internal sealed interface Expr {
    val text: String

    /**
     * A literal value: a [String], [Char], [Boolean], or null; a number of the type its language gives it as written,
     * an [Int], [Long], [Float] or [Double].
     */
    data class Literal(
        val value: Any?,
        override val text: String,
    ) : Expr

    /** A string with templates: its [parts], text as [Literal] and each template as its expression. */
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

    /** An array: `["a", "b"]`, `arrayOf("a", "b")` or `{"a", "b"}`. */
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
