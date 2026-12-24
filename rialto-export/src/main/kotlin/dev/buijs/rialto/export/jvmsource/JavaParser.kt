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

/**
 * Parses the tokens of a Java source into a [SourceFile].
 *
 * **What is read.** The parser reads classes, interfaces, enums, records and annotation interfaces. It keeps their
 * annotations, components, types and constant fields.
 *
 * **Methods.** A method counts as a property, like a Kotlin getter, when it has a body, takes no parameters and does
 * not return `void`. For example: `String wire() { … }`.
 *
 * **What is skipped.** Bodies of methods, constructors and initializers are skipped up to their closing bracket. Only
 * the annotations inside them are noted.
 */
internal class JavaParser(
    private val tokens: List<Token>,
    private val docs: Map<Int, String>,
) {
    private var index = 0

    /**
     * The annotations found so far in the skipped code of the class that is being read (see [skipBrackets]).
     *
     * Annotations in skipped code outside any class also end up in a list here, but [file] does not use that list.
     */
    private var inCode = mutableListOf<Annotation>()

    /**
     * Reads the whole file, which is at [path].
     *
     * @throws SourceSyntaxException when the source is not valid Java. The error names the innermost class around it,
     *   if any.
     */
    fun file(path: Path): SourceFile {
        val packageName = packageName()
        val imports = mutableListOf<Import>()
        val modules = mutableListOf<String>()
        while (isWord("import")) {
            index++
            if (isWord("module") && isName(index + 1)) {
                index++
                modules += qualifiedName().joinToString(".")
                consume(";")
            } else {
                imports += import()
            }
        }

        val body = members(closed = false, constants = false)
        return SourceFile(
            path = path,
            language = SourceLanguage.JAVA,
            packageName = packageName,
            imports = imports,
            classes = body.classes,
            properties = emptyList(),
            modules = modules,
        )
    }

    /** The declarations in a class body or a file. */
    private class Body(
        val entries: List<String> = emptyList(),
        val classes: List<ClassDecl> = emptyList(),
        val properties: List<PropertyDecl> = emptyList(),
    )

    /**
     * Reads `package a.b;` and returns `a.b`, or an empty string when the file has no package declaration.
     *
     * Annotations may come before it, as in a `package-info.java`. Without a package declaration nothing is read,
     * because the annotations then belong to the first declaration.
     */
    private fun packageName(): String {
        val start = index
        while (isAnnotation()) {
            annotation()
        }

        if (!isWord("package")) {
            index = start
            return ""
        }

        index++
        val name = qualifiedName().joinToString(".")
        consume(";")
        return name
    }

    /** Reads the rest of an import after the word `import`, such as `a.b.C;`, `a.b.*;` or `static a.b.C.D;`. */
    private fun import(): Import {
        val static = isWord("static")
        if (static) {
            index++
        }

        val path = qualifiedName()
        val all = isSymbol(".")
        if (all) {
            index++
            consume("*")
        }

        consume(";")
        return Import(path.joinToString("."), all = all, static = static)
    }

    /** Reads a qualified name such as `a.b.c`. Stops before a `.` that is not followed by a name. */
    private fun qualifiedName(): List<String> {
        val path = mutableListOf(name(A_NAME).text)
        while (isSymbol(".") && isName(index + 1)) {
            path += tokens[index + 1].text
            index += 2
        }

        return path
    }

    /**
     * Reads the declarations up to the end of the file. When [closed], it stops before the `}` of the class body.
     *
     * Initializer blocks are skipped, and so is a module declaration at the top level of a file.
     *
     * @param constants whether every field is a constant, as in the body of an interface
     */
    private fun members(
        closed: Boolean,
        constants: Boolean,
    ): Body {
        val classes = mutableListOf<ClassDecl>()
        val properties = mutableListOf<PropertyDecl>()
        while (true) {
            while (isSymbol(";")) {
                index++
            }

            val ends = closed && isSymbol("}")
            if (ends || index >= tokens.size) {
                return Body(classes = classes, properties = properties)
            }

            val start = index
            val modifiers = mutableSetOf<String>()
            val annotations = mutableListOf<Annotation>()
            modifiersAndAnnotations(modifiers, annotations)
            when {
                isTypeDeclaration() -> classes += typeDeclaration(start, modifiers, annotations)
                !closed && isModule() -> module()
                isSymbol("{") -> skipBrackets()
                else -> properties += member(modifiers, constants)
            }
        }
    }

    /** Reads the modifiers and annotations before a declaration or a component into [modifiers] and [annotations]. */
    private fun modifiersAndAnnotations(
        modifiers: MutableSet<String>,
        annotations: MutableList<Annotation>,
    ) {
        while (true) {
            when {
                isAnnotation() -> annotations += annotation()
                look()?.word() in MODIFIERS -> modifiers += tokens[index++].text
                isNonSealed() -> modifiers += NON_SEALED.also { index += NON_SEALED_TOKENS }
                else -> return
            }
        }
    }

    /** Checks whether `non-sealed` is at [index]. The lexer splits this modifier into three tokens. */
    private fun isNonSealed(): Boolean {
        val hyphenated = isWord("non") && isSymbol("-", index + 1)
        return hyphenated && isWord("sealed", index + 2)
    }

    /** Checks whether an annotation is at [index]. The `@` of `@interface` does not start an annotation. */
    private fun isAnnotation(): Boolean = isSymbol("@") && !isWord("interface", index + 1)

    /** Reads an annotation such as `@A`, `@a.b.A`, `@A(v)` or `@A(k = v, …)`. */
    private fun annotation(): Annotation {
        val at = tokens[index++]
        val name = qualifiedName().joinToString(".")
        val arguments = if (isSymbol("(")) inside(")") { optional(")", ::argument) } else emptyList()
        return Annotation(name, at.line, arguments)
    }

    /** Reads one argument of an annotation. An argument without a name gets the name `value`, as in Java. */
    private fun argument(): Argument {
        val named = isName(index) && isSymbol("=", index + 1)
        val name = if (named) tokens[index].text else VALUE
        if (named) {
            index += 2
        }

        return Argument(name, expression())
    }

    /** Checks whether a class, interface, enum, record or annotation interface is declared at [index]. */
    private fun isTypeDeclaration(): Boolean =
        when (look()?.word()) {
            "class", "interface", "enum" -> true
            "record" -> isName(index + 1)
            else -> isSymbol("@")
        }

    private fun typeDeclaration(
        start: Int,
        modifiers: Set<String>,
        annotations: List<Annotation>,
    ): ClassDecl {
        val annotationInterface = isSymbol("@")
        if (annotationInterface) {
            index++
        }

        val keyword = tokens[index++]
        val kind = KINDS.getValue(keyword.text)
        val name = name(A_NAME).text
        val doc = (start..index).firstNotNullOfOrNull { docs[it] }
        val declared =
            modifiers +
                listOfNotNull(
                    ENUM.takeIf { keyword.text == ENUM },
                    ANNOTATION.takeIf { annotationInterface },
                )

        return named(name) {
            withOwnCode {
                val typeParameters = if (isSymbol("<")) inside(">") { separated(::typeParameter) } else emptyList()
                val components = if (kind == ClassKind.RECORD) components() else null
                val supertypes = supertypes()
                val body = body(enum = ENUM in declared, constants = kind == ClassKind.INTERFACE)
                ClassDecl(
                    kind = kind,
                    name = name,
                    line = keyword.line,
                    modifiers = declared,
                    annotations = annotations,
                    doc = doc,
                    constructor = components,
                    supertypes = supertypes,
                    entries = body.entries,
                    classes = body.classes,
                    properties = body.properties,
                    typeParameters = typeParameters,
                    inCode = inCode,
                )
            }
        }
    }

    /** Reads a type parameter of a class, such as `T extends Comparable<T> & Closeable`, and returns only its name. */
    private fun typeParameter(): String {
        typeAnnotations()
        val name = name("a type parameter").text
        if (isWord("extends")) {
            do {
                index++
                type()
            } while (isSymbol("&"))
        }

        return name
    }

    /**
     * Runs [read], and adds the declaration [name] to any [SourceSyntaxException] that does not name a declaration yet.
     */
    private fun <T> named(
        name: String,
        read: () -> T,
    ): T =
        try {
            read()
        } catch (e: SourceSyntaxException) {
            throw if (e.declaration == null) SourceSyntaxException(e.reason, e.line, name, e.hint) else e
        }

    /** Runs [read] with a new [inCode] list, so that each class collects only the annotations in its own code. */
    private fun <T> withOwnCode(read: () -> T): T {
        val outer = inCode
        inCode = mutableListOf()
        val result = read()
        inCode = outer
        return result
    }

    /** Reads the components of a record, including the parentheses around them. */
    private fun components(): List<Parameter> {
        if (!isSymbol("(")) {
            throw syntaxError(expected("'('"))
        }

        return inside(")") { optional(")", ::component) }
    }

    /**
     * Reads a record component, which has annotations, a type and a name.
     *
     * The type is nullable when a `Nullable` annotation is on the component or on its type.
     */
    private fun component(): Parameter {
        val annotations = mutableListOf<Annotation>()
        modifiersAndAnnotations(mutableSetOf(), annotations)
        val type = varargs(type())
        val name = name("a component name")
        val nullable = type.nullable || annotations.any(::isNullable)
        return Parameter(name.text, name.line, type.copy(nullable = nullable), annotations)
    }

    /**
     * Returns [type] as an array when `...` follows, and otherwise returns [type] itself without reading anything.
     *
     * Type annotations may come before the `...`. A `Nullable` annotation there makes the array nullable.
     */
    private fun varargs(type: TypeRef): TypeRef {
        val start = index
        val nullable = typeAnnotations()
        if (!isSymbol("...")) {
            index = start
            return type
        }

        index++
        return type.copy(name = type.name + "[]", nullable = type.nullable or nullable)
    }

    /** Reads the types after `extends` and `implements` in a class header. The types after `permits` are skipped. */
    private fun supertypes(): List<TypeRef> {
        val supertypes = mutableListOf<TypeRef>()
        while (look()?.word() in CLAUSES) {
            val permits = isWord("permits")
            index++
            val types = separated(::type)
            if (!permits) {
                supertypes += types
            }
        }

        return supertypes
    }

    /**
     * Reads a class body, `{ … }`. When [enum], the body starts with the constants of an `enum`.
     *
     * @param constants whether every field in the body is a constant
     */
    private fun body(
        enum: Boolean,
        constants: Boolean,
    ): Body {
        if (!isSymbol("{")) {
            throw syntaxError(expected("'{'"))
        }

        val open = tokens[index++]
        val entries = if (enum) enumConstants() else emptyList()
        val members = members(closed = true, constants = constants)
        close("}", open)
        return Body(entries, members.classes, members.properties)
    }

    /**
     * Reads the constants of an `enum` and returns their names. Their annotations, arguments and bodies are skipped.
     *
     * Reading stops after the `;` that ends the constants, or before the `}` of the body when there is no `;`.
     */
    private fun enumConstants(): List<String> {
        val entries = mutableListOf<String>()
        do {
            entries += enumConstant() ?: break
        } while (skipSymbol(","))

        val ended = skipSymbol(";") || isSymbol("}")
        if (!ended) {
            throw syntaxError(expected("',', ';' or '}'"))
        }

        return entries
    }

    /** Reads a constant of an `enum` and returns its name, or null when no constant follows. */
    private fun enumConstant(): String? {
        while (isAnnotation()) {
            annotation()
        }

        if (!isName(index)) {
            return null
        }

        val name = tokens[index++].text
        if (isSymbol("(")) {
            skipBrackets()
        }

        if (isSymbol("{")) {
            skipBrackets()
        }

        return name
    }

    /** Checks whether a module declaration is at [index], such as `module a.b {…}` or `open module a.b {…}`. */
    private fun isModule(): Boolean {
        val at = if (isWord("open")) index + 1 else index
        return isWord("module", at) && isName(at + 1)
    }

    /** Skips the module declaration of a `module-info.java`, which does not declare any class. */
    private fun module() {
        index += if (isWord("open")) 2 else 1
        qualifiedName()
        block()
    }

    /**
     * Reads a field, method or constructor and returns the properties it declares.
     *
     * A field declaration can declare several constants (see [fields]). A method declares one property at most (see
     * [method]). A constructor declares none.
     */
    private fun member(
        modifiers: Set<String>,
        constants: Boolean,
    ): List<PropertyDecl> {
        if (isSymbol("<")) {
            skipAngles()
        }

        // A type annotation may come after the type parameters of a method: `<T> @Nullable T first(…)`.
        if (!isName(index) && !isAnnotation()) {
            throw syntaxError(expected("a declaration"))
        }

        if (isName(index) && isAnySymbol(index + 1, CONSTRUCTOR)) {
            constructor()
            return emptyList()
        }

        val type = type()
        val name = name(A_NAME)
        return if (isSymbol("(")) {
            listOfNotNull(method(type, name, modifiers))
        } else {
            fields(type, name, modifiers, constants)
        }
    }

    /** Skips a constructor, `Name(…) { … }`, or the compact constructor of a record, `Name { … }`. */
    private fun constructor() {
        index++
        if (isSymbol("(")) {
            skipBrackets()
        }

        throwsClause()
        block()
    }

    /**
     * Reads the rest of a method after its name, and returns it as a property if it counts as one.
     *
     * **Properties.** A method counts as a property, like a Kotlin getter, when it has a body, takes no parameters and
     * does not return `void`. For any other method, the result is null.
     *
     * **Initializer.** The initializer of the property is the returned value when the body is only `return …;`, and
     * null otherwise.
     *
     * **No body.** A method can also end in `;`, or in a `default` value when it is an element of an annotation
     * interface.
     */
    private fun method(
        type: TypeRef,
        name: Token,
        modifiers: Set<String>,
    ): PropertyDecl? {
        val getter = isSymbol(")", index + 1) && type.name != VOID
        skipBrackets()
        val returned = arrayOf(type, dimensions())
        throwsClause()
        return when {
            isSymbol(";") -> {
                index++
                null
            }
            isWord("default") -> {
                index++
                skipExpression()
                consume(";")
                null
            }
            isSymbol("{") -> {
                val value = returned()
                if (getter) {
                    PropertyDecl(name.text, name.line, modifiers, value, returned)
                } else {
                    null
                }
            }
            else -> {
                throw syntaxError(expected("'{' or ';'"))
            }
        }
    }

    /**
     * Skips the method body at [index]. Returns the returned value when the body is only `return …;`, and null
     * otherwise.
     */
    private fun returned(): Expr? {
        val start = index
        if (isWord("return", index + 1)) {
            index += 2
            val value = expression()
            if (isSymbol(";") && isSymbol("}", index + 1)) {
                index += 2
                return value
            }

            index = start
        }

        skipBrackets()
        return null
    }

    /** Skips a clause such as `throws A, B`, if there is one. */
    private fun throwsClause() {
        if (isWord("throws")) {
            index++
            separated(::type)
        }
    }

    /**
     * Reads the fields of one declaration, such as `Type a = 1, b[];`, and returns the constants among them.
     *
     * A field is a constant when it is `static final` or declared in an interface. Each constant gets the modifier
     * `const`. A constant without a value is left out.
     *
     * The value of any other field is not needed. The rest of the declaration is then skipped up to its `;`.
     *
     * @param constants whether the fields are declared in an interface
     */
    private fun fields(
        type: TypeRef,
        first: Token,
        modifiers: Set<String>,
        constants: Boolean,
    ): List<PropertyDecl> {
        val constant = constants || modifiers.containsAll(STATIC_FINAL)
        val fields = mutableListOf<PropertyDecl>()
        var name = first
        while (true) {
            val declared = arrayOf(type, dimensions())
            if (isSymbol("=")) {
                if (!constant) {
                    skipDeclaration()
                    return emptyList()
                }

                fields += PropertyDecl(name.text, name.line, modifiers + CONST, expressionAfter(), declared)
            }

            if (!skipSymbol(",")) {
                break
            }

            name = name("a field name")
        }

        consume(";")
        return fields
    }

    /** Skips the rest of a declaration, including the `;` that ends it and any brackets before that. */
    private fun skipDeclaration() {
        while (!isSymbol(";")) {
            val token = tokens.getOrNull(index)
            when {
                token == null || token.isAnySymbol(CLOSING) -> throw syntaxError(expected("';'"))
                token.isAnySymbol(OPENING) -> skipBrackets()
                else -> index++
            }
        }

        index++
    }

    /** Skips the token at [index], such as `=`, and reads the expression after it. */
    private fun expressionAfter(): Expr {
        index++
        return expression()
    }

    /**
     * Reads pairs of brackets, `[]`. Returns how many there are and whether one of them has a `Nullable` annotation.
     *
     * Each pair may have type annotations before it. For example: `String @Nullable []` after a type, or `int x @A []`
     * after a name.
     */
    private fun dimensions(): Pair<Int, Boolean> {
        var count = 0
        var nullable = false
        while (true) {
            val start = index
            val annotated = typeAnnotations()
            if (!isSymbol("[") || !isSymbol("]", index + 1)) {
                index = start
                return count to nullable
            }

            nullable = nullable or annotated
            count++
            index += 2
        }
    }

    /**
     * Returns [type] as an array with the extra [dimensions] that come after a name, as in `int a[]` or `int a()[]`.
     *
     * A `Nullable` annotation on one of the dimensions makes the type nullable.
     */
    private fun arrayOf(
        type: TypeRef,
        dimensions: Pair<Int, Boolean>,
    ): TypeRef =
        type.copy(
            name = type.name + "[]".repeat(dimensions.first),
            nullable =
                type.nullable or dimensions.second,
        )

    /**
     * Skips a block, `{ … }`.
     *
     * @throws SourceSyntaxException when no block is at [index]
     */
    private fun block() {
        if (!isSymbol("{")) {
            throw syntaxError(expected("'{'"))
        }

        skipBrackets()
    }

    /**
     * Reads a type, which is a simple or qualified name with its type arguments and array dimensions.
     *
     * The dimensions become part of the name, such as `byte[]`. The type is nullable when a `Nullable` annotation is on
     * any part of the name or on any dimension.
     */
    private fun type(): TypeRef {
        var nullable = typeAnnotations()
        val path = mutableListOf(name("a type").text)
        val outer = mutableMapOf<Int, List<TypeRef>>()
        var arguments = emptyList<TypeRef>()
        while (true) {
            if (isSymbol("<")) {
                arguments = inside(">") { separated(::typeArgument) }
            }

            if (!isSymbol(".")) {
                break
            }

            if (arguments.isNotEmpty()) {
                outer[path.size - 1] = arguments
                arguments = emptyList()
            }

            index++
            nullable = nullable or typeAnnotations()
            path += name("a type").text
        }

        val (dimensions, annotated) = dimensions()
        val name = path.joinToString(".") + "[]".repeat(dimensions)
        return TypeRef(name, arguments, nullable or annotated, outer)
    }

    /** Skips the type annotations at [index] and returns whether one of them is `Nullable`. */
    private fun typeAnnotations(): Boolean {
        var nullable = false
        while (isAnnotation()) {
            nullable = nullable or isNullable(annotation())
        }

        return nullable
    }

    /** Reads a type argument, which is nullable when a `Nullable` annotation comes before it. */
    private fun typeArgument(): TypeRef {
        val nullable = typeAnnotations()
        val argument = if (isSymbol("?")) wildcard() else type()
        return if (nullable) argument.copy(nullable = true) else argument
    }

    /** Runs [read] for each item in a comma-separated list of at least one item, and returns the results. */
    private fun <T> separated(read: () -> T): List<T> {
        val items = mutableListOf(read())
        while (isSymbol(",")) {
            index++
            items += read()
        }

        return items
    }

    /** Reads a comma-separated list like [separated], but returns an empty list when [closer] follows immediately. */
    private fun <T> optional(
        closer: String,
        read: () -> T,
    ): List<T> = if (isSymbol(closer)) emptyList() else separated(read)

    /** Reads a wildcard. A bare `?` becomes the type `*`, and `? extends T` or `? super T` becomes `T`. */
    private fun wildcard(): TypeRef {
        index++
        if (look()?.word() !in BOUNDS) {
            return TypeRef(STAR)
        }

        index++
        return type()
    }

    /**
     * Reads an expression, and returns [Expr.Other] when it is not a simple expression.
     *
     * These expressions are simple:
     *
     * - A literal, a name, a class literal or an array initializer.
     * - The operators `+`, `-`, `*`, `/` and `%` and the signs `+` and `-`, applied to simple expressions.
     * - A simple expression in parentheses.
     */
    private fun expression(): Expr {
        val start = index
        val expression = sum()
        if (expression != null && ends()) {
            return expression
        }

        index = start
        skipExpression()
        return Expr.Other(text(start, index))
    }

    /**
     * Checks whether an expression ends at [index].
     *
     * It ends at a `,`, a `;`, a closing bracket or the end of the tokens.
     */
    private fun ends(): Boolean = look()?.let { it.isAnySymbol(ENDS) } ?: true

    private fun sum(): Expr? = operation(setOf("+", "-"), ::product)

    private fun product(): Expr? = operation(setOf("*", "/", "%"), ::unary)

    /**
     * Reads operands with [operand] and joins them from left to right with the [operators] between them.
     *
     * Returns null when one of the operands is not a simple expression (see [expression]).
     */
    private fun operation(
        operators: Set<String>,
        operand: () -> Expr?,
    ): Expr? {
        val start = index
        var left = operand() ?: return null
        while (true) {
            val operator = look()?.takeIf { it.isAnySymbol(operators) } ?: return left
            index++
            val right = operand() ?: return null
            left = Expr.Binary(operator.text, left, right, text(start, index))
        }
    }

    private fun unary(): Expr? {
        val start = index
        val sign = look()?.takeIf { it.isAnySymbol(SIGNS) } ?: return primary()
        index++
        least(sign)?.let { return Expr.Literal(it, text(start, index)) }
        val operand = unary() ?: return null
        return Expr.Unary(sign.text, operand, text(start, index))
    }

    private fun primary(): Expr? {
        val token = look() ?: return null
        return when (token.type) {
            TokenType.STRING -> Expr.Literal(tokens[index++].value(), token.text)
            TokenType.CHARACTER -> Expr.Literal(tokens[index++].value().first(), token.text)
            TokenType.NUMBER -> number(tokens[index++])
            TokenType.IDENTIFIER -> named()
            else -> grouped(token)
        }
    }

    /**
     * Reads the digits of the lowest `int` or `long` after its [sign], and returns that lowest value.
     *
     * The digits are `2147483648` and `9223372036854775808L`. They are one higher than the highest value of their type,
     * so Java only allows them right after a `-`. For any other number or sign, nothing is read and the result is null.
     */
    private fun least(sign: Token): Number? {
        val number = look()?.takeIf { sign.text == "-" && it.type == TokenType.NUMBER } ?: return null
        val least = LEAST[number.text.replace("_", "").lowercase()]
        if (least != null) {
            index++
        }

        return least
    }

    /**
     * Returns a number literal with the type that Java gives it.
     *
     * - A whole number is an [Int], or a [Long] with the suffix `L`.
     * - A floating-point number is a [Double], or a [Float] with the suffix `f`.
     *
     * Returns null when the number is not valid or does not fit in its type.
     */
    private fun number(token: Token): Expr? {
        val text = token.text.replace("_", "").lowercase()
        val value = if (isFloatingPoint(text)) floatingPoint(text) else whole(text)
        return value?.let { Expr.Literal(it, token.text) }
    }

    private fun isFloatingPoint(text: String): Boolean =
        if (text.startsWith(HEX_PREFIX)) 'p' in text else text.any { it in FLOATING_POINT }

    /**
     * Returns the value of a floating-point number such as `1.5`, `1e3`, `2f` or `0x1.8p1`, rounded like the compiler
     * does.
     *
     * Returns null when the number is not valid. That includes a number that is too large for its type, and a number
     * other than 0 that would be rounded to 0.
     */
    private fun floatingPoint(text: String): Number? {
        val digits = text.trimEnd(*SUFFIXES.toCharArray())
        val value: Number = (if (text.endsWith('f')) digits.toFloatOrNull() else digits.toDoubleOrNull()) ?: return null
        val double = value.toDouble()
        val lost = double == 0.0 && mantissa(digits).any { it in NOT_ZERO }
        return value.takeUnless { double.isInfinite() || lost }
    }

    /** Returns the part of a floating-point number before its exponent, without the `0x` of a hexadecimal number. */
    private fun mantissa(digits: String): String =
        if (digits.startsWith(HEX_PREFIX)) {
            digits.drop(HEX_PREFIX.length).substringBefore('p')
        } else {
            digits.substringBefore('e')
        }

    /**
     * Returns the value of a whole number, or null when it does not fit in its type.
     *
     * The number is decimal, hexadecimal, binary or octal. A decimal number can be at most the highest `int` or `long`.
     * In the other notations a number may use all bits of its type, as in the compiler.
     *
     * For example: `0xFFFFFFFF` is the `int` -1.
     */
    private fun whole(text: String): Number? {
        val long = text.endsWith('l')
        val (radix, digits) = radix(text.removeSuffix("l"))
        val value = digits.toBigIntegerOrNull(radix) ?: return null
        val bits = if (long) Long.SIZE_BITS else Int.SIZE_BITS
        val fits = if (radix == DECIMAL) value.bitLength() < bits else value.bitLength() <= bits
        return when {
            !fits -> null
            long -> value.toLong()
            else -> value.toInt()
        }
    }

    /** Returns the radix of a whole number and the digits after the prefix that indicates the radix. */
    private fun radix(number: String): Pair<Int, String> {
        val prefix = RADIXES.entries.firstOrNull { number.startsWith(it.key) }
        return when {
            prefix != null -> prefix.value to number.drop(prefix.key.length)
            number.length > 1 && number.startsWith('0') -> OCTAL to number.drop(1)
            else -> DECIMAL to number
        }
    }

    /** Reads `true`, `false`, `null`, a name or a class literal. Returns null when the name is that of a call. */
    private fun named(): Expr? {
        val first = tokens[index++]
        if (first.text in LITERALS) {
            return Expr.Literal(LITERALS[first.text], first.text)
        }

        val path = mutableListOf(first.text)
        while (isMember(index)) {
            path += tokens[index + 1].text
            index += 2
        }

        val text = path.joinToString(".")
        if (isSymbol(".") && isWord("class", index + 1)) {
            index += 2
            return Expr.ClassLiteral(path, "$text.class")
        }

        return if (isSymbol("(")) null else Expr.Name(path, text)
    }

    /** Checks whether `.name` is at [at]. The `.class` of a class literal does not count. */
    private fun isMember(at: Int): Boolean {
        if (!isSymbol(".", at)) {
            return false
        }

        val name = tokens.getOrNull(at + 1)?.word()
        return name != null && name != "class"
    }

    /** Reads an expression in parentheses or an array initializer, `{…}`. Returns null for anything else. */
    private fun grouped(token: Token): Expr? =
        when (token.text) {
            "(" -> items(")")?.takeIf { it.first.size == 1 }?.first?.single()
            "{" -> items("}")?.let { Expr.Array(it.first, it.second) }
            else -> null
        }

    /**
     * Reads the comma-separated expressions in the bracket at [index] up to its [close].
     *
     * Returns the expressions with the source text of the whole. Returns null when one of them is not a simple
     * expression (see [expression]).
     */
    private fun items(close: String): Pair<List<Expr>, String>? {
        val start = index++
        val items = mutableListOf<Expr>()
        while (before(close)) {
            items += sum() ?: return null
            if (!isSymbol(",")) {
                break
            }

            index++
        }

        if (!isSymbol(close)) {
            return null
        }

        index++
        return items to text(start, index)
    }

    /**
     * Skips an expression, up to the `,`, `;` or closing bracket that ends it.
     *
     * Brackets inside the expression are skipped as a whole. The same goes for type arguments, so that a `,` in them
     * does not end the expression. For example: `new HashMap<String, Integer>()`.
     */
    private fun skipExpression() {
        while (true) {
            val token = tokens.getOrNull(index) ?: return
            when {
                token.type != TokenType.SYMBOL -> index++
                token.text in OPENING -> skipBrackets()
                token.text in ENDS -> return
                token.text == "<" && opensTypeArguments() -> skipAngles()
                else -> index++
            }
        }
    }

    /**
     * Checks whether the `<` at [index] opens type arguments, and is not a comparison.
     *
     * It opens type arguments in each of these cases:
     *
     * - It comes right after `.` or `::`, as in `List.<String>of()`.
     * - An annotation or a wildcard `?` comes before its matching `>`, which is not possible in a comparison. For
     *   example: `new Map.Entry<?, ?>[3]`.
     * - Its matching `>` is followed by `(` or `::`, and only tokens that a type can hold are in between.
     */
    private fun opensTypeArguments(): Boolean {
        if (isAnySymbol(index - 1, CALLS)) {
            return true
        }

        var level = 0
        for (at in index until tokens.size) {
            val token = tokens[at]
            level += ANGLES[token.text] ?: 0
            when {
                level == 0 -> return isAnySymbol(at + 1, CALLS_AFTER)
                isTypeArgumentOnly(at) -> return true
                token.type == TokenType.SYMBOL && token.text !in IN_TYPE_ARGUMENTS -> return false
                token.type !in TYPE_ARGUMENT_TOKENS -> return false
            }
        }

        return false
    }

    /**
     * Checks whether the token at [at] only occurs in type arguments.
     *
     * Such a token is the `@` of an annotation, or a wildcard `?`.
     */
    private fun isTypeArgumentOnly(at: Int): Boolean = isSymbol("@", at) || isWildcard(at)

    /**
     * Checks whether the token at [at] is a wildcard. A `?` right after `<` or `,` is never part of a conditional
     * expression.
     */
    private fun isWildcard(at: Int): Boolean = isSymbol("?", at) && isAnySymbol(at - 1, WILDCARD_AFTER)

    /** Skips type arguments or type parameters, `<…>`, with everything nested in them. */
    private fun skipAngles() {
        val open = tokens[index++]
        var level = 1
        while (level > 0) {
            val token = tokens.getOrNull(index) ?: throw unclosed(">", open)
            if (token.isAnySymbol(OPENING)) {
                skipBrackets()
            } else {
                level += ANGLES[token.text] ?: 0
                index++
            }
        }
    }

    /**
     * Moves past [symbol] and returns true, or returns false without reading anything when [symbol] is not at [index].
     */
    private fun skipSymbol(symbol: String): Boolean {
        val follows = isSymbol(symbol)
        if (follows) {
            index++
        }

        return follows
    }

    /**
     * Skips the brackets at [index], `(…)`, `[…]` or `{…}`, with everything inside them.
     *
     * Declarations inside a `{…}` are not read. Their annotations are added to [inCode], so that they do not go
     * unnoticed.
     */
    private fun skipBrackets() {
        val open = ArrayDeque<Token>()
        do {
            val token = tokens.getOrNull(index)
            when {
                token == null -> throw unclosed(BRACKETS.getValue(open.last().text), open.last())
                token.type != TokenType.SYMBOL -> Unit
                token.text in OPENING -> open.addLast(token)
                token.text in CLOSING -> matches(BRACKETS.getValue(open.removeLast().text))
                token.text == "@" -> keepAnnotation(open)
            }

            index++
        } while (open.isNotEmpty())
    }

    /** Adds the annotation at [index] to [inCode] when at least one of the [open] brackets is a `{`. */
    private fun keepAnnotation(open: List<Token>) {
        if (open.any { it.text == "{" }) {
            inCode += tokens.annotationsAt(index)
        }
    }

    /**
     * Checks that the token at [index] is [closer], the bracket that must close the last open one.
     *
     * @throws SourceSyntaxException when it is another bracket
     */
    private fun matches(closer: String) {
        if (!isSymbol(closer)) {
            throw syntaxError(expected("'$closer'"))
        }
    }

    /** Moves past the bracket at [index], runs [read], and then moves past the [closer] of that bracket. */
    private fun <T> inside(
        closer: String,
        read: () -> T,
    ): T {
        val open = tokens[index++]
        val result = read()
        close(closer, open)
        return result
    }

    /**
     * Moves past [closer], the bracket that closes [opening].
     *
     * @throws SourceSyntaxException when another token or the end of the file comes first
     */
    private fun close(
        closer: String,
        opening: Token,
    ) {
        look() ?: throw unclosed(closer, opening)
        consume(closer)
    }

    private fun consume(symbol: String) {
        if (!isSymbol(symbol)) {
            throw syntaxError(expected("'$symbol'"))
        }

        index++
    }

    /**
     * Reads the name at [index].
     *
     * @param what the description of the name for the error message
     * @throws SourceSyntaxException when there is no name at [index]
     */
    private fun name(what: String): Token {
        val token = look()
        if (token?.type != TokenType.IDENTIFIER) {
            throw syntaxError(expected(what))
        }

        index++
        return token
    }

    private fun look(): Token? = tokens.getOrNull(index)

    /**
     * Checks whether there is still something to read before [closer]. Returns false at the end of the file as well.
     */
    private fun before(closer: String): Boolean = look()?.isSymbol(closer) == false

    private fun isSymbol(
        symbol: String,
        at: Int = index,
    ): Boolean = tokens.getOrNull(at)?.isSymbol(symbol) == true

    private fun isAnySymbol(
        at: Int,
        symbols: Set<String>,
    ): Boolean = tokens.getOrNull(at)?.isAnySymbol(symbols) == true

    private fun isWord(
        word: String,
        at: Int = index,
    ): Boolean = tokens.getOrNull(at)?.word() == word

    private fun isName(at: Int): Boolean = tokens.getOrNull(at)?.type == TokenType.IDENTIFIER

    /**
     * Returns the tokens from [start] up to [end] as text, with a space only between two adjacent names or literals.
     */
    private fun text(
        start: Int,
        end: Int,
    ): String {
        val text = StringBuilder()
        var previous: Token? = null
        tokens.subList(start, end).forEach { token ->
            if (previous?.type in WORDS && token.type in WORDS) {
                text.append(' ')
            }

            text.append(token.text)
            previous = token
        }

        return text.toString()
    }

    /**
     * Returns the message that [what] was expected but something else is at [index], together with the line of the
     * error.
     */
    private fun expected(what: String): Pair<String, Int> {
        // Only a token read before can bring the parser to the end.
        val token = tokens.getOrNull(index) ?: return "$what expected, but the file ends" to tokens.last().line
        return "$what expected, but found ${token.shown}" to token.line
    }

    private fun syntaxError(reasonAndLine: Pair<String, Int>) =
        SourceSyntaxException(reasonAndLine.first, reasonAndLine.second)

    /** Creates the error for a file that ends before [closer]. The error gets the line of [opening]. */
    private fun unclosed(
        closer: String,
        opening: Token,
    ) = SourceSyntaxException("'$closer' expected, but the file ends", opening.line)

    private companion object {
        const val A_NAME = "a name"
        const val STAR = "*"
        const val VOID = "void"
        const val VALUE = "value"
        const val ENUM = "enum"
        const val ANNOTATION = "annotation"
        const val CONST = "const"
        const val NON_SEALED = "non-sealed"
        const val NON_SEALED_TOKENS = 3
        const val HEX_PREFIX = "0x"
        const val FLOATING_POINT = ".efd"
        const val SUFFIXES = "fd"

        /** The digits that make a floating-point number differ from 0 when they come before its exponent. */
        const val NOT_ZERO = "123456789abcdef"
        const val DECIMAL = 10
        const val OCTAL = 8

        private val KINDS =
            mapOf(
                "class" to ClassKind.CLASS,
                "interface" to ClassKind.INTERFACE,
                "enum" to ClassKind.CLASS,
                "record" to ClassKind.RECORD,
            )

        private val MODIFIERS =
            setOf(
                "public",
                "protected",
                "private",
                "abstract",
                "static",
                "final",
                "sealed",
                "strictfp",
                "default",
                "transient",
                "volatile",
                "synchronized",
                "native",
            )

        val STATIC_FINAL = setOf("static", "final")
        val CLAUSES = setOf("extends", "implements", "permits")
        val BOUNDS = setOf("extends", "super")
        val CONSTRUCTOR = setOf("(", "{")
        val SIGNS = setOf("+", "-")

        /** The lowest `int` and `long`, by the digits that come after their `-`. */
        val LEAST: Map<String, Number> = mapOf("2147483648" to Int.MIN_VALUE, "9223372036854775808l" to Long.MIN_VALUE)

        val LITERALS = mapOf("true" to true, "false" to false, "null" to null)
        val RADIXES = mapOf(HEX_PREFIX to 16, "0b" to 2)

        val BRACKETS = mapOf("(" to ")", "[" to "]", "{" to "}")
        val OPENING = BRACKETS.keys
        val CLOSING = BRACKETS.values.toSet()
        val ENDS = CLOSING + setOf(",", ";")
        val ANGLES = mapOf("<" to 1, ">" to -1)
        val WORDS = setOf(TokenType.IDENTIFIER, TokenType.NUMBER, TokenType.STRING, TokenType.CHARACTER)

        /**
         * The symbols right before the type arguments of a generic method call or method reference, as in
         * `List.<String>of()`.
         */
        val CALLS = setOf(".", "::")

        /** The symbols right after the type arguments in `new A<B>()` and `A<B>::c`. */
        val CALLS_AFTER = setOf("(", "::")

        /** The symbols that may occur in type arguments. */
        val IN_TYPE_ARGUMENTS = setOf("<", ">", ",", ".", "?", "[", "]", "&")

        /** The symbols that can come right before a wildcard `?`. */
        val WILDCARD_AFTER = setOf("<", ",")
        val TYPE_ARGUMENT_TOKENS = setOf(TokenType.IDENTIFIER, TokenType.SYMBOL)
    }
}

/**
 * Checks whether the annotation [usage] is named `Nullable`. The library that declares the annotation does not matter.
 */
internal fun isNullable(usage: Annotation): Boolean = usage.name.substringAfterLast('.') == "Nullable"

private fun Token.isAnySymbol(symbols: Set<String>): Boolean = type == TokenType.SYMBOL && text in symbols

/** Returns the value of a string or character literal token. */
private fun Token.value(): String = (parts.single() as StringPart.Text).value
