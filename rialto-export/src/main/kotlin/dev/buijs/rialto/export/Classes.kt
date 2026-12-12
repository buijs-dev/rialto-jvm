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
import dev.buijs.rialto.export.jvmsource.Import
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.jvmsource.SourceLanguage
import java.util.IdentityHashMap

/**
 * Where a name is written: in [file], inside the bodies of [classes], the outermost first.
 *
 * An annotation on a parameter or a component is in the body of its class. One on the class itself is not, so it sees
 * neither the constants nor the nested classes of that class, as neither compiler lets it.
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

    /** The scope it is declared in, which is also where its supertypes and its own annotations are named. */
    val outside: Scope
        get() = Scope(file, enclosing)

    /** The scope of its body. */
    val inside: Scope
        get() = Scope(file, enclosing + declaration)

    val isJava: Boolean
        get() = file.language == SourceLanguage.JAVA

    /**
     * Whether it is a class, as opposed to an interface, object or record.
     *
     * In Kotlin only a class passes the constants of its companion on to a class that extends it.
     */
    val isClass: Boolean
        get() = declaration.kind == ClassKind.CLASS

    /** Its companion object, if any; only a Kotlin class may have one. */
    val companion: ClassDecl?
        get() = declaration.classes.firstOrNull { "companion" in it.modifiers }
}

/** What a name stands for where it is written, as far as the sources declare it. */
internal sealed interface Found {
    /** A class of the sources. */
    data class Class(
        val located: Located,
    ) : Found

    /** A Kotlin type alias, by its [qualified] name; the export does not read the type it stands for. */
    data class Alias(
        val qualified: String,
    ) : Found

    /** A type parameter of the class the name is written in, or of a class around it. */
    data class TypeParameter(
        val name: String,
    ) : Found
}

