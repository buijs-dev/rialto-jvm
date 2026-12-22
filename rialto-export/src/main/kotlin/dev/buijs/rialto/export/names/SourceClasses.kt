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

package dev.buijs.rialto.export.names

import dev.buijs.rialto.export.Dialect
import dev.buijs.rialto.export.jvmsource.ClassDecl
import dev.buijs.rialto.export.jvmsource.ClassKind
import dev.buijs.rialto.export.jvmsource.Import
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.jvmsource.SourceLanguage
import java.util.IdentityHashMap

/**
 * The place where a name is written.
 *
 * The name is in [file], inside the bodies of [classes], of which the outermost comes first.
 *
 * An annotation on a parameter or a component is in the body of its class. An annotation on the class itself is outside
 * that body. In both languages it therefore cannot see the constants and nested classes of that class.
 */
internal class SourceScope(
    val file: SourceFile,
    val classes: List<ClassDecl>,
) {
    val isJava: Boolean
        get() = file.language == SourceLanguage.JAVA

    val dialect: Dialect
        get() = Dialect.of(file.language)
}

/**
 * A class of the sources, with the place where it is declared.
 *
 * The class is in [file], nested in the classes of [enclosing], of which the outermost comes first.
 */
internal class SourceClass(
    val file: SourceFile,
    val enclosing: List<ClassDecl>,
    val declaration: ClassDecl,
) {
    /** The name of the class with its package and the classes around it, such as `q.Outer.Inner`. */
    val qualified: String =
        (listOfNotNull(file.packageName.ifEmpty { null }) + enclosing.map { it.name } + declaration.name)
            .joinToString(".")

    /** The scope in which the class is declared. Its supertypes and its own annotations are named in this scope too. */
    val outside: SourceScope
        get() = SourceScope(file, enclosing)

    /** The scope of the body of the class. */
    val inside: SourceScope
        get() = SourceScope(file, enclosing + declaration)

    val isJava: Boolean
        get() = file.language == SourceLanguage.JAVA

    /**
     * Whether the declaration is a class, as opposed to an interface, object or record.
     *
     * In Kotlin only a class passes the constants of its companion on to a class that extends it.
     */
    val isClass: Boolean
        get() = declaration.kind == ClassKind.CLASS

    /** The companion object of the class, or null when it has none. Java has no companion objects. */
    val companion: ClassDecl?
        get() = declaration.classes.firstOrNull { "companion" in it.modifiers }
}

/** What a name stands for where it is written, as far as the sources declare it. */
internal sealed interface SourceName {
    /** A class of the sources. */
    data class Class(
        val located: SourceClass,
    ) : SourceName

    /**
     * A Kotlin type alias, with its [qualified] name.
     *
     * The export does not read the type that the alias stands for.
     */
    data class Alias(
        val qualified: String,
    ) : SourceName

    /** A type parameter of the class the name is written in, or of a class around it. */
    data class TypeParameter(
        val name: String,
    ) : SourceName
}

/**
 * All classes of the sources, with functions that find a class by name as the compiler does.
 *
 * **Order.** The compiler of the language of a [SourceScope] looks for a name in this order:
 *
 * 1. In the classes around the name, innermost first. This includes the classes that they inherit and, in Kotlin, the
 *    classes nested in their companions.
 * 2. In the imports by name.
 * 3. In the same package.
 * 4. In the imports with `*`, unless the language itself imports a class with this name by default.
 *
 * **Ambiguous names.** The name is ambiguous when step 2, 3 or 4 finds two declarations, and then nothing is found. In
 * step 1 the nearest declaration goes first.
 *
 * **Classes outside the sources.** Such a class is known by the qualified name that the imports give it, see [outside].
 *
 * **Type parameters.** A type parameter hides a class with the same name, see [named]. In Kotlin it goes before the
 * classes that the body declares or inherits. In Java it goes after the classes that the body declares, but before
 * those that it inherits.
 *
 * **Type parameters of outer classes.** A Kotlin class that is not `inner` does not know the type parameters of the
 * classes around it.
 *
 * **Type aliases.** A Kotlin type alias is found in the same places as a class, and hides a class in the same way. A
 * `private` alias of a package is only found in its own file.
 *
 * The rules were verified with kotlinc 2.4.21 and javac 25.
 */
