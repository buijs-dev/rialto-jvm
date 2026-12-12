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

import dev.buijs.rialto.export.jvmsource.ClassDecl
import dev.buijs.rialto.export.jvmsource.ClassKind
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.jvmsource.SourceLanguage
import java.util.IdentityHashMap

/**
 * Where a name is written: in [file], in the bodies of [classes], the outermost first. An annotation on a parameter
 * or a component is in the body of its class; one on the class itself is not, so it sees neither the constants nor
 * the nested classes of that class, as neither compiler lets it.
 */
internal class Scope(
    val file: SourceFile,
    val classes: List<ClassDecl>,
) {
    val isJava: Boolean
        get() = file.language == SourceLanguage.JAVA

    val dialect: Dialect
        get() = Dialect.of(file.language)
}

/** A class of the sources, where it is declared: in [file], nested in [enclosing], the outermost first. */
internal class Located(
    val file: SourceFile,
    val enclosing: List<ClassDecl>,
    val declaration: ClassDecl,
) {
    /** Its name with its package and the classes it is nested in: `q.Outer.Inner`. */
    val qualified: String =
        (listOfNotNull(file.packageName.ifEmpty { null }) + enclosing.map { it.name } + declaration.name)
            .joinToString(".")

    /** Where it is declared, where its supertypes are named. */
    val outside: Scope
        get() = Scope(file, enclosing)

    /** Its body. */
    val inside: Scope
        get() = Scope(file, enclosing + declaration)

    val isJava: Boolean
        get() = file.language == SourceLanguage.JAVA

    /** Whether Kotlin finds the constants of its companion, or in Java its fields, from a class that extends it. */
    val isClass: Boolean
        get() = declaration.kind == ClassKind.CLASS

    /** Its companion object, which only a Kotlin class may have. */
    val companion: ClassDecl?
        get() = declaration.classes.firstOrNull { "companion" in it.modifiers }
}

/** What a name stands for where it is written, as far as the sources declare it. */
internal sealed interface Found {
    /** A class of the sources. */
    data class Class(
        val located: Located,
    ) : Found

    /** A Kotlin type alias, by its [qualified] name: the export does not read the type it stands for. */
    data class Alias(
        val qualified: String,
    ) : Found

    /** A type parameter of the class the name is written in, or of a class around it. */
    data class TypeParameter(
        val name: String,
    ) : Found
}

/**
 * Every class of the sources, found by its name as the compiler of the language of a [Scope] finds it: a class nested
 * in the class the name is written in, or in an enclosing class, also one it inherits, or else, in Kotlin, one nested
 * in its companion; then one imported by its name; then one of the same package; then one imported with `*`. Two
 * found at once are ambiguous, and so none. A class outside the sources is known by the qualified name its imports
 * give it, see [outside].
 *
 * A type parameter and a Kotlin type alias are found as a class is, and hide one, see [named]: Kotlin finds a type
 * parameter of a class before what its body declares or inherits, and Java after the classes its body declares and
 * before those it inherits. A Kotlin class that is not `inner` does not know the type parameters of the classes
 * around it. An alias is found where a class of its place would be: nested in a class, imported, in the package,
 * where a `private` one is known in its own file only, or imported with `*`. Verified with kotlinc 2.4.21 and javac
 * 25.
 */
