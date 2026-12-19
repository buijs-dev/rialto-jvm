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

import dev.buijs.rialto.export.jvmsource.KotlinParser.Companion.CONTINUES_AFTER
import java.nio.file.Path

/**
 * Parses the tokens of a Kotlin source into a [SourceFile].
 *
 * Declarations of classes, constructors, annotations, types and properties are read in full; functions, function
 * bodies and expressions other than simple constant ones are skipped by their brackets and line breaks. Invalid Kotlin
 * throws a [SourceSyntaxException] naming the declaration it is in.
 */
internal class KotlinParser(
    private val tokens: List<Token>,
    private val docs: Map<Int, String> = emptyMap(),
) {
    private var index = 0

    /**
     * How many brackets are open around the cursor; while it is above 0, line breaks are insignificant.
     *
     * [overLines] raises it too, and [body] resets it to 0, since declarations in a class body end at line breaks.
     */
    private var depth = 0

    fun file(path: Path): SourceFile {
        skipSeparators()
        while (isFileAnnotation()) {
            annotations()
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

    /**
     * Reads the expression of a string template, for a parser made of that template's tokens alone; [Expr.Other] when
     * it does not take all of them.
     */
    fun template(): Expr {
        depth = 1
        val expression = expression(statement = false)
        return expression.takeIf { current() == null } ?: Expr.Other(text(0, tokens.size))
    }

    /** What a class body or a file declares. */
    private class Body(
        val entries: List<String> = emptyList(),
        val classes: List<ClassDecl> = emptyList(),
        val properties: List<PropertyDecl> = emptyList(),
        val aliases: List<AliasDecl> = emptyList(),
    )

    private fun isFileAnnotation(): Boolean = isSymbol("@") && isWord("file", index + 1)

    /** Reads `package a.b` and returns `a.b`. */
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
            consume("*")
        }

        val alias = if (isWord("as")) name("a name after 'as'", 1).text else null
        skipSeparators()
        return Import(path.joinToString("."), alias, all)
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

    /** Reads the declarations up to the end of the file or, when [closed], up to the `}` of a body. */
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

            member(classes, properties, aliases, inClass = closed)
        }
    }

    private fun member(
        classes: MutableList<ClassDecl>,
        properties: MutableList<PropertyDecl>,
        aliases: MutableList<AliasDecl>,
        inClass: Boolean,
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
                constructor(inClass)
            }
            else -> {
                throw syntaxError(expected("a declaration"))
            }
        }
    }

    /**
     * Reads the modifiers and annotations before a declaration or a parameter, over as many lines as they take; a
     * `context(…)` among them is skipped.
     */
    private fun modifiersAndAnnotations(
        modifiers: MutableSet<String>,
        annotations: MutableList<Annotation>,
    ) {
        while (true) {
            when {
                isSymbol("@") -> annotations += annotations()
                isModifier() -> modifiers += tokens[index++].text
                isContext() -> skipContext()
                else -> return
            }

            skipNewlines()
        }
    }

    /**
     * Whether the token at [index] is a modifier: a modifier keyword followed, past any line breaks, by a name or an
     * annotation. Otherwise the keyword is just a name, such as a property called `value`.
     */
    private fun isModifier(): Boolean {
        val next = significant(index + 1, 1)
        val modifier = tokens.getOrNull(index)?.word() in MODIFIERS
        val declares = next.type == TokenType.IDENTIFIER || next.text == "@"
        return modifier && declares
    }

    /** Whether `context(…)` is at [index]: context parameters, or the older context receivers. */
    private fun isContext(): Boolean = isWord("context") && isSymbol("(", index + 1)

    private fun skipContext() {
        index++
        skipBrackets()
    }

    /**
     * Reads `@A`, `@A(…)`, `@target:A(…)` or `@[A B(…)]` and returns the annotations it holds, without their use-site
     * target. Each gets the line of the `@`.
     */
    private fun annotations(): List<Annotation> {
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

        val annotated = isSymbol("(") && !opensFunctionType()
        val arguments = if (annotated) inside(")") { arguments() } else emptyList()
        return Annotation(name, line, arguments)
    }

    /**
     * Whether the `(` after an annotation opens an annotated function type, `@A (B) -> C` or `@A ((B) -> C)?`, rather
     * than the annotation's arguments.
     *
     * It does when a `->` follows the parentheses or appears inside them outside braces, as an argument holds a `->`
     * only in a lambda.
     */
    private fun opensFunctionType(): Boolean {
        val start = index
        skipBrackets()
        val end = index
        index = start
        return isArrow(significant(end, 1)) || holdsArrow(start, end)
    }

    /** Whether a `->` is among the tokens from [start] up to [end], outside `{…}`. */
    private fun holdsArrow(
        start: Int,
        end: Int,
    ): Boolean {
        var braces = 0
        return tokens.subList(start, end).any { token ->
            braces += BRACES[token.text] ?: 0
            braces == 0 && isArrow(token)
        }
    }

    private fun isArrow(token: Token): Boolean = token.isSymbol("->")

    /** Reads the arguments of an annotation, by name or by position, each with or without a spread operator, `*`. */
    private fun arguments(): List<Argument> {
        val arguments = mutableListOf<Argument>()
        while (before(")")) {
            val named = isName(index) && significant(index + 1, 1).isSymbol("=")
            val name = if (named) name(A_NAME).text else null
            if (named) {
                consume("=")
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
        // A companion object may go without a name, and then the next line is of the next declaration.
        val named = "companion" !in modifiers || isName(index)
        val name = if (named) overLines { name(A_NAME).text } else COMPANION
        // Before the constructor and the body, whose documentation is not the class's.
        val doc = (start..index).firstNotNullOfOrNull { docs[it] }
        return named(name) {
            val typeParameters = typeParameters()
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

    /** Reads the type parameters of a class, `<in T : Any, U>`, and returns their names only. */
    private fun typeParameters(): List<String> {
        if (!isPastNewlines("<")) {
            return emptyList()
        }

        skipNewlines()
        return inside(">") { typeParameterNames() }
    }

    private fun typeParameterNames(): List<String> {
        val names = mutableListOf<String>()
        while (before(">")) {
            while (isSymbol("@")) {
                annotations()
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

    /**
     * Reads the primary constructor, `(…)`, `constructor(…)`, `private constructor(…)` or `@Inject constructor(…)`,
     * and returns its parameters; null without one.
     *
     * It may start on the line of the class name or a later one: as in Kotlin, a `constructor` after a class header
     * without a body belongs to that class.
     */
    private fun primaryConstructor(): List<Parameter>? {
        val start = index
        skipNewlines()
        modifiersAndAnnotations(mutableSetOf(), mutableListOf())
        if (isWord("constructor")) {
            index++
        } else {
            index = start
        }

        if (!isPastNewlines("(")) {
            return null
        }

        skipNewlines()
        return inside(")") { parameters() }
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
        consume(":")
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

    /** Reads the types after `:` in a class header; superclass constructor arguments and delegates are skipped. */
    private fun supertypes(): List<TypeRef> {
        if (!isPastNewlines(":")) {
            return emptyList()
        }

        val supertypes = mutableListOf<TypeRef>()
        do {
            supertypes += supertype()
        } while (isPastNewlines(","))

        return supertypes
    }

    /** Reads one supertype, starting at the `:` or `,` before it. */
    private fun supertype(): TypeRef {
        skipNewlines()
        index++
        skipNewlines()
        while (isSymbol("@")) {
            annotations()
        }

        val type = type()
        skipArguments()
        if (skipPastNewlines("by")) {
            delegate()
        }

        return type
    }

    /** Skips the expression after `by` in a class header, up to the next supertype or the body of the class. */
    private fun delegate() {
        skipNewlines()
        val start = index
        while (!endsDelegate()) {
            skipToken(tokens[index])
        }

        if (index == start) {
            throw syntaxError(expected("an expression"))
        }
    }

    /**
     * Whether the delegate expression ends at [index].
     *
     * A line break ends it as it ends a statement, unless the expression goes on (see [continues]). A `{` opens the
     * class body, unless it opens a branch of an `if`, `else`, `when`, `try`, `catch` or `finally` (see [opensBranch]).
     */
    private fun endsDelegate(): Boolean {
        val at = significantAt(index, 1)
        val token = tokens.getOrNull(at) ?: return true
        return when {
            token.isSymbol("{") -> !opensBranch(at)
            at > index -> !continues()
            else -> endsExpression(token, statement = false)
        }
    }

    /**
     * Whether the `{` at [brace] opens a branch of an `if`, `else`, `try`, `catch` or `finally`, or the cases of a
     * `when`.
     */
    private fun opensBranch(brace: Int): Boolean {
        val before = significantAt(brace - 1, -1)
        if (tokens[before].isSymbol(")")) {
            return tokens[beforeParentheses(before)].word() in BRANCH_AFTER_CONDITION
        }

        return tokens[before].word() in BRANCH_AFTER
    }

    /** Skips an object expression, `object : T { … }` or `object { … }`. */
    private fun anonymousObject() {
        index++
        supertypes()
        block()
    }

    /** Skips a `where T : A, U : B` clause, if there is one. */
    private fun constraints() {
        if (!isPastNewlines("where")) {
            return
        }

        do {
            skipNewlines()
            index++
            skipNewlines()
            name("a type parameter")
            consume(":")
            type()
        } while (isPastNewlines(","))
    }

    /** Reads a class body, `{ … }`: first the entries of an `enum class` when [enum], then the declarations. */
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

    /**
     * Reads the entries of an `enum class`, up to and past an optional `;` after the last; their annotations,
     * arguments and bodies are skipped.
     */
    private fun entries(): List<String> {
        val entries = mutableListOf<String>()
        do {
            entries += entry() ?: break
        } while (skipPastNewlines(","))

        skipPastNewlines(";")
        return entries
    }

    /** Reads an entry of an `enum class` and returns its name; null when no entry follows. */
    private fun entry(): String? {
        skipNewlines()
        while (isSymbol("@")) {
            annotations()
            skipNewlines()
        }

        if (!isName(index)) {
            return null
        }

        val name = tokens[index++].text
        skipArguments()
        if (isPastNewlines("{")) {
            block()
        }

        return name
    }

    /**
     * Reads a property: its name, its type, and its initializer or else the value its getter returns.
     *
     * A delegated property, `by …`, has no initializer.
     */
    private fun property(modifiers: Set<String>): PropertyDecl {
        index++
        // A destructuring declaration, `val (a, b) = …`, is no property: Kotlin allows it only in a function.
        val name = declaredName("a property name")
        return named(name.text) {
            val type = if (skipPastNewlines(":")) type() else null
            constraints()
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

    /**
     * Reads the name of a function or property, past its type parameters, annotations and receiver, `<T> @A T?.f` or
     * `((A) -> B).f`, over as many lines as they take.
     */
    private fun declaredName(what: String): Token =
        overLines {
            if (isSymbol("<")) {
                skipAngles()
            }

            while (isSymbol("@")) {
                annotations()
            }

            // A declaration has a name, so a `(` first opens a receiver in parentheses.
            val parenthesized = isSymbol("(")
            if (parenthesized) {
                type()
            }

            lastName(if (parenthesized) null else name(what), what)
        }

    /**
     * Reads on from [first] to the last name of a receiver and declaration, `A<B>?.C.f`, and returns that name: the
     * declaration's own.
     */
    private fun lastName(
        first: Token?,
        what: String,
    ): Token {
        var name = first
        while (isAnySymbol(IN_RECEIVER)) {
            when {
                isSymbol("<") -> skipAngles()
                isSymbol("?") -> index++
                else -> name = name(what, 1)
            }
        }

        return name ?: throw syntaxError(expected(what))
    }

    /** Reads the expression after `=` or `by`, past the line breaks around the `=` or `by`. */
    private fun value(): Expr {
        skipNewlines()
        index++
        skipNewlines()
        return expression(statement = true)
    }

    /**
     * Reads the accessors after a property and returns the value the getter returns when it has the form
     * `get() = …`; null otherwise.
     */
    private fun accessors(): Expr? {
        var getter: Expr? = null
        while (true) {
            val accessor = accessor() ?: return getter
            val value = accessorValue()
            if (accessor == "get") {
                getter = value ?: getter
            }
        }
    }

    /**
     * Reads past the `get`, `set` or `field` keyword of an accessor or backing field, with the modifiers and
     * annotations before it, and returns the keyword; null, with nothing read, when none follows.
     */
    private fun accessor(): String? {
        val start = index
        skipPastNewlines(";")
        skipNewlines()
        modifiersAndAnnotations(mutableSetOf(), mutableListOf())
        val accessor = tokens.getOrNull(index)?.word()
        if (accessor !in ACCESSORS) {
            index = start
            return null
        }

        index++
        return accessor
    }

    /**
     * Reads past the rest of an accessor: its parameter, type and body. Returns the value when the body has the
     * form `= …`, else null.
     */
    private fun accessorValue(): Expr? {
        skipArguments()
        if (skipPastNewlines(":")) {
            type()
        }

        if (isPastNewlines("=")) {
            return value()
        }

        if (isPastNewlines("{")) {
            block()
        }

        return null
    }

    /** Skips a function: its signature, and its body or the expression it returns. */
    private fun function() {
        index++
        declaredName("a function name")
        if (!isPastNewlines("(")) {
            throw syntaxError(expected(OPEN_PARENTHESIS))
        }

        skipNewlines()
        skipBrackets()
        if (skipPastNewlines(":")) {
            type()
        }

        constraints()
        when {
            isPastNewlines("{") -> block()
            isPastNewlines("=") -> value()
        }
    }

    /** Reads `typealias A<T> = B` and keeps only its name. */
    private fun typeAlias(modifiers: Set<String>): AliasDecl {
        index++
        val name =
            overLines {
                val name = name(A_NAME).text
                if (isSymbol("<")) {
                    skipAngles()
                }

                consume("=")
                name
            }

        type()
        return AliasDecl(name, "private" in modifiers)
    }

    /**
     * Skips a secondary constructor: its parameters, its call of another constructor, and its body.
     *
     * Only a class has one. Outside a class body ([inClass] false) it must belong to a class this parser misread, so it
     * throws rather than let that go unnoticed.
     */
    private fun constructor(inClass: Boolean) {
        if (!inClass) {
            throw syntaxError(expected("a declaration"))
        }

        index++
        if (!isPastNewlines("(")) {
            throw syntaxError(expected(OPEN_PARENTHESIS))
        }

        skipNewlines()
        skipBrackets()
        if (skipPastNewlines(":")) {
            constructorCall()
        }

        if (isPastNewlines("{")) {
            block()
        }
    }

    /** Skips a constructor delegation call, `this(…)` or `super(…)`. */
    private fun constructorCall() {
        skipNewlines()
        name("'this' or 'super'")
        if (!isSymbol("(")) {
            throw syntaxError(expected(OPEN_PARENTHESIS))
        }

        skipBrackets()
    }

    /** Skips a block, `{ … }`, past the line breaks before it; throws when none follows. */
    private fun block() {
        skipNewlines()
        if (!isSymbol("{")) {
            throw syntaxError(expected("'{'"))
        }

        skipBrackets()
    }

    /**
     * Reads a type: a name with its type arguments, a function type with or without a receiver, or one of those in
     * parentheses; each may be nullable.
     *
     * Annotations, `suspend` and `context(…)` before it are skipped. Line breaks inside a type are insignificant, as
     * inside brackets; those after it are left for what follows.
     */
    private fun type(): TypeRef =
        overLines {
            skipTypePrefix()
            if (isSymbol("(")) parenthesizedType() else plainType()
        }

    /** Reads a function type or a type in parentheses, or a function type with that as its receiver: `(A).() -> B`. */
    private fun parenthesizedType(): TypeRef {
        val type = functionType()
        // After a receiver in parentheses comes the name of a function, `fun ((A) -> B).twice()`, or a `(`.
        val receiver = isAnySymbol(RECEIVER) && significant(index + 1, 1).isSymbol("(")
        return if (receiver) functionType(type) else type
    }

    /** Reads a type `A`, a definitely non-null type, `A & Any`, or a function type with receiver: `A.(B) -> C`. */
    private fun plainType(): TypeRef {
        val type = namedType()
        return when {
            isSymbol("&") -> {
                // A type that is never null, `T & Any`: the type on the left.
                index++
                type()
                type
            }
            isAnySymbol(RECEIVER) -> {
                functionType(type)
            }
            else -> {
                type
            }
        }
    }

    /** Skips what may come before a type, in any order: annotations, `suspend` and `context(…)`. */
    private fun skipTypePrefix() {
        while (true) {
            when {
                isSymbol("@") -> annotations()
                isWord("suspend") -> index++
                isContext() -> skipContext()
                else -> return
            }
        }
    }

    /** Reads a named type, `A.B<C>`, each part with its type arguments, and any `?` after the last. */
    private fun namedType(): TypeRef {
        val path = mutableListOf(name("a type").text)
        val outer = mutableMapOf<Int, List<TypeRef>>()
        var arguments = emptyList<TypeRef>()
        while (true) {
            if (isSymbol("<")) {
                arguments = inside(">") { typeArguments() }
            }

            val dotted = isSymbol(".")
            val next = significantAt(index + 1, 1)
            if (!dotted || !isName(next)) {
                return TypeRef(path.joinToString("."), arguments, nullable(), outer)
            }

            if (arguments.isNotEmpty()) {
                outer[path.size - 1] = arguments
                arguments = emptyList()
            }

            path += tokens[next].text
            index = next + 1
        }
    }

    private fun typeArguments(): List<TypeRef> {
        val arguments = mutableListOf<TypeRef>()
        while (before(">")) {
            arguments += typeArgument()
            if (!isSymbol(",")) {
                break
            }

            index++
        }

        return arguments
    }

    /** Reads a type argument: `*`, or a type with or without `in` or `out` before it. */
    private fun typeArgument(): TypeRef {
        if (isSymbol("*")) {
            index++
            return TypeRef(STAR)
        }

        if (tokens[index].word() in VARIANCE && isName(index + 1)) {
            index++
        }

        return type()
    }

    /** Reads the rest of a function type with a [receiver], `A.(B) -> C`, or a nullable one, `A?.(B) -> C`. */
    private fun functionType(receiver: TypeRef): TypeRef {
        val type = if (isSymbol("?.")) receiver.copy(nullable = true) else receiver
        index++
        if (!isSymbol("(")) {
            throw syntaxError(expected(OPEN_PARENTHESIS))
        }

        return TypeRef("$type." + functionType().name)
    }

    /**
     * Reads a function type, `(A, B) -> C`, as one type named by its signature, or a type in parentheses, `(A)?`.
     */
    private fun functionType(): TypeRef {
        val parameters = inside(")") { functionParameters() }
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

    /** Reads the parameter types of a function type, each with or without a name before it. */
    private fun functionParameters(): List<TypeRef> {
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

        return parameters
    }

    /** Reads past any `?` that follows and returns whether there was one, which makes a type nullable. */
    private fun nullable(): Boolean {
        var nullable = false
        while (isSymbol("?")) {
            index++
            nullable = true
        }

        return nullable
    }

    /**
     * Reads an expression: a literal, a string template, a name, a class literal, an array, or `+ - * / %` and signs
     * applied to those, in parentheses or not.
     *
     * Any other expression, or one followed by anything but its end, is skipped by its brackets and, in a
     * [statement], up to the line break that ends it, and returned as [Expr.Other].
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

    /**
     * Whether an expression ends at [index], or at the end of the tokens.
     *
     * In a [statement] it ends at `;`, `}` or a line break after which it does not go on; elsewhere at `,`, `)` or `]`.
     */
    private fun ends(statement: Boolean): Boolean {
        val token = current() ?: return true
        if (!statement) {
            return token.text in ARGUMENT_ENDS
        }

        return if (token.type == TokenType.NEWLINE) !continues() else token.text in STATEMENT_ENDS
    }

    private fun sum(): Expr? = operation(setOf("+", "-"), ::product)

    private fun product(): Expr? = operation(setOf("*", "/", "%"), ::unary)

    /**
     * Reads operands with [operand], joined left to right by [operators]; a line break may follow an operator. Null
     * when an operand has no form.
     */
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
     * Returns a number literal typed as Kotlin types it; null for an unsigned one, `1u`, or one out of range.
     *
     * `80`, `0xFF` and `0b101` are an [Int], or a [Long] with `L` or when no `Int` holds them, as `0xFFFFFFFF`; `0.5`
     * and `1e3` are a [Double], and `2f` a [Float].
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

    /** Returns [value], parsed from [text], as an [Int], or a [Long] with suffix `L` or when no [Int] holds it. */
    private fun whole(
        text: String,
        value: Long,
    ): Number = if (text.endsWith('l') || value.toInt().toLong() != value) value else value.toInt()

    /**
     * Reads `true`, `false`, `null`, a name, a class literal, or an array made by `arrayOf(…)`, `intArrayOf(…)`,
     * `longArrayOf(…)` or `emptyArray()`; null for any other call.
     */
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

    /** Reads a parenthesized expression, `(…)`, or an array literal, `[…]`; null for anything else. */
    private fun grouped(token: Token): Expr? =
        when (token.text) {
            "(" -> items(")")?.takeIf { it.first.size == 1 }?.first?.single()
            "[" -> items("]")?.let { Expr.Array(it.first, it.second) }
            else -> null
        }

    /**
     * Reads the comma-separated expressions in the bracket at [index] up to [close], and returns them with the text of
     * the whole; null when one of them has no form.
     */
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

    /** Reads the comma-separated expressions up to [close]; null when one of them has no form. */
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
     * Skips an expression, up to a `;` or a closing bracket outside its own brackets.
     *
     * Outside a [statement] a `,` ends it too and line breaks are insignificant; in a statement, a line break after
     * which it does not go on ends it. A type after `as` or `is`, or the type arguments of a call, are read as a type,
     * so their `,` and `>` end nothing.
     */
    private fun skipExpression(statement: Boolean) {
        while (true) {
            val token = tokens.getOrNull(index) ?: return
            when {
                token.type == TokenType.NEWLINE -> if (!statement || continues()) index++ else return
                endsExpression(token, statement) -> return
                else -> skipToken(token)
            }
        }
    }

    /** Whether [token] ends an expression: a `;` or a closing bracket, or a `,` unless in a [statement]. */
    private fun endsExpression(
        token: Token,
        statement: Boolean,
    ): Boolean {
        val ends = if (token.text == ",") !statement else token.text in EXPRESSION_ENDS
        return ends && token.type == TokenType.SYMBOL
    }

    /** Skips [token] in an expression, with what belongs to it: a type, the body of an object, brackets. */
    private fun skipToken(token: Token) {
        when {
            token.word() == "object" -> anonymousObject()
            token.word() in CASTS -> cast()
            token.type == TokenType.SYMBOL -> skipSymbol(token)
            else -> index++
        }
    }

    /** Skips the symbol [token] in an expression, with the annotation, brackets or type arguments it opens. */
    private fun skipSymbol(token: Token) {
        when {
            token.text in OPENING -> skipBrackets()
            opensAnnotation(token) -> skipAnnotation()
            token.text != "<" -> index++
            typeArguments(index) -> skipAngles()
            else -> lessThan()
        }
    }

    /**
     * Whether [token], at [index], starts an annotation rather than a label: the `@` of a label has a name right
     * before it, `l@ {` or `this@A`, other than a keyword such as `in` or `else`.
     */
    private fun opensAnnotation(token: Token): Boolean {
        val label = isName(index - 1) && tokens[index - 1].word() !in CONTINUES_AFTER_WORDS
        return token.text == "@" && !label
    }

    /** Skips an annotation in an expression, with the line breaks before what it annotates. */
    private fun skipAnnotation() {
        annotations()
        skipNewlines()
    }

    /**
     * Skips `<` as a comparison, after which the expression goes on at the next line.
     *
     * A `>` at the end of a line does not go on: the exporter cannot always tell it from the close of type arguments,
     * and taking the one for the other would lose the declaration after it. So `a >` before a line break fails to
     * read, and stops the export.
     */
    private fun lessThan() {
        index++
        skipNewlines()
    }

    /** Skips a cast or type check: `as T`, `as? T` or `is T`. */
    private fun cast() {
        index++
        if (isSymbol("?")) {
            index++
        }

        skipNewlines()
        type()
    }

    /**
     * Whether the `<` at [from] opens the type arguments after a name, as in `emptyMap<String, Int>()` or
     * `List<String>::class`, rather than being a comparison.
     *
     * It does when only what type arguments hold comes before its matching `>`, and `(`, `::`, `.`, `?.` or `{`
     * follows that.
     */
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
     * Whether the expression before the line break at [index] goes on after it, where Kotlin's grammar allows that.
     *
     * It does after an operator ([CONTINUES_AFTER]), a keyword such as `else` ([CONTINUES_AFTER_WORDS]) or the
     * condition of an `if`; or before a token such as `.`, `?:`, `else` or `{` ([CONTINUES_BEFORE]).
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

    /** Whether the `)` at [at] closes the condition of an `if`, whose branch may start on the next line. */
    private fun closesIfCondition(at: Int): Boolean = isWord("if", beforeParentheses(at))

    /** Returns the index just before the `(` that the `)` at [at] closes. */
    private fun beforeParentheses(at: Int): Int {
        var open = at
        var level = 0
        do {
            level += PARENTHESES[tokens[open].text.takeIf { tokens[open].type == TokenType.SYMBOL }] ?: 0
            open--
        } while (level > 0)

        return open
    }

    /** Skips `<…>` with everything nested in it. */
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

    /** Skips `(…)` when it follows. */
    private fun skipArguments() {
        if (isSymbol("(")) {
            skipBrackets()
        }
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
                token.text in CLOSING -> matches(BRACKETS.getValue(open.removeLast().text), token)
            }

            index++
        } while (open.isNotEmpty())
    }

    /** Throws a [SourceSyntaxException] unless [token] is [closer], the bracket that closes an open one. */
    private fun matches(
        closer: String,
        token: Token,
    ) {
        if (token.text != closer) {
            throw syntaxError(expected("'$closer'"))
        }
    }

    /** Runs [read] inside the bracket at [index], where line breaks are insignificant, then moves past its [closer]. */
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

    /**
     * Runs [read] with line breaks insignificant, as inside brackets; the line breaks after what it read are left for
     * what follows.
     */
    private fun <T> overLines(read: () -> T): T {
        depth++
        val result = read()
        depth--
        while (tokens[index - 1].type == TokenType.NEWLINE) {
            index--
        }

        return result
    }

    /** Moves past [closer], the bracket that closes [opening]; throws when it is missing. */
    private fun close(
        closer: String,
        opening: Token,
    ) {
        val token = current() ?: throw unclosed(closer, opening)
        if (!token.isSymbol(closer)) {
            throw syntaxError(expected("'$closer'"))
        }

        index++
    }

    private fun consume(symbol: String) {
        if (!isSymbol(symbol)) {
            throw syntaxError(expected("'$symbol'"))
        }

        index++
    }

    /** Moves [skip] tokens on and reads the name there; throws, expecting [what], when no name is there. */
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
     * Returns the token at the cursor.
     *
     * Inside a bracket, where line breaks are insignificant, the cursor first moves past them, so every look at the
     * cursor sees what Kotlin sees there.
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

    /** Whether the token at [at] itself is [symbol]; unlike [current], it does not skip line breaks. */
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

    /** Whether the first token from [index] that is not a line break is [text], and not a name in backticks. */
    private fun isPastNewlines(text: String): Boolean {
        val token = significant(index, 1)
        return token.text == text && !token.quoted
    }

    /**
     * Returns the first token from [from] that is not a line break, going forward or, with a [step] of -1, back; [END]
     * when there is none before either end of the tokens.
     */
    private fun significant(
        from: Int,
        step: Int,
    ): Token = tokens.getOrNull(significantAt(from, step)) ?: END

    /** Returns the index where [significant] finds its token; an index past either end of the tokens when none. */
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

    /**
     * Moves past [symbol] and the line breaks before it and returns true; false, with nothing read, when it does not
     * follow.
     */
    private fun skipPastNewlines(symbol: String): Boolean {
        if (!isPastNewlines(symbol)) {
            return false
        }

        skipNewlines()
        index++
        return true
    }

    /** Skips line breaks and `;`, which separate declarations. */
    private fun skipSeparators() {
        while (tokens.getOrNull(index)?.let { it.type == TokenType.NEWLINE || it.isSymbol(";") } == true) {
            index++
        }
    }

    /**
     * Returns the tokens from [start] up to [end] as text, without line breaks and with a space only between two
     * adjacent names or literals.
     */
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

    /** Returns the message that [what] was expected at [index] but something else was found, and its line. */
    private fun expected(what: String): Pair<String, Int> {
        // Only a token read before can bring the parser to the end.
        val token = tokens.getOrNull(index) ?: return "$what expected, but the file ends" to tokens.last().line
        val found = if (token.type == TokenType.NEWLINE) "a line break" else token.shown
        return "$what expected, but found $found" to token.line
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
        const val OPEN_PARENTHESIS = "'('"
        const val COMPANION = "Companion"

        /** What [significant] returns past either end of the tokens: an empty token that matches nothing. */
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

        /** The keywords of a property's accessors and of its explicit backing field. */
        val ACCESSORS = setOf("get", "set", "field")
        val VARIANCE = setOf("in", "out")
        val CASTS = setOf("as", "is")

        /** What may stand between a receiver type and what follows it: an extension's name or a function type's `(`. */
        val RECEIVER = setOf(".", "?.")

        /** The symbols a receiver type may hold after its first name. */
        val IN_RECEIVER = RECEIVER + setOf("<", "?")

        val LITERALS = mapOf("true" to true, "false" to false, "null" to null)
        val ARRAYS = setOf("arrayOf", "intArrayOf", "longArrayOf", "emptyArray")
        val RADIXES = mapOf("0x" to 16, "0b" to 2)
        val DECIMAL = setOf('.', 'e', 'f')

        val BRACKETS = mapOf("(" to ")", "[" to "]", "{" to "}")
        val OPENING = BRACKETS.keys
        val CLOSING = BRACKETS.values.toSet()
        val BRACES = mapOf("{" to 1, "}" to -1)
        val ANGLES = mapOf("<" to 1, ">" to -1)
        val WORDS = setOf(TokenType.IDENTIFIER, TokenType.NUMBER, TokenType.STRING, TokenType.CHARACTER)

        val ARGUMENT_ENDS = setOf(",", ")", "]")
        val STATEMENT_ENDS = setOf(";", "}")
        val EXPRESSION_ENDS = STATEMENT_ENDS + CLOSING

        /** The symbols a type argument list may hold, besides names. */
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
                ":",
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
         * The tokens that, at the start of a line, continue the expression on the line before.
         *
         * A `{` there is meant as the body of a `when (x)`, an `if`, an `else`, a `try` or an `object : T`.
         */
        val CONTINUES_BEFORE = setOf("=", ":", ".", "?.", "?:", "&&", "||", "as", "else", "catch", "finally", "{")

        /** The keywords a branch block may follow directly. */
        val BRANCH_AFTER = setOf("else", "when", "try", "finally")

        /** The keywords a branch block may follow after a condition or parameter in parentheses. */
        val BRANCH_AFTER_CONDITION = setOf("if", "when", "catch")

        val PARENTHESES = mapOf(")" to 1, "(" to -1)
    }
}

/** The text of a character literal. */
private fun List<StringPart>.text(): String = (single() as StringPart.Text).value
