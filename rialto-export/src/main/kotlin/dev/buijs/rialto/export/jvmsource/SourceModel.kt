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
 * A Kotlin or Java source file, with only the declarations that an export needs.
 *
 * Functions are left out, except that some Java methods count as a property (see [PropertyDecl]). An initializer that
 * is not a simple constant expression is kept only as [Expr.Other].
 *
 * @property properties the top-level properties, always empty for Java
 * @property modules the modules named by Java module imports such as `import module a.b;`, which import every type in
 *   the packages that a module exports
 * @property aliases the top-level Kotlin type aliases, whose names can shadow a class
 * @property inCode the annotations inside the code of top-level functions and properties, always empty for Java (see
 *   [ClassDecl.inCode])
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
    val inCode: List<Annotation> = emptyList(),
)

/**
 * A Kotlin type alias, such as `typealias Code = String`.
 *
 * Only the name is kept, not the type it stands for.
 *
 * @property private whether the alias is `private`, which at the top level makes it visible only in its own file
 */
internal data class AliasDecl(
    val name: String,
    val private: Boolean = false,
)

/**
 * An import of one name or of all names in a package or class.
 *
 * - Kotlin has `import a.b.C`, `import a.b.C as D` and `import a.b.*`.
 * - Java has `import a.b.C`, `import a.b.*`, `import static a.b.C.D` and `import static a.b.C.*`. A statically imported
 *   name can shadow another name too.
 *
 * @property path the imported name, such as `a.b.C`, or the package or class before the `.*` when [all] is true
 * @property alias the name after `as`, or null without one and always in Java
 * @property all whether the import ends in `.*` and so brings in every name in [path]
 * @property static whether this is a Java `import static`, the only Java import that can bring in a field
 */
internal data class Import(
    val path: String,
    val alias: String? = null,
    val all: Boolean = false,
    val static: Boolean = false,
) {
    /** The simple name that the import brings in. It has no meaning when [all] is true. */
    val name: String
        get() = alias ?: path.substringAfterLast('.')
}

internal enum class ClassKind {
    CLASS,
    INTERFACE,
    OBJECT,

    /** A Java `record`, whose components are in [ClassDecl.constructor]. */
    RECORD,
}

/**
 * A declaration of a class, interface, object, enum, record or annotation.
 *
 * **Enums.** A Kotlin `enum class` and a Java `enum` both have the kind [ClassKind.CLASS] and `enum` among their
 * [modifiers].
 *
 * **Annotations.** A Kotlin `annotation class` has the kind [ClassKind.CLASS] and a Java `@interface` the kind
 * [ClassKind.INTERFACE]. Both have `annotation` among their [modifiers].
 *
 * **Skipped code.** The parsers do not read declarations inside code, such as a class in a function. They only note the
 * annotations there, in [inCode].
 *
 * @property line the line of the keyword, such as `class`, `object` or `record`
 * @property doc the documentation comment as written, or null without one
 * @property constructor the parameters of the primary constructor or the components of a record, or null without either
 * @property entries the entries of a Kotlin `enum class` or the constants of a Java `enum`, in declaration order
 * @property classes the classes declared directly in the body
 * @property properties the properties declared directly in the body
 * @property typeParameters the names of the type parameters, such as `T` and `U` in `<T, U>`, which can shadow a class
 * @property aliases the Kotlin type aliases declared in the body
 * @property superclass the supertype whose constructor the class header calls, as in `: Base(id)`, or null when the
 *   header calls none and always in Java
 * @property inCode the annotations inside the skipped code of this class, each with only its name and line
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
    val superclass: TypeRef? = null,
    val inCode: List<Annotation> = emptyList(),
) {
    /**
     * Returns this class and all classes nested in it, at any depth. Each class comes before the classes in its body.
     */
    fun withNested(): List<ClassDecl> = listOf(this) + classes.flatMap { it.withNested() }
}

/**
 * A Kotlin `val` or `var`, or a Java constant or method that counts as a property.
 *
 * **Java constants.** A constant is a field that is `static final` or that is declared in an interface. It gets the
 * modifier `const`.
 *
 * **Java methods.** A method counts as a property, like a Kotlin getter, when it has a body, takes no parameters and
 * does not return `void`.
 *
 * **Initializer.** The [initializer] is the value after `=`. Without that value, it depends on the getter or method.
 *
 * - For a Kotlin getter such as `get() = 1`, it is the value of the getter. A getter with a block body gives
 *   [Expr.Other].
 * - For a Java method whose body is only `return …;`, it is the returned value.
 * - In all other cases, such as a delegated property, it is null.
 *
 * @property type the declared type or the return type of a Java method, or null when a Kotlin property has no type
 *   after its name
 */
