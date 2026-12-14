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
 * Declarations of classes, interfaces, enums, records and annotation interfaces are read in full, with their
 * annotations, components, types and constant fields; the bodies of methods, constructors and initializers are skipped
 * by their brackets. A method with a body that takes no parameters and does not return `void`, such as `wire()`, is
 * read as a property, like a Kotlin getter. An annotation argument without a name is passed as `value`, as in Java.
 * Invalid Java throws a [SourceSyntaxException] naming the declaration it is in.
 */
internal class JavaParser(
    private val tokens: List<Token>,
    private val docs: Map<Int, String>,
) {
    private var index = 0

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

    /** What a class body or a file declares. */
    private class Body(
        val entries: List<String> = emptyList(),
        val classes: List<ClassDecl> = emptyList(),
        val properties: List<PropertyDecl> = emptyList(),
    )

    /**
     * Reads `package a.b;`, after any annotations (as in a `package-info.java`), and returns `a.b`; empty without one.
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

    /** Reads the rest of `import a.b.C;` or `import a.b.*;`, either one `static` or not, after the `import`. */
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

    /** Reads a qualified name, `a.b.c`, up to a `.` that no name follows. */
    private fun qualifiedName(): List<String> {
        val path = mutableListOf(name(A_NAME).text)
        while (isSymbol(".") && isName(index + 1)) {
            path += tokens[index + 1].text
            index += 2
        }

        return path
    }

    /**
     * Reads the declarations up to the end of the file or, when [closed], up to the `}` of a body.
     *
     * [constants] is set in the body of an interface, where every field is a constant. A module declaration is read
     * past only at the top level, and an initializer block anywhere.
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

    /** Whether `non-sealed` is at [index], which the lexer splits into three tokens. */
    private fun isNonSealed(): Boolean {
        val hyphenated = isWord("non") && isSymbol("-", index + 1)
        return hyphenated && isWord("sealed", index + 2)
    }

    /** Whether an annotation is at [index]: an `@` that does not start `@interface`. */
    private fun isAnnotation(): Boolean = isSymbol("@") && !isWord("interface", index + 1)

    /** Reads an annotation: `@A`, `@a.b.A`, `@A(v)` or `@A(k = v, …)`. */
    private fun annotation(): Annotation {
        val at = tokens[index++]
        val name = qualifiedName().joinToString(".")
        val arguments = if (isSymbol("(")) inside(")") { optional(")", ::argument) } else emptyList()
        return Annotation(name, at.line, arguments)
    }

    /** Reads an argument of an annotation: by name, or else the single unnamed one, which Java passes as `value`. */
    private fun argument(): Argument {
        val named = isName(index) && isSymbol("=", index + 1)
        val name = if (named) tokens[index].text else VALUE
        if (named) {
            index += 2
        }

        return Argument(name, expression())
    }

    /** Whether a class, interface, enum, record or annotation interface is declared at [index]. */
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
            )
        }
    }

    /** Reads a type parameter of a class, `T extends Comparable<T> & Closeable`, and returns its name only. */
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

    /** Runs [read], adding the declaration [name] to a [SourceSyntaxException] that does not name one yet. */
    private fun <T> named(
        name: String,
        read: () -> T,
    ): T =
        try {
            read()
        } catch (e: SourceSyntaxException) {
            throw if (e.declaration == null) SourceSyntaxException(e.reason, e.line, name) else e
        }

    /** Reads the components of a record, `(…)`. */
    private fun components(): List<Parameter> {
        if (!isSymbol("(")) {
            throw syntaxError(expected("'('"))
        }

        return inside(")") { optional(")", ::component) }
    }

    /**
     * Reads a record component: its annotations, its type and its name. Any `Nullable` annotation on it or its type
     * makes the type nullable.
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
     * Returns [type], or an array of it when `...` follows; the type annotations before the `...` are read as well, and
     * a `Nullable` one makes the array nullable. Nothing is read when no `...` follows.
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

    /** Reads the types after `extends` and `implements` in a class header; those after `permits` are skipped. */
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

    /** Reads a class body, `{ … }`: first the constants of an `enum` when [enum], then the declarations. */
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
     * Reads the constants of an `enum` up to and past the `;` after the last, or up to the `}`; their annotations,
     * arguments and bodies are skipped.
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

    /** Reads a constant of an `enum` and returns its name; null when no constant follows. */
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

    /** Whether a module declaration, `module a.b {…}` or `open module a.b {…}`, is at [index]. */
    private fun isModule(): Boolean {
        val at = if (isWord("open")) index + 1 else index
        return isWord("module", at) && isName(at + 1)
    }

    /** Skips the module declaration of a `module-info.java`, which declares no class. */
    private fun module() {
        index += if (isWord("open")) 2 else 1
        qualifiedName()
        block()
    }

    /**
     * Reads a field, method or constructor and returns the properties it declares.
     *
     * These are its constant fields, see [fields], or a parameterless method, see [method]; anything else yields none.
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

    /** Skips a constructor: `Name(…) { … }`, or the compact constructor of a record, `Name { … }`. */
    private fun constructor() {
        index++
        if (isSymbol("(")) {
            skipBrackets()
        }

        throwsClause()
        block()
    }

    /**
     * Reads past a method after its name: its parameters, `throws` clause and body, or its `;` or the `default` value
     * of an annotation interface element.
     *
     * A method with a body that takes no parameters and does not return `void` is returned as a property, like a
     * Kotlin getter; its initializer is the returned value when the body is only `return …;`. Any other method yields
     * null.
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

    /** Reads past the body at [index] and returns the returned value when it holds only `return …;`, else null. */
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

    /** Skips a `throws A, B` clause, if there is one. */
    private fun throwsClause() {
        if (isWord("throws")) {
            index++
            separated(::type)
        }
    }

    /**
     * Reads the fields of one declaration, `Type a = 1, b[];`, and returns the constant ones with a value as
     * properties, with the modifier `const` added.
     *
     * A field is constant when it is `static final` or declared in an interface ([constants]). A constant without a
     * value is left out. The value of a non-constant field is never needed, so the rest of the declaration is skipped
     * up to the `;`, whatever it holds.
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

    /** Skips the rest of a declaration up to and past its `;`, with any brackets on the way. */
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

    /** Reads the expression after the token at [index], such as `=`. */
    private fun expressionAfter(): Expr {
        index++
        return expression()
    }

    /**
     * Reads `[]` pairs and returns how many there are and whether one is annotated `Nullable`.
     *
     * Each pair may have type annotations before it, after a type, `String @Nullable []`, or after a name,
     * `int x @A []`.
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
     * Returns [type] as an array of the [dimensions] written after a name, `int a[]` or `int a()[]`; a `Nullable`
     * annotation on one of them makes it nullable.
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

    /** Skips a block, `{ … }`, which must follow. */
    private fun block() {
        if (!isSymbol("{")) {
            throw syntaxError(expected("'{'"))
        }

        skipBrackets()
    }

    /**
     * Reads a type: a name, qualified or not, with its type arguments and array dimensions.
     *
     * The dimensions are part of the name, such as `byte[]`. A `Nullable` type annotation on it, on one of its parts
     * or on one of its dimensions makes it nullable.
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

    /** Reads past the type annotations at [index] and returns whether one is `Nullable`. */
    private fun typeAnnotations(): Boolean {
        var nullable = false
        while (isAnnotation()) {
            nullable = nullable or isNullable(annotation())
        }

        return nullable
    }

    /** Reads a type argument; a `Nullable` type annotation before it makes it nullable. */
    private fun typeArgument(): TypeRef {
        val nullable = typeAnnotations()
        val argument = if (isSymbol("?")) wildcard() else type()
        return if (nullable) argument.copy(nullable = true) else argument
    }

    /** Runs [read] one or more times, separated by commas, and returns the results. */
    private fun <T> separated(read: () -> T): List<T> {
        val items = mutableListOf(read())
        while (isSymbol(",")) {
            index++
            items += read()
        }

        return items
    }

    /** Runs [read] as [separated] does, or returns an empty list when [closer] follows at once. */
    private fun <T> optional(
        closer: String,
        read: () -> T,
    ): List<T> = if (isSymbol(closer)) emptyList() else separated(read)

    /** Reads a wildcard: `?` as the type `*`, and `? extends T` or `? super T` as `T`. */
    private fun wildcard(): TypeRef {
        index++
        if (look()?.word() !in BOUNDS) {
            return TypeRef(STAR)
        }

        index++
        return type()
    }

    /**
     * Reads an expression: a literal, a name, a class literal, an array initializer, or `+ - * / %` and signs applied
     * to those, in parentheses or not.
     *
     * Any other expression, or one followed by anything but its end, is skipped and returned as [Expr.Other].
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

    /** Whether an expression ends at [index]: at a `,`, `;` or closing bracket, or at the end of the tokens. */
    private fun ends(): Boolean = look()?.let { it.isAnySymbol(ENDS) } ?: true

    private fun sum(): Expr? = operation(setOf("+", "-"), ::product)

    private fun product(): Expr? = operation(setOf("*", "/", "%"), ::unary)

    /** Reads operands with [operand], joined left to right by [operators]; null when an operand has no form. */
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
     * Reads the number after a `-` [sign] when it is `2147483648` or `9223372036854775808L`, and returns the least
     * `int` or `long`; null, with nothing read, for any other.
     *
     * Java allows these digits only right after a `-`, as they are one more than the greatest `int` or `long`.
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
     * Returns a number literal typed as Java types it: a whole number an [Int], or with `L` a [Long]; a floating-point
     * one a [Double], or with `f` a [Float]. Null when it is not a valid number or its type cannot hold it.
     */
    private fun number(token: Token): Expr? {
        val text = token.text.replace("_", "").lowercase()
        val value = if (isFloatingPoint(text)) floatingPoint(text) else whole(text)
        return value?.let { Expr.Literal(it, token.text) }
    }

    private fun isFloatingPoint(text: String): Boolean =
        if (text.startsWith(HEX_PREFIX)) 'p' in text else text.any { it in FLOATING_POINT }

    /**
     * Returns a floating-point number, `1.5`, `1e3`, `2f` or `0x1.8p1`, rounded to its type as the compiler does.
     *
     * Null when the compiler would reject it: too large for its type, or so small that it rounds to 0 while its digits
     * are not all 0.
     */
    private fun floatingPoint(text: String): Number? {
        val digits = text.trimEnd(*SUFFIXES.toCharArray())
        val value: Number = (if (text.endsWith('f')) digits.toFloatOrNull() else digits.toDoubleOrNull()) ?: return null
        val double = value.toDouble()
        val lost = double == 0.0 && mantissa(digits).any { it in NOT_ZERO }
        return value.takeUnless { double.isInfinite() || lost }
    }

    /** Returns the digits of a floating-point number before its exponent, without the `0x` of a hexadecimal one. */
    private fun mantissa(digits: String): String =
        if (digits.startsWith(HEX_PREFIX)) {
            digits.drop(HEX_PREFIX.length).substringBefore('p')
        } else {
            digits.substringBefore('e')
        }

    /**
     * Returns a whole number: decimal, `0x`, `0b`, or octal after a `0`; null when it does not fit its type.
     *
     * Like the compiler, a hexadecimal, binary or octal number may fill all bits of an `int`, or with `L` of a `long`,
     * so `0xFFFFFFFF` is -1; a decimal one may be at most the greatest value.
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

    /** Returns the radix of a whole number and its digits after the prefix of that radix. */
    private fun radix(number: String): Pair<Int, String> {
        val prefix = RADIXES.entries.firstOrNull { number.startsWith(it.key) }
        return when {
            prefix != null -> prefix.value to number.drop(prefix.key.length)
            number.length > 1 && number.startsWith('0') -> OCTAL to number.drop(1)
            else -> DECIMAL to number
        }
    }

    /** Reads `true`, `false`, `null`, a name or a class literal; null for a call. */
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

    /** Whether `.name` is at [at], with a name other than `class`. */
    private fun isMember(at: Int): Boolean {
        if (!isSymbol(".", at)) {
            return false
        }

        val name = tokens.getOrNull(at + 1)?.word()
        return name != null && name != "class"
    }

    /** Reads a parenthesized expression, `(…)`, or an array initializer, `{…}`; null for anything else. */
    private fun grouped(token: Token): Expr? =
        when (token.text) {
            "(" -> items(")")?.takeIf { it.first.size == 1 }?.first?.single()
            "{" -> items("}")?.let { Expr.Array(it.first, it.second) }
            else -> null
        }

    /**
     * Reads the comma-separated expressions in the bracket at [index] up to [close], and returns them with the text of
     * the whole; null when one of them has no form.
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
     * Skips an expression, up to a `,`, `;` or closing bracket outside its own brackets.
     *
     * Type arguments in it, such as those of `new HashMap<String, Integer>()` or `List.<String>of()`, are skipped as a
     * whole, so their `,` does not end the expression.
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
     * Whether the `<` at [index] opens type arguments rather than being a comparison.
     *
     * It does right after `.` or `::`, or when its matching `>` is followed by `(` or `::` with only what a type holds
     * in between. An annotation, or a wildcard `?` after `<` or `,`, never occurs in an expression, so either one
     * decides it at once, as in `new Map.Entry<?, ?>[3]`.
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

    /** Whether the token at [at] occurs only in type arguments: an annotation, or a wildcard. */
    private fun isTypeArgumentOnly(at: Int): Boolean = isSymbol("@", at) || isWildcard(at)

    /** Whether the token at [at] is a wildcard `?`: one after `<` or `,`, where a `?` of an expression never is. */
    private fun isWildcard(at: Int): Boolean = isSymbol("?", at) && isAnySymbol(at - 1, WILDCARD_AFTER)

    /** Skips `<…>` with everything nested in it. */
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

    /** Moves past [symbol] and returns true; false, with nothing read, when it does not follow. */
    private fun skipSymbol(symbol: String): Boolean {
        val follows = isSymbol(symbol)
        if (follows) {
            index++
        }

        return follows
    }

    /** Skips the brackets at [index], `(…)`, `[…]` or `{…}`, with all they hold. */
    private fun skipBrackets() {
        val open = ArrayDeque<Token>()
        do {
            val token = tokens.getOrNull(index)
            when {
                token == null -> throw unclosed(BRACKETS.getValue(open.last().text), open.last())
                token.type != TokenType.SYMBOL -> Unit
                token.text in OPENING -> open.addLast(token)
                token.text in CLOSING -> matches(BRACKETS.getValue(open.removeLast().text))
            }

            index++
        } while (open.isNotEmpty())
    }

    /** Throws unless the token at [index] is [closer], the bracket that closes an open one. */
    private fun matches(closer: String) {
        if (!isSymbol(closer)) {
            throw syntaxError(expected("'$closer'"))
        }
    }

    /** Runs [read] inside the bracket at [index] and then moves past its [closer]. */
    private fun <T> inside(
        closer: String,
        read: () -> T,
    ): T {
        val open = tokens[index++]
        val result = read()
        close(closer, open)
        return result
    }

    /** Moves past [closer], the bracket that closes [opening]; throws when it is missing. */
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

    /** Reads the name at [index]; throws, expecting [what], when no name is there. */
    private fun name(what: String): Token {
        val token = look()
        if (token?.type != TokenType.IDENTIFIER) {
            throw syntaxError(expected(what))
        }

        index++
        return token
    }

    private fun look(): Token? = tokens.getOrNull(index)

    /** Whether a token other than [closer] is at [index]: something to read before it. */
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

    /** Returns the tokens from [start] up to [end] as text, with a space only between adjacent names or literals. */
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

    /** Returns the message that [what] was expected at [index] but something else was found, and its line. */
    private fun expected(what: String): Pair<String, Int> {
        // Only a token read before can bring the parser to the end.
        val token = tokens.getOrNull(index) ?: return "$what expected, but the file ends" to tokens.last().line
        return "$what expected, but found ${token.shown}" to token.line
    }

    private fun syntaxError(reasonAndLine: Pair<String, Int>) =
        SourceSyntaxException(reasonAndLine.first, reasonAndLine.second)

    /** Creates the error for a file that ends before [closer], reported at the line of [opening]. */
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

        /** The digits of a mantissa that make it other than 0. */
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

        /** The least `int` and `long`, keyed by the digits after their `-`. */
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
         * What comes right before the type arguments of a generic method call or method reference: `List.<String>of()`.
         */
        val CALLS = setOf(".", "::")

        /** What follows the type arguments of a constructor call or method reference: `new A<B>()`, `A<B>::c`. */
        val CALLS_AFTER = setOf("(", "::")

        /** The symbols type arguments may hold, besides names. */
        val IN_TYPE_ARGUMENTS = setOf("<", ">", ",", ".", "?", "[", "]", "&")

        /** The symbols a wildcard `?` follows in type arguments. */
        val WILDCARD_AFTER = setOf("<", ",")
        val TYPE_ARGUMENT_TOKENS = setOf(TokenType.IDENTIFIER, TokenType.SYMBOL)
    }
}

/** Whether an annotation is named `Nullable`, of whichever library: JSpecify, Jakarta, JetBrains, Spring or another. */
internal fun isNullable(usage: Annotation): Boolean = usage.name.substringAfterLast('.') == "Nullable"

private fun Token.isAnySymbol(symbols: Set<String>): Boolean = type == TokenType.SYMBOL && text in symbols

/** Returns the value of a string or character literal token. */
private fun Token.value(): String = (parts.single() as StringPart.Text).value
