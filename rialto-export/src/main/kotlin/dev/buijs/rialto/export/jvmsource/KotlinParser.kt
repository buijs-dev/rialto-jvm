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
 * **What is read.** The parser reads classes, their primary constructors, annotations, types and properties. It also
 * reads the names of type aliases.
 *
 * **What is skipped.** Functions, bodies of code and all expressions that are not simple (see [expression]) are
 * skipped. The parser finds the end of such a part by its brackets and line breaks.
 */
internal class KotlinParser(
    private val tokens: List<Token>,
    private val docs: Map<Int, String> = emptyMap(),
) {
    private var index = 0

    /**
     * The number of brackets that are open around the cursor. Line breaks are insignificant when it is above 0.
     *
     * - [overLines] raises the number as well, to ignore line breaks outside brackets.
     * - [body] resets the number to 0, because a line break can end a declaration in a class body.
     */
    private var depth = 0

    /**
     * The annotations found so far in the skipped code of the current class, or of the file outside a class.
     *
     * [skipBrackets] adds them.
     */
    private var inCode = mutableListOf<Annotation>()

    /**
     * Reads the whole file, which is at [path].
     *
     * @throws SourceSyntaxException when the source is not valid Kotlin or uses a construct that the parser cannot
     *   read. The error names the innermost class or property around it, if any.
     */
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
            inCode = inCode,
        )
    }

    /**
     * Reads the expression of a string template. The parser must have been created with only the tokens of that
     * template.
     *
     * Returns [Expr.Other] when tokens are left after the expression.
     */
    fun template(): Expr {
        depth = 1
        val expression = expression(statement = false)
        return expression.takeIf { current() == null } ?: Expr.Other(text(0, tokens.size))
    }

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

    /** Reads a qualified name such as `a.b.c`. Stops before a `.` that is not followed by a name. */
    private fun qualifiedName(): List<String> {
        val path = mutableListOf(name(A_NAME).text)
        while (isSymbol(".") && isName(index + 1)) {
            path += tokens[index + 1].text
            index += 2
        }

        return path
    }

    /** Reads the declarations up to the end of the file. When [closed], it stops before the `}` of the class body. */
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
     * Reads the modifiers and annotations before a declaration or parameter, which may take several lines.
     *
     * They are added to [modifiers] and [annotations]. A `context(…)` between them is skipped.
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
     * Checks whether the token at [index] is a modifier.
     *
     * A modifier keyword only counts as one when a name or an annotation follows, possibly on a later line. Otherwise
     * the keyword is a name itself, such as a property called `value`.
     */
    private fun isModifier(): Boolean {
        val next = significant(index + 1, 1)
        val modifier = tokens.getOrNull(index)?.word() in MODIFIERS
        val declares = next.type == TokenType.IDENTIFIER || next.text == "@"
        return modifier && declares
    }

    /** Checks whether `context(…)` is at [index], which holds context parameters or the older context receivers. */
    private fun isContext(): Boolean = isWord("context") && isSymbol("(", index + 1)

    private fun skipContext() {
        index++
        skipBrackets()
    }

    /**
     * Reads the annotations that start with the `@` at [index].
     *
     * There is one annotation in `@A`, `@A(…)` and `@target:A(…)`, and there can be several in `@[A B(…)]`. The
     * use-site target is left out. Each annotation gets the line of the `@`.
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
     * Checks whether the `(` after an annotation opens a function type, and not the arguments of the annotation.
     *
     * For example: `@A (B) -> C` or `@A ((B) -> C)?`. In a function type, a `->` comes right after the parentheses or
     * inside them. Annotation arguments can only hold a `->` inside the braces of a lambda, so a `->` in braces does
     * not count.
     */
    private fun opensFunctionType(): Boolean {
        val start = index
        skipBrackets()
        val end = index
        index = start
        return isArrow(significant(end, 1)) || holdsArrow(start, end)
    }

    /** Checks whether there is a `->` outside braces in the tokens from [start] up to [end]. */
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

    /** Reads the arguments of an annotation. Each argument may have a name and a spread operator, `*`. */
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
            withOwnCode {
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
                    supertypes = supertypes.map { it.type },
                    entries = body.entries,
                    classes = body.classes,
                    properties = body.properties,
                    typeParameters = typeParameters,
                    aliases = body.aliases,
                    superclass = supertypes.firstOrNull { it.called }?.type,
                    inCode = inCode,
                )
            }
        }
    }

    /** Reads the type parameters of a class, such as `<in T : Any, U>`, and returns only their names. */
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
            skipVariance()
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

    /**
     * Reads the primary constructor and returns its parameters, or null when the class has none.
     *
     * The constructor is written as `(…)` or `constructor(…)`, where modifiers and annotations may come before the
     * keyword.
     *
     * It may start on a later line than the class name. Kotlin does the same, so a `constructor` after a class header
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
        val start = index
        val modifiers = mutableSetOf<String>()
        val annotations = mutableListOf<Annotation>()
        modifiersAndAnnotations(modifiers, annotations)
        val property = current()?.word() in PROPERTY
        if (property) {
            index++
        }

        val name = name("a parameter")
        // The KDoc may stand before the annotations or after them.
        val doc = (start until index).firstNotNullOfOrNull { docs[it] }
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

    /** Reads the types after the `:` in a class header. Constructor arguments and delegates are skipped. */
    private fun supertypes(): List<Supertype> {
        if (!isPastNewlines(":")) {
            return emptyList()
        }

        val supertypes = mutableListOf<Supertype>()
        do {
            supertypes += supertype()
        } while (isPastNewlines(","))

        return supertypes
    }

    /** Reads one supertype, starting at the `:` or `,` before it. */
    private fun supertype(): Supertype {
        skipNewlines()
        index++
        skipNewlines()
        while (isSymbol("@")) {
            annotations()
        }

        val type = type()
        val called = isSymbol("(")
        skipArguments()
        if (skipPastNewlines("by")) {
            delegate()
        }

        return Supertype(type, called)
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
     * Checks whether the delegate expression ends at [index].
     *
     * - A line break ends the expression, unless the expression continues on the next line (see [continues]).
     * - A `{` ends the expression, because it opens the class body. The exception is a `{` that opens a branch of an
     *   expression such as `if` or `try` (see [opensBranch]).
     * - A `,`, a `;` or a closing bracket always ends the expression.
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
     * Checks whether the `{` at [brace] opens a branch or the cases of a `when`.
     *
     * The branches are those of `if`, `else`, `try`, `catch` and `finally`.
     */
    private fun opensBranch(brace: Int): Boolean {
        val before = significantAt(brace - 1, -1)
        if (tokens[before].isSymbol(")")) {
            return tokens[beforeParentheses(before)].word() in BRANCH_AFTER_CONDITION
        }

        return tokens[before].word() in BRANCH_AFTER
    }

    /** Skips an object expression, such as `object : T { … }` or `object { … }`. */
    private fun anonymousObject() {
        index++
        supertypes()
        block()
    }

    /** Skips a clause such as `where T : A, U : B`, if there is one. */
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

    /** Reads a class body, `{ … }`. When [enum], the body starts with the entries of an `enum class`. */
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
     * Reads the entries of an `enum class` and returns their names. Their annotations, arguments and bodies are
     * skipped.
     *
     * A `;` after the last entry is skipped too. It is only optional when the body ends there.
     *
     * @throws SourceSyntaxException when a declaration follows the entries without a `;`, which Kotlin refuses. Its
     *   first modifier would otherwise be read as an entry.
     */
    private fun entries(): List<String> {
        val entries = mutableListOf<String>()
        do {
            entries += entry() ?: break
        } while (skipPastNewlines(","))

        val ended = skipPastNewlines(";") || isPastNewlines("}")
        skipNewlines()
        if (!ended && current() != null) {
            throw syntaxError(expected("',', ';' or '}'"))
        }

        return entries
    }

    /** Reads an entry of an `enum class` and returns its name, or null when no entry follows. */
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
     * Reads a property with its name, type and value.
     *
     * The value is the initializer or, without one, the value of the getter (see [accessors]). A delegated property,
     * `by …`, has no value.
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
     * Reads the name of a function or property.
     *
     * Type parameters, annotations and a receiver type may come before the name, over several lines. These are skipped.
     * For example: `<T> @A T?.f` or `((A) -> B).f`.
     *
     * @param what the description of the name for the error message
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
     * Reads the rest of a receiver type and the name of the declaration after it, and returns that name.
     *
     * For example, the result is `f` for `A<B>?.C.f`. A declaration without a receiver has only its own name, which is
     * [first].
     *
     * @param first the name that was already read, or null after a receiver type in parentheses
     * @param what the description of the name for the error message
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

    /** Reads the expression after `=` or `by`. There may be line breaks before and after the `=` or `by`. */
    private fun value(): Expr {
        skipNewlines()
        index++
        skipNewlines()
        return expression(statement = true)
    }

    /**
     * Reads the accessors after a property and returns the value of the getter (see [accessorValue]).
     *
     * Returns null when there is no getter, or when the getter has no body.
     */
    private fun accessors(): Expr? {
        var getter: Expr? = null
        while (true) {
            val accessor = accessor() ?: return getter
            val value = accessorValue()
            if (accessor == "get") {
                getter = value
            }
        }
    }

    /**
     * Reads the start of an accessor or explicit backing field, and returns its keyword `get`, `set` or `field`.
     *
     * Modifiers and annotations before the keyword are skipped. When no accessor or backing field follows, nothing is
     * read and the result is null.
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
     * Reads the rest of an accessor after its keyword, which can have a parameter, a type and a body.
     *
     * - A body such as `= 1` gives the value of that expression.
     * - A block body gives [Expr.Other].
     * - An accessor without a body gives null.
     */
    private fun accessorValue(): Expr? {
        skipArguments()
        if (skipPastNewlines(":")) {
            type()
        }

        if (isPastNewlines("=")) {
            return value()
        }

        if (!isPastNewlines("{")) {
            return null
        }

        val start = index
        block()
        return Expr.Other(text(start, index))
    }

    /** Skips a function with its signature and its body. */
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

    /** Reads a type alias such as `typealias A<T> = B`, and keeps only its name and whether it is private. */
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
     * Skips a secondary constructor, with its parameters, its call of another constructor and its body.
     *
     * @param inClass whether the constructor is in a class body, the only place where Kotlin allows one
     * @throws SourceSyntaxException when [inClass] is false. The constructor then belongs to a class that this parser
     *   misread, and that must not go unnoticed.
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

    /** Skips the call of another constructor, `this(…)` or `super(…)`. */
    private fun constructorCall() {
        skipNewlines()
        name("'this' or 'super'")
        if (!isSymbol("(")) {
            throw syntaxError(expected(OPEN_PARENTHESIS))
        }

        skipBrackets()
    }

    /**
     * Skips a block, `{ … }`, and the line breaks before it.
     *
     * @throws SourceSyntaxException when no block follows
     */
    private fun block() {
        skipNewlines()
        if (!isSymbol("{")) {
            throw syntaxError(expected("'{'"))
        }

        skipBrackets()
    }

    /**
     * Reads a type.
     *
     * **Forms.** A type is a name with its type arguments, or a function type with or without a receiver. Any type may
     * be in parentheses and may be nullable.
     *
     * **Prefixes.** Annotations, `suspend` and `context(…)` before the type are skipped.
     *
     * **Line breaks.** Line breaks inside the type are ignored. Line breaks after the type are not read, because they
     * can end the declaration.
     */
    private fun type(): TypeRef =
        overLines {
            skipTypePrefix()
            if (isSymbol("(")) parenthesizedType() else plainType()
        }

    /**
     * Reads a type that starts with `(`.
     *
     * This is a function type or a type in parentheses. Either one can also be the receiver of another function type,
     * such as `(A).() -> B`.
     */
    private fun parenthesizedType(): TypeRef {
        val type = functionType()
        // After a receiver in parentheses comes the name of a function, `fun ((A) -> B).twice()`, or a `(`.
        val receiver = isAnySymbol(RECEIVER) && significant(index + 1, 1).isSymbol("(")
        return if (receiver) functionType(type) else type
    }

    /**
     * Reads a type that starts with a name.
     *
     * - `A` is a named type.
     * - `A & Any` is a type that is never null, and is returned as `A`.
     * - `A.(B) -> C` is a function type with a receiver.
     */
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

    /** Skips any annotations, `suspend` and `context(…)` before a type, in any order. */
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

    /** Reads a named type such as `A<B>.C<D>?`, with the type arguments of each part. */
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

    /** Reads a type argument, which is `*` or a type. An `in` or `out` before the type is skipped. */
    private fun typeArgument(): TypeRef {
        if (isSymbol("*")) {
            index++
            return TypeRef(STAR)
        }

        skipVariance()
        return type()
    }

    /**
     * Skips an `in` or `out` before a type argument or type parameter, with the annotations around it.
     *
     * Right before a `,` or `>` the word is the name itself, as `Map<in, out>` names two classes. So is `out` before the
     * `:` of a bound, as in `class Box<out : Any>`.
     */
    private fun skipVariance() {
        while (true) {
            when {
                isSymbol("@") -> annotations()
                VARIANCE[current()?.word()]?.contains(significant(index + 1, 1).text) == false -> index++
                else -> return
            }
        }
    }

    /**
     * Reads the rest of a function type after its [receiver], such as `.(B) -> C` in `A.(B) -> C`.
     *
     * The receiver is nullable when a `?.` follows, because the lexer reads the `?` and `.` of `A?.(B) -> C` as one
     * symbol.
     */
    private fun functionType(receiver: TypeRef): TypeRef {
        val type = if (isSymbol("?.")) receiver.copy(nullable = true) else receiver
        index++
        if (!isSymbol("(")) {
            throw syntaxError(expected(OPEN_PARENTHESIS))
        }

        return TypeRef("$type." + functionType().name)
    }

    /**
     * Reads a function type, `(A, B) -> C`, or a type in parentheses, `(A)?`.
     *
     * A function type becomes one type with its whole signature as the name.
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

    /** Reads the types of the parameters in a function type. A name before a type is skipped. */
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

    /** Skips any `?` after a type and returns whether there was one, which makes the type nullable. */
    private fun nullable(): Boolean {
        var nullable = false
        while (isSymbol("?")) {
            index++
            nullable = true
        }

        return nullable
    }

    /**
     * Reads an expression, and returns [Expr.Other] when it is not a simple expression.
     *
     * These expressions are simple:
     *
     * - A literal, a string template, a name, a class literal or an array.
     * - The operators `+`, `-`, `*`, `/` and `%` and the signs `+` and `-`, applied to simple expressions.
     * - A simple expression in parentheses.
     *
     * @param statement whether a line break can end the expression, as after the `=` of a property but not in an
     *   argument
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
     * Checks whether an expression ends at [index]. The end of the tokens always ends it.
     *
     * - In a [statement], the expression ends at `;`, `}` or a line break, unless it continues after that line break.
     * - Elsewhere, the expression ends at `,`, `)` or `]`.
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
     * Reads operands with [operand] and joins them from left to right with the [operators] between them.
     *
     * A line break may follow an operator. Returns null when one of the operands is not a simple expression (see
     * [expression]).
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
     * Returns a number literal with the type that Kotlin gives it.
     *
     * - A whole number such as `80`, `0xFF` or `0b101` is an [Int]. It is a [Long] with the suffix `L` or when it does
     *   not fit in an [Int], such as `0xFFFFFFFF`.
     * - A floating-point number such as `0.5` or `1e3` is a [Double], or a [Float] with the suffix `f`.
     *
     * Returns null for an unsigned number such as `1u`, and for a whole number that does not fit in a [Long]. A
     * floating-point number that is too large for its type becomes infinity.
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

    /**
     * Returns [value] as an [Int] if possible.
     *
     * The result is a [Long] when [value] does not fit in an [Int], or when its [text] has the suffix `L`.
     */
    private fun whole(
        text: String,
        value: Long,
    ): Number = if (text.endsWith('l') || value.toInt().toLong() != value) value else value.toInt()

    /**
     * Reads `true`, `false`, `null`, a name, a class literal or an array.
     *
     * An array is a call of `arrayOf`, `intArrayOf`, `longArrayOf` or `emptyArray` with only simple expressions as
     * arguments (see [expression]). Any other call gives null.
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

    /** Reads an expression in parentheses or an array literal, `[…]`. Returns null for anything else. */
    private fun grouped(token: Token): Expr? =
        when (token.text) {
            "(" -> items(")")?.takeIf { it.first.size == 1 }?.first?.single()
            "[" -> items("]")?.let { Expr.Array(it.first, it.second) }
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
        depth++
        val items = separated(close)?.takeIf { isSymbol(close) }
        depth--
        if (items == null) {
            return null
        }

        index++
        return items to text(start, index)
    }

    /**
     * Reads the comma-separated expressions before [close], or returns null when one of them is not a simple
     * expression.
     */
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
     * Skips an expression.
     *
     * **End.** The expression ends at a `;` or at a closing bracket that was opened outside it. In a [statement] it can
     * also end at a line break (see [continues]). Elsewhere it also ends at a `,`, and line breaks are ignored.
     *
     * **Types.** The type after `as` or `is` and the type arguments of a call are skipped as a whole. A `,` or `>`
     * inside them therefore does not end the expression.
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

    /**
     * Checks whether [token] ends an expression, as a `;` or a closing bracket. Outside a [statement], a `,` ends it
     * too.
     */
    private fun endsExpression(
        token: Token,
        statement: Boolean,
    ): Boolean {
        val ends = if (token.text == ",") !statement else token.text in EXPRESSION_ENDS
        return ends && token.type == TokenType.SYMBOL
    }

    /** Skips [token] in an expression, together with the type, object body or brackets that belong to it. */
    private fun skipToken(token: Token) {
        when {
            token.word() == "object" -> anonymousObject()
            token.word() == "super" -> superReference()
            token.word() in CASTS -> cast()
            token.type == TokenType.SYMBOL -> skipSymbol(token)
            else -> index++
        }
    }

    /**
     * Skips `super` with its type and label, as in `super<B>@A`.
     *
     * The `@` of this label follows a `>` and not a name, so [opensAnnotation] would take it for an annotation.
     */
    private fun superReference() {
        index++
        if (isSymbol("<")) {
            skipAngles()
        }

        if (isSymbol("@")) {
            index++
        }
    }

    /**
     * Skips the symbol [token] in an expression, together with the annotation, brackets or type arguments that it
     * opens.
     */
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
     * Checks whether [token] is the `@` of an annotation and not of a label.
     *
     * The `@` of a label is attached to a name, as in `l@ {` or `this@A`. With a space between them, as in `data @A`,
     * it opens an annotation.
     */
    private fun opensAnnotation(token: Token): Boolean = token.text == "@" && !token.attached

    /** Skips an annotation in an expression, and the line breaks between it and what it annotates. */
    private fun skipAnnotation() {
        annotations()
        skipNewlines()
    }

    /**
     * Skips a `<` that is a comparison, and the line breaks after it. The expression continues on the next line.
     *
     * A `>` at the end of a line does not get the same treatment, because it can also close type arguments. If the
     * parser took such a `>` for a comparison, it would lose the declaration on the next line. An expression with a
     * line break after a comparison `>` therefore cannot be read, and stops the export.
     */
    private fun lessThan() {
        index++
        skipNewlines()
    }

    /** Skips a cast or type check, such as `as T`, `as? T` or `is T`. */
    private fun cast() {
        index++
        if (isSymbol("?")) {
            index++
        }

        skipNewlines()
        type()
    }

    /**
     * Checks whether the `<` at [from] opens type arguments, and is not a comparison.
     *
     * For example: `emptyMap<String, Int>()` or `List<String>::class`. The `<` opens type arguments when all of these
     * are true:
     *
     * - A name comes right before it.
     * - Only tokens that type arguments can hold come before its matching `>`.
     * - That `>` is followed by `(`, `::`, `.`, `?.` or `{`.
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
     * Checks whether the expression before the line break at [index] continues after it, as Kotlin's grammar allows.
     *
     * The expression continues in each of these cases:
     *
     * - The line ends with an operator ([CONTINUES_AFTER]) or with a keyword such as `else` ([CONTINUES_AFTER_WORDS]).
     * - The line ends with the condition of an `if`.
     * - The next line starts with a token such as `.`, `?:`, `else` or `{` ([CONTINUES_BEFORE]).
     */
    private fun continues(): Boolean =
        // A statement holds a token before its line break: at least its `=`.
        goesOnAfter(significantAt(index - 1, -1)) || significant(index, 1).text in CONTINUES_BEFORE

    /** Checks whether an expression continues on the next line after the token at [at], the last one on its line. */
    private fun goesOnAfter(at: Int): Boolean {
        val token = tokens[at]
        return when {
            token.type != TokenType.SYMBOL -> token.word() in CONTINUES_AFTER_WORDS
            token.text == ")" -> closesIfCondition(at)
            else -> token.text in CONTINUES_AFTER
        }
    }

    /** Checks whether the `)` at [at] closes the condition of an `if`. The branch may then start on the next line. */
    private fun closesIfCondition(at: Int): Boolean = isWord("if", beforeParentheses(at))

    /** Returns the index of the token right before the `(` that matches the `)` at [at]. */
    private fun beforeParentheses(at: Int): Int {
        var open = at
        var level = 0
        do {
            level += PARENTHESES[tokens[open].text.takeIf { tokens[open].type == TokenType.SYMBOL }] ?: 0
            open--
        } while (level > 0)

        return open
    }

    /** Skips type arguments or type parameters, `<…>`, with everything nested in them. */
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

    /** Skips the arguments or parameters in parentheses, `(…)`, if there are any. */
    private fun skipArguments() {
        if (isSymbol("(")) {
            skipBrackets()
        }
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
                token.text in CLOSING -> matches(BRACKETS.getValue(open.removeLast().text), token)
                token.text == "@" -> keepAnnotation(open)
            }

            index++
        } while (open.isNotEmpty())
    }

    /** Adds the annotations at [index] to [inCode] when at least one of the [opened] brackets is a `{`. */
    private fun keepAnnotation(opened: List<Token>) {
        if (opensAnnotation(tokens[index]) && opened.any { it.text == "{" }) {
            inCode += tokens.annotationsAt(index)
        }
    }

    /**
     * Checks that [token] is [closer], the bracket that must close the last open one.
     *
     * @throws SourceSyntaxException when it is another bracket
     */
    private fun matches(
        closer: String,
        token: Token,
    ) {
        if (token.text != closer) {
            throw syntaxError(expected("'$closer'"))
        }
    }

    /**
     * Moves past the bracket at [index], runs [read], and then moves past the [closer] of that bracket.
     *
     * Line breaks between the brackets are insignificant.
     */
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
     * Runs [read] with line breaks ignored, as they are inside brackets.
     *
     * If [read] also moved past line breaks at the end, the cursor goes back to before them. They can still end the
     * declaration.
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

    /**
     * Moves past [closer], the bracket that closes [opening].
     *
     * @throws SourceSyntaxException when another token or the end of the file comes first
     */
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

    /**
     * Moves [skip] tokens ahead and reads the name there.
     *
     * @param what the description of the name for the error message
     * @throws SourceSyntaxException when there is no name at that place
     */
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
     * Returns the token at the cursor, or null at the end of the tokens.
     *
     * Line breaks inside brackets are insignificant. The cursor therefore first moves past them.
     */
    private fun current(): Token? {
        if (depth > 0) {
            skipNewlines()
        }

        return tokens.getOrNull(index)
    }

    /**
     * Checks whether there is still something to read before [closer]. Returns false at the end of the tokens as well.
     */
    private fun before(closer: String): Boolean = current()?.isSymbol(closer) == false

    /**
     * Checks whether the token at the cursor is [symbol]. Inside brackets, line breaks are skipped first (see
     * [current]).
     */
    private fun isSymbol(symbol: String): Boolean = current()?.isSymbol(symbol) == true

    /** Checks whether the token at [at] is [symbol]. Line breaks are never skipped. */
    private fun isSymbol(
        symbol: String,
        at: Int,
    ): Boolean = tokens.getOrNull(at)?.isSymbol(symbol) == true

    /** Checks whether the token at the cursor is one of [symbols]. Inside brackets, line breaks are skipped first. */
    private fun isAnySymbol(symbols: Set<String>): Boolean =
        current()?.let { it.type == TokenType.SYMBOL && it.text in symbols } == true

    /** Checks whether the token at the cursor is the keyword [word]. Inside brackets, line breaks are skipped first. */
    private fun isWord(word: String): Boolean = current()?.word() == word

    /** Checks whether the token at [at] is the keyword [word]. Line breaks are never skipped. */
    private fun isWord(
        word: String,
        at: Int,
    ): Boolean = tokens.getOrNull(at)?.word() == word

    private fun isName(at: Int): Boolean = tokens.getOrNull(at)?.type == TokenType.IDENTIFIER

    /**
     * Checks whether the first token from [index] that is not a line break is [text]. A name in backticks never
     * matches.
     */
    private fun isPastNewlines(text: String): Boolean {
        val token = significant(index, 1)
        return token.text == text && !token.quoted
    }

    /**
     * Returns the first token from index [from] that is not a line break, or [END] when there is none.
     *
     * @param step the direction of the search, which is 1 for forward and -1 for backward
     */
    private fun significant(
        from: Int,
        step: Int,
    ): Token = tokens.getOrNull(significantAt(from, step)) ?: END

    /** Returns the index of the token that [significant] finds, or an index outside the tokens when there is none. */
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
     * Skips line breaks and the [symbol] after them, and returns true.
     *
     * When another token follows the line breaks, nothing is read and the result is false.
     */
    private fun skipPastNewlines(symbol: String): Boolean {
        if (!isPastNewlines(symbol)) {
            return false
        }

        skipNewlines()
        index++
        return true
    }

    /** Skips any line breaks and `;`, which separate declarations. */
    private fun skipSeparators() {
        while (tokens.getOrNull(index)?.let { it.type == TokenType.NEWLINE || it.isSymbol(";") } == true) {
            index++
        }
    }

    /**
     * Returns the tokens from [start] up to [end] as text, without line breaks.
     *
     * There is a space only between two adjacent names or literals.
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

    /**
     * Returns the message that [what] was expected but something else is at [index], together with the line of the
     * error.
     */
    private fun expected(what: String): Pair<String, Int> {
        // Only a token read before can bring the parser to the end.
        val token = tokens.getOrNull(index) ?: return "$what expected, but the file ends" to tokens.last().line
        val found = if (token.type == TokenType.NEWLINE) "a line break" else token.shown
        return "$what expected, but found $found" to token.line
    }

    private fun syntaxError(reasonAndLine: Pair<String, Int>) =
        SourceSyntaxException(
            reason = reasonAndLine.first,
            line = reasonAndLine.second,
            hint = INFIX_HINT.takeIf { isAfterInfixName() },
        )

    /**
     * Checks whether the line before the token at [index] ends with what can be the name of an infix function.
     *
     * For example: `"a" to`, with the second operand on the next line. Kotlin then continues the expression, but this
     * parser ends it at the name. The error that follows gets a hint about this.
     */
    private fun isAfterInfixName(): Boolean {
        val name = significantAt(index - 1, -1)
        val atLineEnd = isName(name) && name < index - 1
        return atLineEnd && endsOperand(name - 1)
    }

    /**
     * Checks whether the token at [at] can end an operand, as a literal, a name or a closing bracket.
     *
     * A keyword that starts a declaration does not count as a name (see [DECLARING]).
     */
    private fun endsOperand(at: Int): Boolean {
        val token = tokens.getOrNull(at) ?: return false
        return when (token.type) {
            TokenType.SYMBOL -> token.text in CLOSING
            else -> token.type in WORDS && token.word() !in DECLARING
        }
    }

    /** Creates the error for a file that ends before [closer]. The error gets the line of [opening]. */
    private fun unclosed(
        closer: String,
        opening: Token,
    ) = SourceSyntaxException("'$closer' expected, but the file ends", opening.line)

    /** The declarations in a class body or a file. */
    private class Body(
        val entries: List<String> = emptyList(),
        val classes: List<ClassDecl> = emptyList(),
        val properties: List<PropertyDecl> = emptyList(),
        val aliases: List<AliasDecl> = emptyList(),
    )

    /**
     * A supertype in a class header.
     *
     * @property called whether the header calls its constructor, as in `Base(id)`, which makes it the superclass
     */
    private class Supertype(
        val type: TypeRef,
        val called: Boolean,
    )

    private companion object {
        const val A_NAME = "a name"
        const val OPEN_PARENTHESIS = "'('"
        const val COMPANION = "Companion"

        /**
         * The empty token that [significant] returns when it reaches the start or end of the tokens. It matches
         * nothing.
         */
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

        /**
         * The keywords that come right before the name of a declaration. A name after one of these is not an infix
         * function.
         */
        val DECLARING = KINDS.keys + PROPERTY + setOf("fun", "typealias", "package", "import")

        const val INFIX_HINT =
            "The export does not read on after the name of an infix function, such as to, at the end of a line: " +
                "write what follows on that line, or the whole expression in parentheses"

        /** The keywords of a property's accessors and of its explicit backing field. */
        val ACCESSORS = setOf("get", "set", "field")

        /** The words for a variance, each with the symbols before which it is a name instead. */
        val VARIANCE = mapOf("in" to setOf(",", ">"), "out" to setOf(",", ">", ":"))
        val CASTS = setOf("as", "is")

        /** The symbols between a receiver type and the name of an extension, or the `(` of a function type. */
        val RECEIVER = setOf(".", "?.")

        /** The symbols that can follow the first name of a receiver type, up to the name of the declaration. */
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

        /** The symbols that may occur in type arguments. */
        val IN_TYPE_ARGUMENTS = setOf("<", ">", ",", ".", "?", "*", "(", ")", "->", "@", ":")
        val TYPE_ARGUMENT_TOKENS = setOf(TokenType.IDENTIFIER, TokenType.SYMBOL, TokenType.NEWLINE)
        val AFTER_TYPE_ARGUMENTS = setOf("(", "::", ".", "?.", "{")

        /** The operators after which an expression continues on the next line. */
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

        /** The keywords after which an expression continues on the next line, such as the `else` of `if (c) 1 else`. */
        val CONTINUES_AFTER_WORDS = setOf("if", "else", "when", "throw", "in")

        /**
         * The tokens that continue the expression of the previous line when they start a line.
         *
         * A `{` in this place opens the body of a `when (x)`, an `if`, an `else`, a `try` or an `object : T`.
         */
        val CONTINUES_BEFORE = setOf("=", ":", ".", "?.", "?:", "&&", "||", "as", "else", "catch", "finally", "{")

        /** The keywords that can come right before the `{` of a branch. */
        val BRANCH_AFTER = setOf("else", "when", "try", "finally")

        /** The keywords of a branch that have a condition or parameter in parentheses before the `{`. */
        val BRANCH_AFTER_CONDITION = setOf("if", "when", "catch")

        val PARENTHESES = mapOf(")" to 1, "(" to -1)
    }
}

/** Returns the text of a character literal. */
private fun List<StringPart>.text(): String = (single() as StringPart.Text).value