internal data class PropertyDecl(
    val name: String,
    val line: Int,
    val modifiers: Set<String>,
    val initializer: Expr?,
    val type: TypeRef?,
)

/**
 * A parameter of a primary constructor, or a component of a record.
 *
 * The default value of a parameter is not kept.
 *
 * @property vararg whether this is a Kotlin `vararg`, whose [type] is the type of one element. A Java `T...` component
 *   is never `vararg` and has the array type `T[]` instead.
 * @property property whether the parameter declares a property, which takes `val` or `var` in Kotlin and is always so
 *   in Java
 * @property doc the documentation comment of the parameter as written, or null without one and always in Java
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
 * An annotation on a declaration, such as `@Length(maxLength = 80)`.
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
 * @property name the name of the parameter that receives the argument. An argument without a name has null here in
 *   Kotlin, and `value` in Java.
 * @property spread whether the Kotlin spread operator `*` passes the array [value] as separate elements of a vararg
 */
internal data class Argument(
    val name: String?,
    val value: Expr,
    val spread: Boolean = false,
)

/**
 * A type as written in the source, such as `String`, `java.time.LocalDate` or `Map<String, List<Int>?>`.
 *
 * Some types get a special form:
 *
 * - A Kotlin star projection and a Java wildcard `?` both have the name `*`.
 * - A Java wildcard with a bound, `? extends T` or `? super T`, becomes the bound `T`.
 * - A function type has its whole signature as [name], such as `(Int,String)->Unit`.
 * - A Java array has its brackets in the [name], such as `byte[]`.
 *
 * @property arguments the type arguments of the last part of [name]
 * @property outerArguments the type arguments of the earlier parts of [name], by the index of the part. In
 *   `Holder<String>.Item`, the part `Holder` has index 0 and the argument `String`.
 */
internal data class TypeRef(
    val name: String,
    val arguments: List<TypeRef> = emptyList(),
    val nullable: Boolean = false,
    val outerArguments: Map<Int, List<TypeRef>> = emptyMap(),
) {
    val simpleName: String
        get() = name.substringAfterLast('.')

    /** Returns the type without spaces, as findings show it, such as `Map<String,Thread>` or `Holder<String>.Item`. */
    override fun toString(): String {
        val parts = name.split('.').mapIndexed { at, part -> part + listed(outerArguments[at].orEmpty()) }
        val written = if (outerArguments.isEmpty()) name else parts.joinToString(".")
        return written + listed(arguments) + if (nullable) "?" else ""
    }

    private fun listed(types: List<TypeRef>): String = if (types.isEmpty()) "" else types.joinToString(",", "<", ">")
}

/**
 * An expression in an annotation argument or in the value of a property.
 *
 * Only the simple forms that a constant needs have a type of their own. Any other expression is [Other].
 *
 * @property text the source text without white space, except for one space between two adjacent names or literals. A
 *   multi-line string literal keeps its own line breaks.
 */
internal sealed interface Expr {
    val text: String

    /**
     * A literal whose value is a [String], [Char], [Boolean], number or null.
     *
     * A number is an [Int], [Long], [Float] or [Double], the same type that its language gives the literal.
     */
    data class Literal(
        val value: Any?,
        override val text: String,
    ) : Expr

    /**
     * A Kotlin string with templates.
     *
     * @property parts the plain texts, each as a [Literal], and the expressions of the templates, in source order
     */
    data class Template(
        val parts: List<Expr>,
        override val text: String,
    ) : Expr

    /** A simple or qualified name, such as `MAX` or `Limits.CODE`. */
    data class Name(
        val path: List<String>,
        override val text: String,
    ) : Expr

    /** A class literal, `Shipment::class` or `Shipment.class`. */
    data class ClassLiteral(
        val path: List<String>,
        override val text: String,
    ) : Expr

    /**
     * An array of [items].
     *
     * It is written as `["a", "b"]` or `arrayOf("a", "b")` in Kotlin, and as `{"a", "b"}` in Java. Kotlin's
     * `intArrayOf`, `longArrayOf` and `emptyArray` are read as well.
     */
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