internal class SourceClasses(
    files: List<SourceFile>,
) {
    /** Every class, each before the classes in its body. */
    val all: List<SourceClass> = files.flatMap { file -> file.classes.flatMap { located(file, emptyList(), it) } }

    private val byDeclaration =
        IdentityHashMap<ClassDecl, SourceClass>().apply {
            all.forEach {
                put(
                    it.declaration,
                    it,
                )
            }
        }

    private val byQualified = all.groupBy { it.qualified }
    private val topLevel = all.filter { it.enclosing.isEmpty() }.groupBy { it.file.packageName }
    private val packages = files.map { it.packageName }.toSet()

    /** The type aliases that a name in another file may reach, by qualified name, each with its file. */
    private val aliases: Map<String, SourceFile> = files.flatMap(::topLevelAliases).toMap() + memberAliases()

    /** The qualified names of the [aliases] in a named package. A fully qualified name reaches only these. */
    private val packaged = aliases.filterValues { it.packageName.isNotEmpty() }.keys
    private val supertypes = IdentityHashMap<SourceClass, List<SourceClass>>()

    fun of(declaration: ClassDecl): SourceClass = byDeclaration.getValue(declaration)

    /**
     * Returns the class with the qualified name [name], such as `q.Outer.Inner`.
     *
     * Null when the sources do not declare it, or declare it more than once.
     */
    fun qualified(name: String): SourceClass? = byQualified[name]?.singleOrNull()

    /** Returns the top-level classes of the package [name]. */
    fun inPackage(name: String): List<SourceClass> = topLevel[name].orEmpty()

    /**
     * Returns the class that [path] names in [scope], such as `Limits`, `Outer.Inner` or `q.Limits`.
     *
     * Null when there is no such class. Also null when the name stands for a type alias or a type parameter there, see
     * [named].
     */
    fun find(
        path: List<String>,
        scope: SourceScope,
    ): SourceClass? = (named(path, scope) as? SourceName.Class)?.located

    /**
     * Returns what [path] names in [scope], as far as the sources declare it.
     *
     * The result is the class, type alias or type parameter that the compiler finds there. Null when the sources
     * declare nothing with this name, or when the name is ambiguous.
     */
    fun named(
        path: List<String>,
        scope: SourceScope,
    ): SourceName? {
        val first = Name(path.first(), scope).find() ?: return qualified(path, scope)
        var located = (first as? SourceName.Class)?.located ?: return first
        path.drop(1).forEach { name ->
            located = member(located, name, scope) ?: return alias("${located.qualified}.$name", scope)
        }

        return SourceName.Class(located)
    }

    /**
     * Returns what [path] names as a fully qualified name, such as `q.Limits` or `q.Outer.Inner`.
     *
     * This is the fallback when the first part of [path] finds nothing of the sources in [scope].
     *
     * **Unnamed package.** A class or type alias in the unnamed package has no qualified name, so it is not found here.
     * Only its own package and imports can reach it. Otherwise a name that is hidden or unknown in [scope] would find
     * it from anywhere.
     *
     * **Difference with Kotlin.** Kotlin does reach `Outer.Inner` of the unnamed package from another package, unless a
     * default import brings an `Outer`. The export cannot tell whether one does, so it never finds `Outer.Inner` this
     * way.
     *
     * **Aliases.** A type alias is found when no class has the name. Java knows no type aliases, see [alias].
     */
    private fun qualified(
        path: List<String>,
        scope: SourceScope,
    ): SourceName? {
        val name = path.joinToString(".")
        val located = qualified(name)?.takeUnless { it.file.packageName.isEmpty() }
        return located?.let(SourceName::Class) ?: alias(name, scope).takeIf { name in packaged }
    }

    /**
     * Returns the type alias with the qualified name [name], or null when there is none.
     *
     * Always null when [scope] is Java, because Java knows no type aliases.
     */
    private fun alias(
        name: String,
        scope: SourceScope,
    ): SourceName.Alias? = SourceName.Alias(name).takeIf { name in aliases && !scope.isJava }

    /**
     * Returns the qualified name of the class outside the sources that [path] names in [scope].
     *
     * The imports of the file give the name, in this order:
     *
     * 1. An import by name.
     * 2. An import with `*` or a default import, when its package has a class of [known] with this name. The default
     *    imports go first for a name of [Dialect.isDefault].
     * 3. In Java, a module import, see [module].
     *
     * A name that no import gives is returned as written. Steps 1 and 2 ignore static imports. A class of the sources
     * goes before all of these, see [find].
     */
    fun outside(
        path: List<String>,
        scope: SourceScope,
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
     * Returns the qualified name of the class that the module imports of [scope] bring for [path].
     *
     * Only Java has module imports (JEP 511). An import with `*`, static or not, goes before them, and so does a
     * default import.
     *
     * Null in these cases:
     *
     * - No imported module brings a public class with this name.
     * - The modules bring several classes with this name, which javac refuses as ambiguous.
     * - An import with `*` or a default import brings a class with this name.
     * - The export cannot see which classes one of the imports brings, see [JavaModules.brings].
     */
    private fun module(
        path: List<String>,
        scope: SourceScope,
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
     * Returns the classes that [located] extends or implements, as far as the sources declare them.
     *
     * The result is cached. No compiler allows a cycle of supertypes, but a cycle does not make this function run
     * forever.
     */
    fun supertypes(located: SourceClass): List<SourceClass> {
        supertypes[located]?.let { return it }
        supertypes[located] = emptyList()
        val found = located.declaration.supertypes.mapNotNull { find(it.name.split('.'), located.outside) }
        supertypes[located] = found
        return found
    }

    /**
     * Returns [located] and the classes it inherits from, each once, nearest first.
     *
     * With [java] these are all its supertypes. Without it these are only its superclasses, because Kotlin does not
     * search interfaces.
     */
    fun lineage(
        located: SourceClass,
        java: Boolean,
    ): List<SourceClass> {
        val lineage = linkedSetOf<SourceClass>()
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
     * Checks whether `import [path].*;` brings a class named [name], or returns null when the export cannot tell.
     *
     * The sources give the answer for a package that they declare. [JavaModules.brings] gives it for any other [path].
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
     * These are the top-level classes of an imported package, and the classes nested in an imported class.
     */
    fun starred(
        name: String,
        scope: SourceScope,
    ): List<SourceClass> =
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
     * Java also finds a class that [outer] inherits. For example: `Sub.Nested` can stand for a class nested in a
     * supertype of `Sub`. Kotlin only finds the classes nested in [outer] itself.
     */
    private fun member(
        outer: SourceClass,
        name: String,
        scope: SourceScope,
    ): SourceClass? =
        if (scope.isJava) {
            lineage(outer, java = true).firstNotNullOfOrNull { nested(it, name) }
        } else {
            nested(outer, name)
        }

    private fun nested(
        outer: SourceClass,
        name: String,
    ): SourceClass? =
        outer.declaration.classes
            .firstOrNull { it.name == name }
            ?.let(::of)

    /**
     * One simple name, [text], as it is written in [scope].
     *
     * The name is looked up in the order that [SourceClasses] describes.
     */
    private inner class Name(
        private val text: String,
        private val scope: SourceScope,
    ) {
        private val imports = scope.file.imports

        /**
         * Returns what the name stands for.
         *
         * Null when the sources declare nothing with this name, or when the name is ambiguous.
         */
        fun find(): SourceName? {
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
        private fun declared(import: Import): SourceName? =
            qualified(import.path)?.let(SourceName::Class) ?: alias(import.path, scope)

        /**
         * Returns what the name stands for in the classes around it, innermost first, without looking at imports.
         *
         * A Kotlin class that is not `inner` hides the type parameters of the classes around it. In Java they stay
         * visible, even inside a static class. There javac also finds the type parameter, and then refuses it.
         */
        private fun inClasses(): SourceName? {
            var parameters = true
            scope.classes.asReversed().forEach { declaration ->
                inBody(of(declaration), parameters)?.let { return it }
                val keeps = scope.isJava || "inner" in declaration.modifiers
                parameters = parameters && keeps
            }

            return null
        }

        /**
         * Returns what the name stands for in the body of [located], without looking at imports.
         *
         * [parameters] tells whether the type parameters of [located] are visible to the name.
         *
         * Kotlin looks in this order:
         *
         * 1. The type parameters of the class.
         * 2. The classes and aliases nested in the class.
         * 3. The classes and aliases nested in its superclasses.
         * 4. The classes and aliases nested in its companion. The companions of its superclasses do not count.
         *
         * Java looks in this order:
         *
         * 1. The classes nested in the class.
         * 2. The type parameters of the class.
         * 3. The classes nested in its supertypes.
         */
        private fun inBody(
            located: SourceClass,
            parameters: Boolean,
        ): SourceName? {
            val known = parameters && text in located.declaration.typeParameters
            val parameter = { SourceName.TypeParameter(text).takeIf { known } }
            val own = { memberOf(located) }
            val inherited = { lineage(located, located.isJava).drop(1).firstNotNullOfOrNull(::memberOf) }
            val companion = { located.companion?.let { memberOf(of(it)) } }
            val kotlin = listOf(parameter, own, inherited, companion)
            val levels = if (located.isJava) listOf(own, parameter, inherited) else kotlin
            return levels.firstNotNullOfOrNull { it() }
        }

        /** Returns the class or the type alias of the name that the body of [outer] declares. */
        private fun memberOf(outer: SourceClass): SourceName? =
            nested(outer, text)?.let(SourceName::Class) ?: alias("${outer.qualified}.$text", scope)

        /**
         * Returns the classes and the type alias with this name that the package of the file declares.
         *
         * A `private` type alias only counts when the file itself declares it.
         */
        private fun inPackage(): List<SourceName> {
            val file = scope.file
            val classes = inPackage(file.packageName).filter { it.declaration.name == text }
            val qualified = topLevel(file, text)
            val own = SourceName.Alias(qualified).takeIf { file.aliases.any { it.name == text } }
            return classes.map(SourceName::Class) + listOfNotNull(own ?: alias(qualified, scope))
        }

        /** Returns the classes and type aliases with this name that the imports with `*` bring, see [starred]. */
        private fun onDemand(): List<SourceName> {
            val paths = imports.filter { it.all }.map { it.path }
            return starred(text, scope).map(SourceName::Class) + paths.mapNotNull { alias("$it.$text", scope) }
        }
    }

    private fun located(
        file: SourceFile,
        enclosing: List<ClassDecl>,
        declaration: ClassDecl,
    ): List<SourceClass> =
        listOf(SourceClass(file, enclosing, declaration)) +
            declaration.classes.flatMap { located(file, enclosing + declaration, it) }
}