/**
 * Every class of the sources, looked up by name the way the compiler of a [Scope]'s language does.
 *
 * The order is: a class nested in the class the name is written in or in an enclosing class, also one it inherits, or
 * else, in Kotlin, one nested in its companion; then one imported by its name; then one of the same package; then one
 * imported with `*`. Two found at the same step are ambiguous, so neither is found. A class outside the sources is
 * known by the qualified name its imports give it, see [outside].
 *
 * A type parameter and a Kotlin type alias are found as a class is, and hide one, see [named]. Kotlin finds a type
 * parameter of a class before what its body declares or inherits; Java finds it after the classes its body declares
 * and before those it inherits. A Kotlin class that is not `inner` does not know the type parameters of the classes
 * around it. An alias is found where a class in its place would be: nested in a class, imported, in the package (a
 * `private` one only in its own file), or imported with `*`. Verified with kotlinc 2.4.21 and javac 25.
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

    /** The qualified names of the [aliases] in a named package, which a name written with that package reaches. */
    private val packaged = aliases.filterValues { it.packageName.isNotEmpty() }.keys
    private val supertypes = IdentityHashMap<Located, List<Located>>()

    fun of(declaration: ClassDecl): Located = byDeclaration.getValue(declaration)

    /** Returns the class of the qualified name [name], `q.Outer.Inner`; null when the sources declare none, or two. */
    fun qualified(name: String): Located? = byQualified[name]?.singleOrNull()

    /** The top-level classes of the package [name]. */
    fun inPackage(name: String): List<Located> = topLevel[name].orEmpty()

    /**
     * Returns the class that [path] names in [scope]: `Limits`, `Outer.Inner` or `q.Limits`.
     *
     * Null when there is none, also when a type alias or a type parameter has the name there, see [named].
     */
    fun find(
        path: List<String>,
        scope: Scope,
    ): Located? = (named(path, scope) as? Found.Class)?.located

    /**
     * Returns what [path] names in [scope], as far as the sources declare it.
     *
     * That is a class, or the type alias or type parameter that the compiler finds there instead; null when none of
     * them.
     */
    fun named(
        path: List<String>,
        scope: Scope,
    ): Found? {
        val first = Name(path.first(), scope).find() ?: return qualified(path, scope)
        var located = (first as? Found.Class)?.located ?: return first
        path.drop(1).forEach { name ->
            located = member(located, name, scope) ?: return alias("${located.qualified}.$name", scope)
        }

        return Found.Class(located)
    }

    /**
     * Returns what [path] names as a fully qualified name, `q.Limits` or `q.Outer.Inner`.
     *
     * This is the fallback when the first part of [path] is nothing of the sources where it is written. A class in the
     * unnamed package has no qualified name, so it is found only from its own package or through an import; otherwise a
     * name that an import hides, or that is unknown where it is written, would find it from anywhere. Kotlin does reach
     * `Outer.Inner` of that package from another one, but only when nothing it imports by default is an `Outer`, which
     * the export cannot tell. The same goes for a type alias.
     */
    private fun qualified(
        path: List<String>,
        scope: Scope,
    ): Found? {
        val name = path.joinToString(".")
        val located = qualified(name)?.takeUnless { it.file.packageName.isEmpty() }
        return located?.let(Found::Class) ?: alias(name, scope).takeIf { name in packaged }
    }

    /**
     * Returns the type alias of the qualified name [name]; null when there is none, or when [scope] is Java, which
     * knows no type aliases.
     */
    private fun alias(
        name: String,
        scope: Scope,
    ): Found.Alias? = Found.Alias(name).takeIf { name in aliases && !scope.isJava }

    /**
     * Returns the qualified name of the class outside the sources that [path] names in [scope], as the file's imports
     * tell it.
     *
     * In order: a class imported by its name; else one of [known] in a package imported with `*` or in a package the
     * language imports by default (the default packages go first for a name of [Dialect.isDefault]); else, in Java, the
     * one a module import brings, see [module]. Any other name comes back as written. Static imports are ignored. A
     * class of the sources goes before all of these, see [find].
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
     * Returns the qualified name of the class of [path] that the module imports of [scope] bring (Java only, JEP 511).
     *
     * That is the one public class of the name in the imported modules, provided no import with `*`, static or not,
     * and no default import brings a class of the name, as such an import goes first. Null when no module brings one,
     * when more do (which javac refuses as ambiguous), or when an import or module is one the export cannot see into,
     * see [JavaModules.brings].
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
     * Returns the classes [located] extends or implements, as far as the sources declare them.
     *
     * A cycle of supertypes, which no compiler allows, ends where it returns. The result is cached.
     */
    fun supertypes(located: Located): List<Located> {
        supertypes[located]?.let { return it }
        supertypes[located] = emptyList()
        val found = located.declaration.supertypes.mapNotNull { find(it.name.split('.'), located.outside) }
        supertypes[located] = found
        return found
    }

    /**
     * Returns [located] and the classes it inherits from, each once, nearest first.
     *
     * With [java] that is all its supertypes; otherwise only its superclasses, the ones that Kotlin searches.
     */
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
     * Whether `import [path].*;` brings a class [name]; null when the export cannot tell.
     *
     * A package of the sources is answered from the sources, any other [path] by [JavaModules.brings].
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
     * Returns the classes of the sources named [name] that the imports with `*` of the file of [scope] bring.
     *
     * Those are the top-level classes of an imported package, and the classes nested in an imported class.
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

    /** Returns the top-level type aliases of [file] that another file can see, by their qualified names. */
    private fun topLevelAliases(file: SourceFile): List<Pair<String, SourceFile>> =
        file.aliases.filterNot { it.private }.map { topLevel(file, it.name) to file }

    /** Returns the type aliases that the bodies of classes declare, by their qualified names. */
    private fun memberAliases(): List<Pair<String, SourceFile>> =
        all.flatMap { located -> located.declaration.aliases.map { "${located.qualified}.${it.name}" to located.file } }

    /** Returns the qualified name of [name], declared at the top level of [file]. */
    private fun topLevel(
        file: SourceFile,
        name: String,
    ): String = if (file.packageName.isEmpty()) name else "${file.packageName}.$name"

    /**
     * Returns the class [name] that [outer] has as a member.
     *
     * In Java that includes one it inherits: `Sub.Nested` for a class nested in a supertype of `Sub`, as javac finds
     * it. Kotlin finds only the classes nested in [outer] itself.
     */
    private fun member(
        outer: Located,
        name: String,
        scope: Scope,
    ): Located? =
        if (scope.isJava) {
            lineage(outer, java = true).firstNotNullOfOrNull { nested(it, name) }
        } else {
            nested(outer, name)
        }

    private fun nested(
        outer: Located,
        name: String,
    ): Located? =
        outer.declaration.classes
            .firstOrNull { it.name == name }
            ?.let(::of)

    /**
     * One simple name, [text], as it is written in [scope].
     *
     * It is looked up as the compiler does: in the classes around it, then in the imports, the package and the imports
     * with `*`.
     */
    private inner class Name(
        private val text: String,
        private val scope: Scope,
    ) {
        private val imports = scope.file.imports

        /** Returns what the name stands for; null when the sources declare nothing it finds, or two things at once. */
        fun find(): Found? {
            inClasses()?.let { return it }

            val named = imports.filter { !it.all && it.name == text }
            // An import of the name hides the classes of the package and of `*`, also when it is of a class outside the
            // sources; a static import may bring a field of that name instead.
            if (named.any { !it.static }) {
                return named.mapNotNull(::declared).distinct().singleOrNull()
            }

            val levels =
                sequenceOf(
                    { named.mapNotNull(::declared) },
                    { inPackage() },
                    // A class imported by default goes before one imported with `*`, or makes it ambiguous.
                    { if (scope.dialect.isDefault(text)) emptyList() else onDemand() },
                )

            val found = levels.map { it().distinct() }.firstOrNull { it.isNotEmpty() }
            return found?.singleOrNull()
        }

        /** Returns the class or the type alias that [import], a single-name import, brings. */
        private fun declared(import: Import): Found? =
            qualified(import.path)?.let(Found::Class) ?: alias(import.path, scope)

        /**
         * Returns what the name is in the classes it is written in, the innermost first, without looking at imports.
         *
         * A Kotlin class that is not `inner` hides the type parameters of the classes around it. A static Java class
         * does so too, but javac still finds the type parameter, and then refuses it, so in Java they stay visible.
         */
        private fun inClasses(): Found? {
            var parameters = true
            scope.classes.asReversed().forEach { declaration ->
                inBody(of(declaration), parameters)?.let { return it }
                val keeps = scope.isJava || "inner" in declaration.modifiers
                parameters = parameters && keeps
            }

            return null
        }

        /**
         * Returns what the name is in the body of [located], without looking at imports.
         *
         * In Kotlin: a type parameter of the class, when [parameters] says they are visible, then a class or alias
         * nested in it or in a class it inherits from, or else one nested in its companion (not in the companion of a
         * class it inherits from). In Java: a class nested in it, then a type parameter, then a class nested in one it
         * inherits from.
         */
        private fun inBody(
            located: Located,
            parameters: Boolean,
        ): Found? {
            val known = parameters && text in located.declaration.typeParameters
            val parameter = { Found.TypeParameter(text).takeIf { known } }
            val own = { memberOf(located) }
            val inherited = { lineage(located, located.isJava).drop(1).firstNotNullOfOrNull(::memberOf) }
            val companion = { located.companion?.let { memberOf(of(it)) } }
            val kotlin = listOf(parameter, own, inherited, companion)
            val levels = if (located.isJava) listOf(own, parameter, inherited) else kotlin
            return levels.firstNotNullOfOrNull { it() }
        }

        /** Returns the class or the type alias of the name that the body of [outer] declares. */
        private fun memberOf(outer: Located): Found? =
            nested(outer, text)?.let(Found::Class) ?: alias("${outer.qualified}.$text", scope)

        /**
         * Returns what the package of the file declares by the name: its classes, and a type alias, including a
         * `private` one of the file itself.
         */
        private fun inPackage(): List<Found> {
            val file = scope.file
            val classes = inPackage(file.packageName).filter { it.declaration.name == text }
            val qualified = topLevel(file, text)
            val own = Found.Alias(qualified).takeIf { file.aliases.any { it.name == text } }
            return classes.map(Found::Class) + listOfNotNull(own ?: alias(qualified, scope))
        }

        /** Returns what the imports with `*` bring by the name: classes, see [starred], and type aliases. */
        private fun onDemand(): List<Found> {
            val paths = imports.filter { it.all }.map { it.path }
            return starred(text, scope).map(Found::Class) + paths.mapNotNull { alias("$it.$text", scope) }
        }
    }

    private fun located(
        file: SourceFile,
        enclosing: List<ClassDecl>,
        declaration: ClassDecl,
    ): List<Located> =
        listOf(Located(file, enclosing, declaration)) +
            declaration.classes.flatMap { located(file, enclosing + declaration, it) }
}
