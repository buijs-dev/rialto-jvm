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
 * Reads the tokens of a Kotlin source into a [SourceFile] by the grammar of Kotlin. Declarations of classes,
 * constructors, annotations, types and properties are read in full; functions, bodies of functions and expressions
 * other than constant ones are read past, by their brackets and line breaks. What does not read as Kotlin is a
 * [SourceSyntaxException], with the declaration it is in.
 */
internal class KotlinParser(
    private val tokens: List<Token>,
    private val docs: Map<Int, String> = emptyMap(),
) {
    private var index = 0

    /** The brackets open around the cursor: inside one, a line break means nothing. */
    private var depth = 0

    fun file(path: Path): SourceFile {
        skipSeparators()
        while (isFileAnnotation()) {
            annotation()
            skipSeparators()
        }

        val packageName = if (isWord("package")) header() else ""
        val imports = mutableListOf<Import>()
        while (isWord("import")) {
            imports += import()
        }

        val body = members(closed = false)
        return SourceFile(
            path = path,
            language = SourceLanguage.KOTLIN,
            packageName = packageName,
            imports = imports,
            classes = body.classes,
            properties = body.properties,
            aliases = body.aliases,
        )
    }

    /** The expression of a string template, which is all its tokens are. */
    fun template(): Expr {
        depth = 1
        val expression = expression(statement = false)
        return expression.takeIf { current() == null } ?: Expr.Other(text(0, tokens.size))
    }

    /** What a body or a file declares. */
    private class Body(
        val entries: List<String> = emptyList(),
        val classes: List<ClassDecl> = emptyList(),
        val properties: List<PropertyDecl> = emptyList(),
        val aliases: List<AliasDecl> = emptyList(),
    )

    private fun isFileAnnotation(): Boolean = isSymbol("@") && isWord("file", index + 1)

    /** `package a.b` as `a.b`. */
    private fun header(): String {
        index++
        val name = qualifiedName().joinToString(".")
        skipSeparators()
        return name
    }

    private fun import(): Import {
        index++
        val path = qualifiedName()
        val all = isSymbol(".")
        if (all) {
            index++
            expect("*")
        }

        val alias = if (isWord("as")) name("a name after 'as'", 1).text else null
        skipSeparators()
        return Import(path.joinToString("."), alias, all)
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

    /** The declarations up to the end of the file or, when [closed], up to the `}` of a body. */
    private fun members(closed: Boolean): Body {
        val classes = mutableListOf<ClassDecl>()
        val properties = mutableListOf<PropertyDecl>()
        val aliases = mutableListOf<AliasDecl>()
        while (true) {
            skipSeparators()
            val ends = closed && isSymbol("}")
            if (ends || index >= tokens.size) {
                return Body(classes = classes, properties = properties, aliases = aliases)
            }

            member(classes, properties, aliases)
        }
    }

    private fun member(
        classes: MutableList<ClassDecl>,
        properties: MutableList<PropertyDecl>,
        aliases: MutableList<AliasDecl>,
    ) {
        val start = index
        val modifiers = mutableSetOf<String>()
        val annotations = mutableListOf<Annotation>()
        modifiersAndAnnotations(modifiers, annotations)
        val keyword = tokens.getOrNull(index)?.word()
        when (keyword) {
            in KINDS -> {
                classes += classDecl(start, modifiers, annotations)
            }
            "fun" -> {
                if (isWord("interface", index + 1)) {
                    index++
                    classes += classDecl(start, modifiers + "fun", annotations)
                } else {
                    function()
                }
            }
            in PROPERTY -> {
                properties += property(modifiers)
            }
            "typealias" -> {
                aliases += typeAlias(modifiers)
            }
            "init" -> {
                index++
                block()
            }
            "constructor" -> {
                constructor()
            }
            else -> {
                throw syntaxError(expected("a declaration"))
            }
        }
    }

    /** The modifiers and annotations before a declaration or a parameter, over as many lines as they take. */
    private fun modifiersAndAnnotations(
        modifiers: MutableSet<String>,
        annotations: MutableList<Annotation>,
    ) {
        while (true) {
            when {
                isSymbol("@") -> annotations += annotation()
                isModifier() -> modifiers += tokens[index++].text
                isContext() -> skipContext()
                else -> return
            }

            skipNewlines()
        }
    }

    /** Whether the token at [index] is a modifier: a modifier keyword, followed by a name or an annotation. */
    private fun isModifier(): Boolean {
        val next = significant(index + 1, 1)
        val modifier = tokens.getOrNull(index)?.word() in MODIFIERS
        val declares = next.type == TokenType.IDENTIFIER || next.text == "@"
        return modifier && declares
    }

    /** Whether `context(…)` is at [index]: context parameters, or the context receivers before them. */
    private fun isContext(): Boolean = isWord("context") && isSymbol("(", index + 1)

    private fun skipContext() {
        index++
        skipBrackets()
    }

    /** `@A`, `@A(…)`, `@target:A(…)` or `@[A B(…)]`: the annotations it holds, without their target. */
    private fun annotation(): List<Annotation> {
        val at = tokens[index++]
        if (isSymbol(":", index + 1)) {
            index += 2
        }

        if (!isSymbol("[")) {
            return listOf(annotationEntry(at.line))
        }

        val open = tokens[index++]
        val annotations = mutableListOf<Annotation>()
        depth++
        while (before("]")) {
            annotations += annotationEntry(at.line)
        }

        close("]", open)
        depth--
        return annotations
    }

    private fun annotationEntry(line: Int): Annotation {
        val name = qualifiedName().joinToString(".")
        if (isSymbol("<")) {
            skipAngles()
        }

        val arguments = if (isSymbol("(")) inside(")") { arguments() } else emptyList()
        return Annotation(name, line, arguments)
    }

    /** The arguments of an annotation, by name or by position, each with or without a spread operator, `*`. */
    private fun arguments(): List<Argument> {
        val arguments = mutableListOf<Argument>()
        while (before(")")) {
            val named = isName(index) && significant(index + 1, 1).isSymbol("=")
            val name = if (named) name("a name").text else null
            if (named) {
                expect("=")
            }

            val spread = isSymbol("*")
            if (spread) {
                index++
            }

            arguments += Argument(name, expression(statement = false), spread)
            if (!isSymbol(",")) {
                break
            }

            index++
        }

        return arguments
    }

    private fun classDecl(
        start: Int,
        modifiers: Set<String>,
        annotations: List<Annotation>,
    ): ClassDecl {
        val keyword = tokens[index++]
        val kind = KINDS.getValue(keyword.text)
        val named = kind != ClassKind.OBJECT || isName(index)
        val name = if (named) name("a name").text else COMPANION
        // Before the constructor and the body, whose documentation is not the class's.
        val doc = (start..index).firstNotNullOfOrNull { docs[it] }
        return named(name) {
            val typeParameters = if (isSymbol("<")) inside(">") { typeParameters() } else emptyList()
            val constructor = primaryConstructor()
            val supertypes = supertypes()
            constraints()
            val body = if (isPastNewlines("{")) body("enum" in modifiers) else Body()
            ClassDecl(
                kind = kind,
                name = name,
                line = keyword.line,
                modifiers = modifiers,
                annotations = annotations,
                doc = doc,
                constructor = constructor,
                supertypes = supertypes,
                entries = body.entries,
                classes = body.classes,
                properties = body.properties,
                typeParameters = typeParameters,
                aliases = body.aliases,
            )
        }
    }

    /** The names of the type parameters of a class, `<in T : Any, U>`; what else each declares is read past. */
    private fun typeParameters(): List<String> {
        val names = mutableListOf<String>()
        while (before(">")) {
            while (isSymbol("@")) {
                annotation()
            }

            if (current()?.word() in VARIANCE && isName(index + 1)) {
                index++
            }

            names += name("a type parameter").text
            if (isSymbol(":")) {
                index++
                type()
            }

            if (!isSymbol(",")) {
                break
            }

            index++
        }

        return names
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

    /**
     * `(…)`, also at the next line, or `private constructor(…)` or `@Inject constructor(…)` on the line of the class
     * name; null without one.
     */
    private fun primaryConstructor(): List<Parameter>? {
        val start = index
        modifiersAndAnnotations(mutableSetOf(), mutableListOf())
        if (isWord("constructor")) {
            index++
        } else {
            index = start
            parametersPastNewlines()
        }

        return if (isSymbol("(")) inside(")") { parameters() } else null
    }

    /** Moves to the `(` of a primary constructor at a later line: no other declaration starts with one. */
    private fun parametersPastNewlines() {
        if (isPastNewlines("(")) {
            skipNewlines()
        }
    }

    private fun parameters(): List<Parameter> {
        val parameters = mutableListOf<Parameter>()
        while (before(")")) {
            parameters += parameter()
            if (!isSymbol(",")) {
                break
            }

            index++
        }

        return parameters
    }

    private fun parameter(): Parameter {
        val doc = docs[index]
        val modifiers = mutableSetOf<String>()
        val annotations = mutableListOf<Annotation>()
        modifiersAndAnnotations(modifiers, annotations)
        val property = current()?.word() in PROPERTY
        if (property) {
            index++
        }

        val name = name("a parameter")
        expect(":")
        val type = type()
        if (isSymbol("=")) {
            index++
            skipExpression(statement = false)
        }

        return Parameter(
            name = name.text,
            line = name.line,
            type = type,
            annotations = annotations,
            vararg = "vararg" in modifiers,
            property = property,
            doc = doc,
        )
    }

    /** The types after `:` in a class header; the arguments of a superclass and a delegate are read past. */
    private fun supertypes(): List<TypeRef> {
        if (!isPastNewlines(":")) {
            return emptyList()
        }

        val supertypes = mutableListOf<TypeRef>()
        do {
            skipNewlines()
            index++
            skipNewlines()
            while (isSymbol("@")) {
                annotation()
            }

            supertypes += type()
            if (isSymbol("(")) {
                skipBrackets()
            }

            if (isWord("by")) {
                index++
                skipNewlines()
                qualifiedName()
                if (isSymbol("(")) {
                    skipBrackets()
                }
            }
        } while (isPastNewlines(","))

        return supertypes
    }

    /** `where T : A, U : B`, read past. */
    private fun constraints() {
        if (!isPastNewlines("where")) {
            return
        }

        do {
            skipNewlines()
            index++
            skipNewlines()
            name("a type parameter")
            expect(":")
            type()
        } while (isPastNewlines(","))
    }

    /** `{ … }`: the entries of an `enum class` when [enum], then the declarations. */
    private fun body(enum: Boolean): Body {
        skipNewlines()
        val open = tokens[index++]
        val saved = depth
        depth = 0
        val entries = if (enum) entries() else emptyList()
        val members = members(closed = true)
        close("}", open)
        depth = saved
        return Body(entries, members.classes, members.properties, members.aliases)
    }

    /** The entries of an `enum class`, up to the `;` or `}` after the last; their arguments and bodies are read past. */
    private fun entries(): List<String> {
        val entries = mutableListOf<String>()
        while (true) {
            skipNewlines()
            while (isSymbol("@")) {
                annotation()
                skipNewlines()
            }

            if (!isName(index)) {
                break
            }

            entries += tokens[index++].text
            if (isSymbol("(")) {
                skipBrackets()
            }

            if (isPastNewlines("{")) {
                skipNewlines()
                skipBrackets()
            }

            if (!isPastNewlines(",")) {
                break
            }

            skipNewlines()
            index++
        }

        if (isPastNewlines(";")) {
            skipNewlines()
            index++
        }

        return entries
    }

    /** A property: its name, and its initializer or else the value its getter returns. */
    private fun property(modifiers: Set<String>): PropertyDecl {
        index++
        if (isSymbol("<")) {
            skipAngles()
        }

        // A destructuring declaration, `val (a, b) = …`, is no property: Kotlin allows it only in a function.
        var name = name("a property name")
        while (isSymbol("<") || isAnySymbol(RECEIVER)) {
            if (isSymbol("<")) {
                skipAngles()
            } else {
                name = name("a property name", 1)
            }
        }

        return named(name.text) {
            val type =
                if (isSymbol(":")) {
                    index++
                    type()
                } else {
                    null
                }

            val initializer =
                when {
                    isPastNewlines("=") -> {
                        value()
                    }
                    isPastNewlines("by") -> {
                        value()
                        null
                    }
                    else -> {
                        null
                    }
                }

            val getter = accessors()
            PropertyDecl(name.text, name.line, modifiers, initializer ?: getter, type)
        }
    }

    /** The expression after `=` or `by`, past the line breaks around it. */
    private fun value(): Expr {
        skipNewlines()
        index++
        skipNewlines()
        return expression(statement = true)
    }

    /** The getter and setter after a property; the value the getter returns, when it has the form `get() = …`. */
    private fun accessors(): Expr? {
        var getter: Expr? = null
        while (true) {
            val start = index
            if (isPastNewlines(";")) {
                skipNewlines()
                index++
            }

            skipNewlines()
            modifiersAndAnnotations(mutableSetOf(), mutableListOf())
            val accessor = tokens.getOrNull(index)?.word()
            if (accessor !in ACCESSORS) {
                index = start
                return getter
            }

            index++
            if (isSymbol("(")) {
                skipBrackets()
            }

            if (isSymbol(":")) {
                index++
                type()
            }

            when {
                isPastNewlines("=") -> {
                    value().also {
                        if (accessor == "get") {
                            getter = it
                        }
                    }
                }
                isPastNewlines("{") -> {
                    block()
                }
            }
        }
    }

    /** A function, read past: its signature, and its body or the expression it returns. */
    private fun function() {
        index++
        if (isSymbol("<")) {
            skipAngles()
        }

        // A function has a name, so a `(` first opens a receiver in parentheses: `fun ((Int) -> Unit).twice()`.
        if (isSymbol("(")) {
            type()
        }

        while (!isSymbol("(")) {
            when (tokens.getOrNull(index)?.text) {
                "<" -> skipAngles()
                ".", "?.", "?" -> index++
                else -> name("'('")
            }
        }

        skipBrackets()
        if (isPastNewlines(":")) {
            skipNewlines()
            index++
            type()
        }

        constraints()
        when {
            isPastNewlines("{") -> block()
            isPastNewlines("=") -> value()
        }
    }

    /** `typealias A<T> = B`, read past, but for its name. */
    private fun typeAlias(modifiers: Set<String>): AliasDecl {
        index++
        val name = name("a name").text
        if (isSymbol("<")) {
            skipAngles()
        }

        skipNewlines()
        expect("=")
        skipNewlines()
        type()
        return AliasDecl(name, "private" in modifiers)
    }

    /** A secondary constructor, read past: its parameters, its call of another constructor, and its body. */
    private fun constructor() {
        index++
        if (!isSymbol("(")) {
            throw syntaxError(expected("'('"))
        }

        skipBrackets()
        if (isPastNewlines(":")) {
            skipNewlines()
            index++
            skipNewlines()
            name("'this' or 'super'")
            if (isSymbol("(")) {
                skipBrackets()
            } else {
                throw syntaxError(expected("'('"))
            }
        }

        if (isPastNewlines("{")) {
            block()
        }
    }

    /** A block, `{ … }`, past the line breaks before it. */
    private fun block() {
        skipNewlines()
        if (!isSymbol("{")) {
            throw syntaxError(expected("'{'"))
        }

        skipBrackets()
    }

    /**
     * A type: a name with its type arguments, a function type, with a receiver or not, or one of those in
     * parentheses; each may be nullable. Annotations and `suspend` before it are read past.
     */
    private fun type(): TypeRef {
        while (isSymbol("@")) {
            annotation()
        }

        if (current()?.word() == "suspend") {
            index++
        }

        if (isContext()) {
            skipContext()
        }

        if (isSymbol("(")) {
            return functionType()
        }

        val path = mutableListOf(name("a type").text)
        val outer = mutableMapOf<Int, List<TypeRef>>()
        var arguments = emptyList<TypeRef>()
        while (true) {
            if (isSymbol("<")) {
                arguments = inside(">") { typeArguments() }
            }

            if (!isSymbol(".") || !isName(index + 1)) {
                break
            }

            if (arguments.isNotEmpty()) {
                outer[path.size - 1] = arguments
                arguments = emptyList()
            }

            path += tokens[index + 1].text
            index += 2
        }

        val type = TypeRef(path.joinToString("."), arguments, nullable(), outer)
        if (isSymbol("&")) {
            // A type that is never null, `T & Any`: the type on the left.
            index++
            type()
            return type
        }

        if (!isAnySymbol(RECEIVER)) {
            return type
        }

        // A function type with a receiver, `A.(B) -> C`, or with one that may be null, `A?.(B) -> C`.
        val receiver = if (isSymbol("?.")) type.copy(nullable = true) else type
        index++
        if (!isSymbol("(")) {
            throw syntaxError(expected("'('"))
        }

        return TypeRef("$receiver." + functionType().name)
    }

    private fun typeArguments(): List<TypeRef> {
        val arguments = mutableListOf<TypeRef>()
        while (before(">")) {
            if (isSymbol("*")) {
                index++
                arguments += TypeRef(STAR)
            } else {
                if (tokens[index].word() in VARIANCE && isName(index + 1)) {
                    index++
                }

                arguments += type()
            }

            if (!isSymbol(",")) {
                break
            }

            index++
        }

        return arguments
    }

    /** `(A, B) -> C`, as one type named as written, or a type in parentheses, `(A)?`. */
    private fun functionType(): TypeRef {
        val parameters =
            inside(")") {
                val parameters = mutableListOf<TypeRef>()
                while (before(")")) {
                    if (isSymbol(":", index + 1)) {
                        index += 2
                    }

                    parameters += type()
                    if (!isSymbol(",")) {
                        break
                    }

                    index++
                }

                parameters
            }

        if (isSymbol("->")) {
            index++
            val result = type()
            return TypeRef(parameters.joinToString(",", "(", ")->") + result)
        }

        if (parameters.size != 1) {
            throw syntaxError(expected("'->'"))
        }

        val type = parameters.single()
        return if (nullable()) type.copy(nullable = true) else type
    }

    /** Whether a `?` follows, which makes a type nullable. */
    private fun nullable(): Boolean {
        var nullable = false
        while (isSymbol("?")) {
            index++
            nullable = true
        }

        return nullable
    }

    /**
     * An expression: a literal, a name, a class literal, an array, or arithmetic and concatenation of those, in
     * parentheses or not. Any other expression is read past, by its brackets and, in a [statement], up to the line
     * break that ends it, and is [Expr.Other].
     */
    private fun expression(statement: Boolean): Expr {
        val start = index
        val expression = sum()
        if (expression != null && ends(statement)) {
            return expression
        }

        index = start
        skipExpression(statement)
        return Expr.Other(text(start, index))
    }

    /** Whether an expression ends at [index]: in a [statement], at a line break that ends it. */
    private fun ends(statement: Boolean): Boolean {
        val token = current() ?: return true
        if (!statement) {
            return token.text in ARGUMENT_ENDS
        }

        return if (token.type == TokenType.NEWLINE) !continues() else token.text in STATEMENT_ENDS
    }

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
            val operator = current()?.takeIf { it.type == TokenType.SYMBOL && it.text in operators } ?: return left
            index++
            skipNewlines()
            val right = operand() ?: return null
            left = Expr.Binary(operator.text, left, right, text(start, index))
        }
    }

    private fun unary(): Expr? {
        val start = index
        val sign = current()?.takeIf { it.isSymbol("-") || it.isSymbol("+") } ?: return primary()
        index++
        val operand = unary() ?: return null
        return Expr.Unary(sign.text, operand, text(start, index))
    }

    private fun primary(): Expr? {
        val token = current() ?: return null
        return when (token.type) {
            TokenType.STRING -> string(tokens[index++])
            TokenType.CHARACTER -> Expr.Literal(token.parts.text().first(), tokens[index++].text)
            TokenType.NUMBER -> number(tokens[index++])
            TokenType.IDENTIFIER -> named()
            TokenType.SYMBOL -> grouped(token)
            TokenType.NEWLINE -> null
        }
    }

    private fun string(token: Token): Expr {
        val parts =
            token.parts.map { part ->
                when (part) {
                    is StringPart.Text -> Expr.Literal(part.value, part.value)
                    is StringPart.Template -> KotlinParser(part.tokens).template()
                }
            }

        if (parts.all { it is Expr.Literal }) {
            return Expr.Literal(parts.joinToString("") { (it as Expr.Literal).value.toString() }, token.text)
        }

        return Expr.Template(parts, token.text)
    }

    /**
     * A number as Kotlin types it: `80`, `0xFF` and `0b101` an [Int], or a [Long] with `L` or when no `Int` holds it,
     * as `0xFFFFFFFF`; `0.5` and `1e3` a [Double], and `2f` a [Float]. An unsigned one, `1u`, is no value here: null.
     */
    private fun number(token: Token): Expr? {
        val text = token.text.replace("_", "").lowercase()
        val radix = RADIXES.entries.firstOrNull { text.startsWith(it.key) }
        val digits = text.removeSuffix("l")
        if (digits.endsWith('u')) {
            return null
        }

        if (radix == null && digits.any { it in DECIMAL }) {
            val value = if (digits.endsWith('f')) digits.dropLast(1).toFloatOrNull() else digits.toDoubleOrNull()
            return value?.let { Expr.Literal(it, token.text) }
        }

        val value =
            if (radix == null) {
                digits.toLongOrNull()
            } else {
                digits.drop(radix.key.length).toLongOrNull(radix.value)
            }

        return value?.let { Expr.Literal(whole(text, it), token.text) }
    }

    /** The whole number [text], which is [value]: a [Long] with its suffix `L` or when no [Int] holds it. */
    private fun whole(
        text: String,
        value: Long,
    ): Number = if (text.endsWith('l') || value.toInt().toLong() != value) value else value.toInt()

    /** `true`, `false`, `null`, a name, a class literal, or an array made by `arrayOf(…)`. */
    private fun named(): Expr? {
        val first = tokens[index++]
        if (first.word() in LITERALS) {
            return Expr.Literal(LITERALS[first.word()], first.text)
        }

        val path = mutableListOf(first.text)
        while (isSymbol(".") && isName(index + 1)) {
            path += tokens[index + 1].text
            index += 2
        }

        val text = path.joinToString(".")
        return when {
            isSymbol("::") && isWord("class", index + 1) -> {
                index += 2
                Expr.ClassLiteral(path, "$text::class")
            }
            !isSymbol("(") -> {
                Expr.Name(path, text)
            }
            text in ARRAYS -> {
                items(")")?.let { Expr.Array(it.first, text + it.second) }
            }
            else -> {
                null
            }
        }
    }

    /** `(…)` around an expression, or an array literal, `[…]`. */
    private fun grouped(token: Token): Expr? =
        when (token.text) {
            "(" -> items(")")?.takeIf { it.first.size == 1 }?.first?.single()
            "[" -> items("]")?.let { Expr.Array(it.first, it.second) }
            else -> null
        }

    /** The expressions in the bracket at [index] up to [close], and the text of all; null when one has no form. */
    private fun items(close: String): Pair<List<Expr>, String>? {
        val start = index++
        depth++
        val items = separated(close)?.takeIf { isSymbol(close) }
        depth--
        if (items == null) {
            return null
        }

        index++
        return items to text(start, index)
    }

    /** The expressions up to [close], separated by commas; null when one has no form. */
    private fun separated(close: String): List<Expr>? {
        val items = mutableListOf<Expr>()
        while (before(close)) {
            items += sum() ?: return null
            if (!isSymbol(",")) {
                break
            }

            index++
        }

        return items
    }

    /**
     * Reads past an expression: up to a `,` or closing bracket outside its own brackets, a `;`, and in a
     * [statement] up to the line break that ends it. A type after `as` or `is`, or a type argument list of a
     * call, is read as a type, so its `,` and `>` end nothing.
     */
    private fun skipExpression(statement: Boolean) {
        while (true) {
            val token = tokens.getOrNull(index) ?: return
            when {
                token.type == TokenType.NEWLINE -> if (!statement || continues()) index++ else return
                token.word() in CASTS -> cast()
                token.type != TokenType.SYMBOL -> index++
                token.text in OPENING -> skipBrackets()
                token.text in STATEMENT_ENDS || token.text in CLOSING -> return
                token.text == "," -> if (statement) index++ else return
                token.text == "<" -> if (typeArguments(index)) skipAngles() else lessThan()
                else -> index++
            }
        }
    }

    /**
     * `<` as a comparison, after which the expression goes on at the next line. A `>` at the end of a line does not
     * go on: the exporter cannot always tell it from the close of type arguments, and taking the one for the other
     * would lose the declaration after it. So `a >` before a line break does not read, and stops the export.
     */
    private fun lessThan() {
        index++
        skipNewlines()
    }

    /** `as T`, `as? T` or `is T`. */
    private fun cast() {
        index++
        if (isSymbol("?")) {
            index++
        }

        skipNewlines()
        type()
    }

    /** Whether the `<` at [from] opens the type arguments of a call: `emptyMap<String, Int>()`. */
    private fun typeArguments(from: Int): Boolean {
        if (!isName(from - 1)) {
            return false
        }

        var level = 0
        for (at in from until tokens.size) {
            val token = tokens[at]
            level += ANGLES[token.text] ?: 0
            when {
                level == 0 -> return tokens.getOrNull(at + 1)?.text in AFTER_TYPE_ARGUMENTS
                token.type == TokenType.SYMBOL && token.text !in IN_TYPE_ARGUMENTS -> return false
                token.type !in TYPE_ARGUMENT_TOKENS -> return false
            }
        }

        return false
    }

    /**
     * Whether the expression before the line break at [index] goes on after it, where Kotlin's grammar allows a line
     * break: after an operator, `else` or the condition of an `if`, or before `.`, `else` or a `{`, as of a `when`.
     */
    private fun continues(): Boolean =
        // A statement holds a token before its line break: at least its `=`.
        goesOnAfter(significantAt(index - 1, -1)) || significant(index, 1).text in CONTINUES_BEFORE

    /** Whether an expression goes on after the token at [at], at the end of its line. */
    private fun goesOnAfter(at: Int): Boolean {
        val token = tokens[at]
        return when {
            token.type != TokenType.SYMBOL -> token.word() in CONTINUES_AFTER_WORDS
            token.text == ")" -> closesIfCondition(at)
            else -> token.text in CONTINUES_AFTER
        }
    }

    /** Whether the `)` at [at] closes the condition of an `if`, whose branch may start at the next line. */
    private fun closesIfCondition(at: Int): Boolean {
        var open = at
        var level = 0
        do {
            level += PARENTHESES[tokens[open].text.takeIf { tokens[open].type == TokenType.SYMBOL }] ?: 0
            open--
        } while (level > 0)

        return isWord("if", open)
    }

    /** `<…>` read past, with what is nested in it. */
    private fun skipAngles() {
        val open = tokens[index++]
        var level = 1
        while (level > 0) {
            val token = tokens.getOrNull(index) ?: throw unclosed(">", open)
            if (token.type == TokenType.SYMBOL && token.text in OPENING) {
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
                token.text in CLOSING -> matches(BRACKETS.getValue(open.removeLast().text), token)
            }

            index++
        } while (open.isNotEmpty())
    }

    /** Fails unless [token] is [closer], the bracket that closes an open one. */
    private fun matches(
        closer: String,
        token: Token,
    ) {
        if (token.text != closer) {
            throw syntaxError(expected("'$closer'"))
        }
    }

    /** [read] inside the bracket at [index], up to its [closer]; inside it a line break means nothing. */
    private fun <T> inside(
        closer: String,
        read: () -> T,
    ): T {
        val open = tokens[index++]
        depth++
        val result = read()
        close(closer, open)
        depth--
        return result
    }

    /** Moves past [closer], the bracket that closes [open]. */
    private fun close(
        closer: String,
        open: Token,
    ) {
        val token = current() ?: throw unclosed(closer, open)
        if (!token.isSymbol(closer)) {
            throw syntaxError(expected("'$closer'"))
        }

        index++
    }

    private fun expect(symbol: String) {
        if (!isSymbol(symbol)) {
            throw syntaxError(expected("'$symbol'"))
        }

        index++
    }

    /** The name at [index] after [skip] tokens, which the cursor moves past. */
    private fun name(
        what: String,
        skip: Int = 0,
    ): Token {
        index += skip
        val token = current()
        if (token?.type != TokenType.IDENTIFIER) {
            throw syntaxError(expected(what))
        }

        index++
        return token
    }

    /**
     * The token at the cursor. Inside a bracket, where a line break means nothing, the cursor first moves past the
     * line breaks, so every look at the cursor sees what Kotlin sees there.
     */
    private fun current(): Token? {
        if (depth > 0) {
            skipNewlines()
        }

        return tokens.getOrNull(index)
    }

    /** Whether a token other than [closer] is at the cursor: something to read before it. */
    private fun before(closer: String): Boolean = current()?.isSymbol(closer) == false

    /** Whether the token at the cursor is [symbol], as [current] sees it. */
    private fun isSymbol(symbol: String): Boolean = current()?.isSymbol(symbol) == true

    /** Whether the token at [at] is [symbol], a line break there included. */
    private fun isSymbol(
        symbol: String,
        at: Int,
    ): Boolean = tokens.getOrNull(at)?.isSymbol(symbol) == true

    /** Whether the token at the cursor is one of [symbols], as [current] sees it. */
    private fun isAnySymbol(symbols: Set<String>): Boolean =
        current()?.let { it.type == TokenType.SYMBOL && it.text in symbols } == true

    /** Whether the token at the cursor is the keyword [word], as [current] sees it. */
    private fun isWord(word: String): Boolean = current()?.word() == word

    /** Whether the token at [at] is the keyword [word]. */
    private fun isWord(
        word: String,
        at: Int,
    ): Boolean = tokens.getOrNull(at)?.word() == word

    private fun isName(at: Int): Boolean = tokens.getOrNull(at)?.type == TokenType.IDENTIFIER

    /** Whether the first token from [index] that is no line break is [text]. */
    private fun isPastNewlines(text: String): Boolean {
        val token = significant(index, 1)
        return token.text == text && !token.quoted
    }

    /**
     * The first token from [from] that is no line break, going forward or, with a [step] of -1, back; past either
     * end of the tokens, [END].
     */
    private fun significant(
        from: Int,
        step: Int,
    ): Token = tokens.getOrNull(significantAt(from, step)) ?: END

    /** Where [significant] finds its token: an index past either end of the tokens when there is none. */
    private fun significantAt(
        from: Int,
        step: Int,
    ): Int {
        var at = from
        while (tokens.getOrNull(at)?.type == TokenType.NEWLINE) {
            at += step
        }

        return at
    }

    private fun skipNewlines() {
        while (tokens.getOrNull(index)?.type == TokenType.NEWLINE) {
            index++
        }
    }

    /** Line breaks and `;`, which separate declarations. */
    private fun skipSeparators() {
        while (tokens.getOrNull(index)?.let { it.type == TokenType.NEWLINE || it.isSymbol(";") } == true) {
            index++
        }
    }

    /** The tokens from [start] up to [end] as written, without line breaks. */
    private fun text(
        start: Int,
        end: Int,
    ): String {
        val text = StringBuilder()
        var previous: Token? = null
        tokens.subList(start, end).filter { it.type != TokenType.NEWLINE }.forEach { token ->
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
        val found = if (token.type == TokenType.NEWLINE) "a line break" else token.shown
        return "$what expected, but found $found" to token.line
    }

    private fun syntaxError(reasonAndLine: Pair<String, Int>) =
        SourceSyntaxException(reasonAndLine.first, reasonAndLine.second)

    /** The end of the tokens before [closer], the bracket that closes [open]. */
    private fun unclosed(
        closer: String,
        open: Token,
    ) = SourceSyntaxException("'$closer' expected, but the file ends", open.line)

    private companion object {
        const val COMPANION = "Companion"

        /** What lies past either end of the tokens: no token at all. */
        val END = Token(TokenType.NEWLINE, "", 0)
        const val STAR = "*"

        val KINDS = mapOf("class" to ClassKind.CLASS, "interface" to ClassKind.INTERFACE, "object" to ClassKind.OBJECT)

        private val MODIFIERS =
            setOf(
                "public",
                "private",
                "protected",
                "internal",
                "abstract",
                "final",
                "open",
                "sealed",
                "data",
                "enum",
                "annotation",
                "inner",
                "value",
                "companion",
                "override",
                "lateinit",
                "const",
                "inline",
                "noinline",
                "crossinline",
                "suspend",
                "tailrec",
                "operator",
                "infix",
                "external",
                "expect",
                "actual",
                "vararg",
            )

        val PROPERTY = setOf("val", "var")

        /** The accessors of a property, and its explicit backing field. */
        val ACCESSORS = setOf("get", "set", "field")
        val VARIANCE = setOf("in", "out")
        val CASTS = setOf("as", "is")

        /** What may stand between a receiver type and the name of an extension property. */
        val RECEIVER = setOf(".", "?.")

        val LITERALS = mapOf("true" to true, "false" to false, "null" to null)
        val ARRAYS = setOf("arrayOf", "intArrayOf", "longArrayOf", "emptyArray")
        val RADIXES = mapOf("0x" to 16, "0b" to 2)
        val DECIMAL = setOf('.', 'e', 'f')

        val BRACKETS = mapOf("(" to ")", "[" to "]", "{" to "}")
        val OPENING = BRACKETS.keys
        val CLOSING = BRACKETS.values.toSet()
        val ANGLES = mapOf("<" to 1, ">" to -1)
        val WORDS = setOf(TokenType.IDENTIFIER, TokenType.NUMBER, TokenType.STRING, TokenType.CHARACTER)

        val ARGUMENT_ENDS = setOf(",", ")", "]")
        val STATEMENT_ENDS = setOf(";", "}")

        /** What a type argument list may hold, besides names. */
        val IN_TYPE_ARGUMENTS = setOf("<", ">", ",", ".", "?", "*", "(", ")", "->", "@", ":")
        val TYPE_ARGUMENT_TOKENS = setOf(TokenType.IDENTIFIER, TokenType.SYMBOL, TokenType.NEWLINE)
        val AFTER_TYPE_ARGUMENTS = setOf("(", "::", ".", "?.", "{")

        /** The operators after which an expression goes on at the next line. */
        private val CONTINUES_AFTER =
            setOf(
                "=",
                "+",
                "-",
                "*",
                "/",
                "%",
                "&&",
                "||",
                "?:",
                ".",
                "?.",
                "::",
                ",",
                "->",
                "!",
                "==",
                "!=",
                "===",
                "!==",
                "<=",
                ">=",
                "..",
                "..<",
            )

        /** The keywords after which an expression goes on at the next line, such as `else` in `if (c) 1 else`. */
        val CONTINUES_AFTER_WORDS = setOf("if", "else", "when", "throw", "in")

        /**
         * What, at the start of a line, goes on with the expression on the line before; a `{` only can, as the body
         * of a `when (x)`, an `if`, an `else`, a `try` or an `object : T`.
         */
        val CONTINUES_BEFORE = setOf(".", "?.", "?:", "&&", "||", "as", "else", "catch", "finally", "{")

        val PARENTHESES = mapOf(")" to 1, "(" to -1)
    }
}

/** The text of a character literal. */
private fun List<StringPart>.text(): String = (single() as StringPart.Text).value