internal class Classes(
    files: List<SourceFile>,
) {
    /** Every class, each before the classes in its body. */
    val all: List<Located> = files.flatMap { file -> file.classes.flatMap { located(file, emptyList(), it) } }

    private val byDeclaration = IdentityHashMap<ClassDecl, Located>().apply { all.forEach { put(it.declaration, it) } }
    private val byQualified = all.groupBy { it.qualified }
    private val topLevel = all.filter { it.enclosing.isEmpty() }.groupBy { it.file.packageName }
    private val packages = files.map { it.packageName }.toSet()

    /** The type aliases a name may reach from outside their file, each by its qualified name with its file. */
    private val aliases: Map<String, SourceFile> = files.flatMap(::topLevelAliases).toMap() + memberAliases()

    /** Those of [aliases] in a package with a name, which a name with that package reaches. */
    private val packaged = aliases.filterValues { it.packageName.isNotEmpty() }.keys
    private val supertypes = IdentityHashMap<Located, List<Located>>()

    fun of(declaration: ClassDecl): Located = byDeclaration.getValue(declaration)

    /** The class of the qualified name [name], `q.Outer.Inner`; null when the sources declare none, or two. */
    fun qualified(name: String): Located? = byQualified[name]?.singleOrNull()

    /** The top-level classes of the package [name]. */
    fun inPackage(name: String): List<Located> = topLevel[name].orEmpty()

    /**
     * The class that [path] names in [scope]: `Limits`, `Outer.Inner` or `q.Limits`; null when none, also when a type
     * alias or a type parameter has the name there, see [named].
     */
    fun find(
        path: List<String>,
        scope: Scope,
    ): Located? = (named(path, scope) as? Found.Class)?.located

    /**
     * What [path] names in [scope] as far as the sources declare it: a class, or the type alias or type parameter
     * that the compiler finds there instead; null when none of them.
     */
    fun named(
        path: List<String>,
        scope: Scope,
    ): Found? {
        val first = named(path.first(), scope) ?: return qualified(path, scope)
        var located = (first as? Found.Class)?.located ?: return first
        path.drop(1).forEach { name -> located = nested(located, name) ?: return alias(member(located, name), scope) }
        return Found.Class(located)
    }

    /**
     * What [path] names with its package, `q.Limits` or `q.Outer.Inner`, when its first part is nothing of the sources
     * where it is written. A class of the package without a name has no such name, so it is found from its own package
     * or through an import only: else a name that an import hides, or that the sources do not have where it is
     * written, would find it from anywhere. Kotlin does reach `Outer.Inner` in that package from another one, but only
     * when nothing it imports by default is an `Outer`, which the export cannot tell. The same goes for a type alias.
     */
    private fun qualified(
        path: List<String>,
        scope: Scope,
    ): Found? {
        val name = path.joinToString(".")
        val located = qualified(name)?.takeUnless { it.file.packageName.isEmpty() }
        return located?.let(Found::Class) ?: alias(name, scope).takeIf { name in packaged }
    }

    /** The type alias of the qualified name [name], which only a Kotlin source knows; null when there is none. */
    private fun alias(
        name: String,
        scope: Scope,
    ): Found.Alias? = Found.Alias(name).takeIf { name in aliases && !scope.isJava }

    /** The class or the type alias of the qualified name [name], as an import of that name brings it. */
    private fun declared(
        name: String,
        scope: Scope,
    ): Found? = qualified(name)?.let(Found::Class) ?: alias(name, scope)

    /**
     * The qualified name of the class outside the sources that [path] names in [scope], as the imports of its file
     * tell it: one imported by its name, else one of [known] in a package imported with `*`, or else in one its
     * language imports by default, which goes first for a name of [Dialect.isDefault], or else, in Java, the one a
     * module import brings, see [module]; any other name as written. A class of the sources goes before it, see [find].
     */
    fun outside(
        path: List<String>,
        scope: Scope,
        known: Set<String> = scope.dialect.known,
    ): String {
        val rest = path.drop(1)
        val imports = scope.file.imports.filterNot { it.static }
        val imported = imports.filterNot { it.all }.firstOrNull { it.name == path.first() }
        if (imported != null) {
            return (listOf(imported.path) + rest).joinToString(".")
        }

        val dialect = scope.dialect
        val onDemand = imports.filter { it.all }.map { it.path }
        val packages =
            if (dialect.isDefault(path.first())) {
                dialect.defaultImports + onDemand
            } else {
                onDemand + dialect.defaultImports
            }

        val written = path.joinToString(".")
        return packages.map { "$it.$written" }.firstOrNull { it in known } ?: module(path, scope) ?: written
    }

    /**
     * The class of [path] that the module imports of [scope] bring, which only Java has (JEP 511): the one public class
     * of its name in the modules imported, when no import with `*`, static or not, or by default brings a class of the
     * name, as such an import goes first. Null when none does, when more do, which javac refuses as ambiguous, or when
     * an import is one the export cannot see into, see [JavaModules.brings].
     */
    private fun module(
        path: List<String>,
        scope: Scope,
    ): String? {
        val modules = scope.file.modules
        if (modules.isEmpty()) {
            return null
        }

        val name = path.first()
        val onDemand =
            scope.file.imports
                .filter { it.all }
                .map { it.path } + scope.dialect.defaultImports
        if (onDemand.any { brings(it, name) != false }) {
            return null
        }

        val found = modules.flatMap { JavaModules.classes(it, name) ?: return null }.distinct()
        return found.singleOrNull()?.let { (listOf(it) + path.drop(1)).joinToString(".") }
    }

    /**
     * The classes [located] extends or implements, as far as the sources declare them. A cycle of supertypes, which
     * no compiler allows, ends where it returns.
     */
    fun supertypes(located: Located): List<Located> {
        supertypes[located]?.let { return it }
        supertypes[located] = emptyList()
        val found = located.declaration.supertypes.mapNotNull { find(it.name.split('.'), located.outside) }
        supertypes[located] = found
        return found
    }

    /** [located] and the classes it inherits from, each once: in Java all of them, in Kotlin only its superclasses. */
    fun lineage(
        located: Located,
        java: Boolean,
    ): List<Located> {
        val lineage = linkedSetOf<Located>()
        val next = ArrayDeque(listOf(located))
        while (next.isNotEmpty()) {
            val current = next.removeFirst()
            if (lineage.add(current)) {
                next += supertypes(current).filter { java || it.isClass }
            }
        }

        return lineage.toList()
    }

    /**
     * Whether `import [path].*;` brings a class [name]: one of the package [path] of the sources, or see
     * [JavaModules.brings]; null when the export cannot tell.
     */
    fun brings(
        path: String,
        name: String,
    ): Boolean? =
        if (path in packages) {
            inPackage(path).any { it.declaration.name == name }
        } else {
            JavaModules.brings(path, name)
        }

    /**
     * The classes of the sources of the name [name] that the imports with `*` of the file of [scope] bring: those of
     * a package, and those nested in a class.
     */
    fun starred(
        name: String,
        scope: Scope,
    ): List<Located> =
        scope.file.imports
            .filter { it.all }
            .flatMap { import ->
                inPackage(import.path).filter { it.declaration.name == name } +
                    listOfNotNull(qualified(import.path)?.let { nested(it, name) })
            }.distinct()

    /**
     * What [name] is in the classes that [scope] is written in, the innermost first, without an import. A Kotlin class
     * that is not `inner` ends what is known of the type parameters of the classes around it; a Java class that is
     * static does so too, but javac still finds the type parameter, and then refuses it.
     */
    private fun inClasses(
        name: String,
        scope: Scope,
    ): Found? {
        var parameters = true
        scope.classes.asReversed().forEach { declaration ->
            inBody(of(declaration), name, parameters, scope)?.let { return it }
            parameters = parameters && keepsParameters(declaration, scope)
        }

        return null
    }

    private fun keepsParameters(
        declaration: ClassDecl,
        scope: Scope,
    ): Boolean = scope.isJava || "inner" in declaration.modifiers

    /**
     * What [name] is in the body of [located], without an import: in Kotlin a type parameter of the class, when its
     * [parameters] are known there, then a class or alias nested in it or in a class it inherits from, or else one
     * nested in its companion, but not in the companion of a class it inherits from. In Java a class nested in it,
     * then a type parameter, then a class nested in one it inherits from.
     */
    private fun inBody(
        located: Located,
        name: String,
        parameters: Boolean,
        scope: Scope,
    ): Found? {
        val known = parameters && name in located.declaration.typeParameters
        val parameter = { Found.TypeParameter(name).takeIf { known } }
        val own = { member(located, name, scope) }
        val inherited = { lineage(located, located.isJava).drop(1).firstNotNullOfOrNull { member(it, name, scope) } }
        val companion = { located.companion?.let { member(of(it), name, scope) } }
        val kotlin = listOf(parameter, own, inherited, companion)
        val levels = if (located.isJava) listOf(own, parameter, inherited) else kotlin
        return levels.firstNotNullOfOrNull { it() }
    }

    /** The class or the type alias [name] that the body of [outer] declares. */
    private fun member(
        outer: Located,
        name: String,
        scope: Scope,
    ): Found? = nested(outer, name)?.let(Found::Class) ?: alias(member(outer, name), scope)

    /** The qualified name of [name], declared in the body of [outer]. */
    private fun member(
        outer: Located,
        name: String,
    ): String = "${outer.qualified}.$name"

    /** The type aliases at the top level of [file] that another file knows, by their qualified names. */
    private fun topLevelAliases(file: SourceFile): List<Pair<String, SourceFile>> =
        file.aliases.filterNot { it.private }.map { topLevel(file, it.name) to file }

    /** The type aliases that the body of a class declares, by their qualified names. */
    private fun memberAliases(): List<Pair<String, SourceFile>> =
        all.flatMap { located -> located.declaration.aliases.map { member(located, it.name) to located.file } }

    /** The qualified name of [name], declared at the top level of [file]. */
    private fun topLevel(
        file: SourceFile,
        name: String,
    ): String = if (file.packageName.isEmpty()) name else "${file.packageName}.$name"

    /**
     * What the package of the file of [scope] declares as [name]: its classes, and a type alias, also a `private` one
     * of the file itself.
     */
    private fun inPackage(
        name: String,
        scope: Scope,
    ): List<Found> {
        val file = scope.file
        val classes = inPackage(file.packageName).filter { it.declaration.name == name }
        val qualified = topLevel(file, name)
        val own = Found.Alias(qualified).takeIf { file.aliases.any { it.name == name } }
        return classes.map(Found::Class) + listOfNotNull(own ?: alias(qualified, scope))
    }

    /** What the imports with `*` of the file of [scope] bring as [name]: classes, see [starred], and type aliases. */
    private fun onDemand(
        name: String,
        scope: Scope,
    ): List<Found> {
        val paths =
            scope.file.imports
                .filter { it.all }
                .map { it.path }

        return starred(name, scope).map(Found::Class) + paths.mapNotNull { alias("$it.$name", scope) }
    }

    private fun nested(
        outer: Located,
        name: String,
    ): Located? =
        outer.declaration.classes
            .firstOrNull { it.name == name }
            ?.let(::of)

    private fun named(
        name: String,
        scope: Scope,
    ): Found? {
        inClasses(name, scope)?.let { return it }

        val imports = scope.file.imports
        val named = imports.filter { !it.all && it.name == name }
        // An import of the name hides the classes of the package and of `*`, also when it is of a class outside the
        // sources; a static import may bring a field of that name instead.
        if (named.any { !it.static }) {
            return named.mapNotNull { declared(it.path, scope) }.distinct().singleOrNull()
        }

        val levels =
            sequenceOf(
                { named.mapNotNull { declared(it.path, scope) } },
                { inPackage(name, scope) },
                // A class imported by default goes before one imported with `*`, or makes it ambiguous.
                { if (scope.dialect.isDefault(name)) emptyList() else onDemand(name, scope) },
            )

        val found = levels.map { it().distinct() }.firstOrNull { it.isNotEmpty() }
        return found?.singleOrNull()
    }

    private fun located(
        file: SourceFile,
        enclosing: List<ClassDecl>,
        declaration: ClassDecl,
    ): List<Located> =
        listOf(Located(file, enclosing, declaration)) +
            declaration.classes.flatMap { located(file, enclosing + declaration, it) }
}
