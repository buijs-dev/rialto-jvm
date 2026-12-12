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
 * Reads the tokens of a Java source into a [SourceFile] by the grammar of Java. Declarations of classes, interfaces,
 * enums, records and annotation interfaces are read in full, with their annotations, components, types and constant
 * fields; the bodies of methods, constructors and initializers are read past by their brackets. A method with a body
 * that takes no parameters and returns a value is a property, as a getter is in Kotlin, such as `wire()`. The one
 * argument of an annotation without a name is its `value`, as Java reads it. What does not read as Java is a
 * [SourceSyntaxException], with the declaration it is in.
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
                expect(";")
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

    /** What a body or a file declares. */
    private class Body(
        val entries: List<String> = emptyList(),
        val classes: List<ClassDecl> = emptyList(),
        val properties: List<PropertyDecl> = emptyList(),
    )

    /** `package a.b;`, after the annotations of a `package-info.java`, as `a.b`; empty without one. */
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
        expect(";")
        return name
    }

    /** `import a.b.C;`, `import a.b.*;` or one of those `static`, after its `import`. */
    private fun import(): Import {
        val static = isWord("static")
        if (static) {
            index++
        }

        val path = qualifiedName()
        val all = isSymbol(".")
        if (all) {
            index++
            expect("*")
        }

        expect(";")
        return Import(path.joinToString("."), all = all, static = static)
    }

    /** `a.b.c`, up to a `.` that no name follows. */
    private fun qualifiedName(): List<String> {
        val path = mutableListOf(name("a name").text)
        while (isSymbol(".") && isName(index + 1)) {
            path += tokens[index + 1].text
            index += 2
        }

        return path
    }

    /**
     * The declarations up to the end of the file or, when [closed], up to the `}` of a body. In the body of an
     * interface the fields are [constants].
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

    /** The modifiers and annotations before a declaration or a component. */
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

    /** Whether `non-sealed` is at [index], three tokens. */
    private fun isNonSealed(): Boolean {
        val hyphenated = isWord("non") && isSymbol("-", index + 1)
        return hyphenated && isWord("sealed", index + 2)
    }

    /** Whether an annotation is at [index]: `@`, but not of `@interface`. */
    private fun isAnnotation(): Boolean = isSymbol("@") && !isWord("interface", index + 1)

    /** `@A`, `@a.b.A`, `@A(v)` or `@A(k = v, …)`. */
    private fun annotation(): Annotation {
        val at = tokens[index++]
        val name = qualifiedName().joinToString(".")
        val arguments = if (isSymbol("(")) inside(")") { optional(")", ::argument) } else emptyList()
        return Annotation(name, at.line, arguments)
    }

    /** An argument of an annotation: by name, or else the one argument, which Java passes as `value`. */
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
        val name = name("a name").text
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

    /** The name of a type parameter of a class, `T extends Comparable<T> & Closeable`; its bounds are read past. */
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

    /** [read], with the name of the declaration it reads in a [SourceSyntaxException] that has none yet. */
    private fun <T> named(
        name: String,
        read: () -> T,
    ): T =
        try {
            read()
        } catch (e: SourceSyntaxException) {
            throw if (e.declaration == null) SourceSyntaxException(e.reason, e.line, name) else e
        }

    /** The components of a record, `(…)`. */
    private fun components(): List<Parameter> {
        if (!isSymbol("(")) {
            throw syntaxError(expected("'('"))
        }

        return inside(")") { optional(")", ::component) }
    }

    /** A component: its annotations, its type, nullable with an annotation `Nullable`, and its name. */
    private fun component(): Parameter {
        val annotations = mutableListOf<Annotation>()
        modifiersAndAnnotations(mutableSetOf(), annotations)
        val type = varargs(type())
        val name = name("a component name")
        val nullable = type.nullable || annotations.any(::isNullable)
        return Parameter(name.text, name.line, type.copy(nullable = nullable), annotations)
    }

    /** [type], or an array of it when `...` follows, with type annotations before that, which [index] moves past. */
    private fun varargs(type: TypeRef): TypeRef {
        val start = index
        val nullable = typeAnnotations()
        if (!isSymbol("...")) {
            index = start
            return type
        }

        index++
        return TypeRef(type.name + "[]", type.arguments, type.nullable or nullable)
    }

    /** The types after `extends` and `implements` in a header; the types after `permits` are read past. */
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

    /** `{ … }`: the constants of an `enum` when [enum], then the declarations. */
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

    /** The constants of an `enum`, up to the `;` or `}` after the last; their arguments and bodies are read past. */
    private fun enumConstants(): List<String> {
        val entries = mutableListOf<String>()
        while (true) {
            while (isAnnotation()) {
                annotation()
            }

            if (!isName(index)) {
                break
            }

            entries += tokens[index++].text
            if (isSymbol("(")) {
                skipBrackets()
            }

            if (isSymbol("{")) {
                skipBrackets()
            }

            if (!isSymbol(",")) {
                break
            }

            index++
        }

        if (isSymbol(";")) {
            index++
        } else if (!isSymbol("}")) {
            throw syntaxError(expected("',', ';' or '}'"))
        }

        return entries
    }

    /** Whether a module declaration, `module a.b {…}` or `open module a.b {…}`, is at [index]. */
    private fun isModule(): Boolean {
        val at = if (isWord("open")) index + 1 else index
        return isWord("module", at) && isName(at + 1)
    }

    /** A module declaration of a `module-info.java`, read past: it declares no class. */
    private fun module() {
        index += if (isWord("open")) 2 else 1
        qualifiedName()
        block()
    }

    /**
     * A field, method or constructor of a body: the constants among its fields, or a method without parameters
     * that only returns a value, as the value of a property.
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
        val name = name("a name")
        return if (isSymbol("(")) {
            listOfNotNull(method(type, name, modifiers))
        } else {
            fields(type, name, modifiers, constants)
        }
    }

    /** A constructor, read past: `Name(…) { … }`, or the compact constructor of a record, `Name { … }`. */
    private fun constructor() {
        index++
        if (isSymbol("(")) {
            skipBrackets()
        }

        throwsClause()
        block()
    }

    /**
     * A method, read past: its parameters, its `throws` and its body, or the `;` or `default` value of an element
     * of an annotation interface. A method with a body that takes no parameters and returns a value is a property,
     * as a getter is in Kotlin: with the value its body returns when the body does nothing else.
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
                expect(";")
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

    /** The body at [index], read past: the value it returns when it holds only `return …;`, else null. */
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

    /** `throws A, B`, read past. */
    private fun throwsClause() {
        if (isWord("throws")) {
            index++
            separated(::type)
        }
    }

    /**
     * The fields of one declaration, `Type a = 1, b[];`: those that are constant, with their values, as properties.
     * The value of a field that is no constant is never needed, so it is read past to the `;`, whatever it holds.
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
            if (!constant && isSymbol("=")) {
                skipDeclaration()
                return emptyList()
            }

            val initializer = if (isSymbol("=")) expressionAfter() else null
            if (initializer != null) {
                fields += PropertyDecl(name.text, name.line, modifiers + CONST, initializer, declared)
            }

            if (!isSymbol(",")) {
                break
            }

            index++
            name = name("a field name")
        }

        expect(";")
        return fields
    }

    /** Reads past the rest of a declaration, up to and past its `;`, with the brackets on the way. */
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

    /** The expression after the token at [index], such as `=`. */
    private fun expressionAfter(): Expr {
        index++
        return expression()
    }

    /**
     * `[]` pairs, each after its type annotations, as `String @Nullable []`, or after a name, as `int x @A []`: how many,
     * and whether an annotation on one of them is `Nullable`.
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
     * [type] as an array of the [dimensions] written after a name, `int a[]` or `int a()[]`: their number, and whether
     * an annotation on one makes it nullable.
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

    /** A block, `{ … }`, read past. */
    private fun block() {
        if (!isSymbol("{")) {
            throw syntaxError(expected("'{'"))
        }

        skipBrackets()
    }

    /**
     * A type: a name, qualified or not, with its type arguments and array dimensions, as one type named as written,
     * such as `byte[]`. A type annotation `Nullable`, on it or on one of its parts, makes it nullable.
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

    /** The type annotations at [index], read past: whether one is `Nullable`. */
    private fun typeAnnotations(): Boolean {
        var nullable = false
        while (isAnnotation()) {
            nullable = nullable or isNullable(annotation())
        }

        return nullable
    }

    /** A type argument, nullable with a type annotation `Nullable` before it. */
    private fun typeArgument(): TypeRef {
        val nullable = typeAnnotations()
        val argument = if (isSymbol("?")) wildcard() else type()
        return if (nullable) argument.copy(nullable = true) else argument
    }

    /** What [read] reads, one or more times, separated by commas. */
    private fun <T> separated(read: () -> T): List<T> {
        val items = mutableListOf(read())
        while (isSymbol(",")) {
            index++
            items += read()
        }

        return items
    }

    /** What [read] reads, separated by commas, or nothing when [closer] follows. */
    private fun <T> optional(
        closer: String,
        read: () -> T,
    ): List<T> = if (isSymbol(closer)) emptyList() else separated(read)

    /** `?` as the type `*`; `? extends T` and `? super T` as `T`. */
    private fun wildcard(): TypeRef {
        index++
        if (look()?.word() !in BOUNDS) {
            return TypeRef(STAR)
        }

        index++
        return type()
    }

    /**
     * An expression: a literal, a name, a class literal, an array initializer, or arithmetic and concatenation of
     * those, in parentheses or not. Any other expression is read past and is [Expr.Other].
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

    /** Operands of [operand], joined left to right by [operators]. */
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
     * `-2147483648` or `-9223372036854775808L` after [sign]: the least `int` or `long`, whose digits Java takes only
     * after a `-`, as they are one more than the greatest. Null for any other.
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
     * A number as Java types it: whole an [Int], or with `L` a [Long]; floating-point a [Double], or with `f` a
     * [Float]. Null when it is no number, or one its type does not hold.
     */
    private fun number(token: Token): Expr? {
        val text = token.text.replace("_", "").lowercase()
        val value = if (isFloatingPoint(text)) floatingPoint(text) else whole(text)
        return value?.let { Expr.Literal(it, token.text) }
    }

    private fun isFloatingPoint(text: String): Boolean =
        if (text.startsWith(HEX_PREFIX)) 'p' in text else text.any { it in FLOATING_POINT }

    /**
     * `1.5`, `1e3`, `2f` or `0x1.8p1`, rounded to its type as the compiler does; null when it is too large for it, or
     * too small, rounded to 0 where its digits are not.
     */
    private fun floatingPoint(text: String): Number? {
        val digits = text.trimEnd(*SUFFIXES.toCharArray())
        val value: Number = (if (text.endsWith('f')) digits.toFloatOrNull() else digits.toDoubleOrNull()) ?: return null
        val double = value.toDouble()
        val lost = double == 0.0 && mantissa(digits).any { it in NOT_ZERO }
        return value.takeUnless { double.isInfinite() || lost }
    }

    /** The digits of a floating-point number before its exponent, without the `0x` of a hexadecimal one. */
    private fun mantissa(digits: String): String =
        if (digits.startsWith(HEX_PREFIX)) {
            digits.drop(HEX_PREFIX.length).substringBefore('p')
        } else {
            digits.substringBefore('e')
        }

    /**
     * A whole number: decimal, `0x`, `0b`, or octal after a `0`. Like the compiler, a hexadecimal, binary or octal
     * one fills the bits of an `int`, or with `L` of a `long`, so `0xFFFFFFFF` is -1; a decimal one is at most the
     * greatest.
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

    /** The radix of a whole number and its digits after the prefix of that radix. */
    private fun radix(number: String): Pair<Int, String> {
        val prefix = RADIXES.entries.firstOrNull { number.startsWith(it.key) }
        return when {
            prefix != null -> prefix.value to number.drop(prefix.key.length)
            number.length > 1 && number.startsWith('0') -> OCTAL to number.drop(1)
            else -> DECIMAL to number
        }
    }

    /** `true`, `false`, `null`, a name or a class literal; null for a call. */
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

    /** `(…)` around an expression, or an array initializer, `{…}`. */
    private fun grouped(token: Token): Expr? =
        when (token.text) {
            "(" -> items(")")?.takeIf { it.first.size == 1 }?.first?.single()
            "{" -> items("}")?.let { Expr.Array(it.first, it.second) }
            else -> null
        }

    /** The expressions in the bracket at [index] up to [close], and the text of all; null when one has no form. */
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
     * Reads past an expression: up to a `,`, `;` or closing bracket outside its own brackets. Type arguments in it,
     * such as those of `new HashMap<String, Integer>()` or `List.<String>of()`, are read past as such, so their `,`
     * ends nothing.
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
     * Whether the `<` at [index] opens type arguments: after `.` or `::`, or when its `>` is followed by `(` or `::`,
     * with only what a type holds in between. An annotation, or a wildcard `?` after `<` or `,`, is in no expression,
     * so either makes it type arguments at once, as those of `new Map.Entry<?, ?>[3]`.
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

    /** Whether the token at [at] is found in type arguments only: an annotation, or a wildcard. */
    private fun isTypeArgumentOnly(at: Int): Boolean = isSymbol("@", at) || isWildcard(at)

    /** Whether the token at [at] is a wildcard `?`: one after `<` or `,`, where a `?` of an expression never is. */
    private fun isWildcard(at: Int): Boolean = isSymbol("?", at) && isAnySymbol(at - 1, WILDCARD_AFTER)

    /** `<…>` read past, with what is nested in it. */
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

    /** The brackets at [index], `(…)`, `[…]` or `{…}`, read past with all they hold. */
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

    /** Fails unless the token at [index] is [closer], the bracket that closes an open one. */
    private fun matches(closer: String) {
        if (!isSymbol(closer)) {
            throw syntaxError(expected("'$closer'"))
        }
    }

    /** [read] inside the bracket at [index], up to its [closer]. */
    private fun <T> inside(
        closer: String,
        read: () -> T,
    ): T {
        val open = tokens[index++]
        val result = read()
        close(closer, open)
        return result
    }

    /** Moves past [closer], the bracket that closes [open]. */
    private fun close(
        closer: String,
        open: Token,
    ) {
        look() ?: throw unclosed(closer, open)
        expect(closer)
    }

    private fun expect(symbol: String) {
        if (!isSymbol(symbol)) {
            throw syntaxError(expected("'$symbol'"))
        }

        index++
    }

    /** The name at [index], which the cursor moves past. */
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

    /** The tokens from [start] up to [end] as written. */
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

    /** What the parser expected at [index], and what it found there instead. */
    private fun expected(what: String): Pair<String, Int> {
        // Only a token read before can bring the parser to the end.
        val token = tokens.getOrNull(index) ?: return "$what expected, but the file ends" to tokens.last().line
        return "$what expected, but found ${token.shown}" to token.line
    }

    private fun syntaxError(reasonAndLine: Pair<String, Int>) =
        SourceSyntaxException(reasonAndLine.first, reasonAndLine.second)

    /** The end of the tokens before [closer], the bracket that closes [open]. */
    private fun unclosed(
        closer: String,
        open: Token,
    ) = SourceSyntaxException("'$closer' expected, but the file ends", open.line)

    private companion object {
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

        /** The least `int` and `long` by the digits after their `-`. */
        val LEAST: Map<String, Number> = mapOf("2147483648" to Int.MIN_VALUE, "9223372036854775808l" to Long.MIN_VALUE)

        val LITERALS = mapOf("true" to true, "false" to false, "null" to null)
        val RADIXES = mapOf(HEX_PREFIX to 16, "0b" to 2)

        val BRACKETS = mapOf("(" to ")", "[" to "]", "{" to "}")
        val OPENING = BRACKETS.keys
        val CLOSING = BRACKETS.values.toSet()
        val ENDS = CLOSING + setOf(",", ";")
        val ANGLES = mapOf("<" to 1, ">" to -1)
        val WORDS = setOf(TokenType.IDENTIFIER, TokenType.NUMBER, TokenType.STRING, TokenType.CHARACTER)

        /** What comes before type arguments of a call, and after those of `new` or a method reference. */
        val CALLS = setOf(".", "::")
        val CALLS_AFTER = setOf("(", "::")

        /** What type arguments may hold, besides names. */
        val IN_TYPE_ARGUMENTS = setOf("<", ">", ",", ".", "?", "[", "]", "&")

        /** What a wildcard `?` follows in type arguments. */
        val WILDCARD_AFTER = setOf("<", ",")
        val TYPE_ARGUMENT_TOKENS = setOf(TokenType.IDENTIFIER, TokenType.SYMBOL)
    }
}

/** Whether an annotation is a `Nullable`, of whichever library: JSpecify, Jakarta, JetBrains, Spring or another. */
internal fun isNullable(annotation: Annotation): Boolean = annotation.name.substringAfterLast('.') == "Nullable"

private fun Token.isAnySymbol(symbols: Set<String>): Boolean = type == TokenType.SYMBOL && text in symbols

/** The value of a string or character literal. */
private fun Token.value(): String = (parts.single() as StringPart.Text).value
