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

import dev.buijs.rialto.export.jvmsource.Annotation

/**
 * Tells the annotations of `dev.buijs.rialto.annotations` apart from those of other libraries, as Kotlin and Java do.
 *
 * A name resolves by what is in scope where it is written. A class of the sources with that name goes first when
 * [Classes] finds it nested, imported by its name or in the same package. An annotation written qualified, or imported
 * by name or (in Kotlin) by alias, is the one it names. A class of the sources that another import with `*` brings
 * beside the wildcard import of Rialto makes the name ambiguous. In Java, `import module dev.buijs.rialto.annotations;`
 * brings the annotations after every import with `*`, and another module that brings a class of the name makes it
 * ambiguous (JEP 511).
 */
internal class RialtoAnnotations(
    private val classes: Classes,
) {
    /** Returns the annotations of Rialto among [annotations] written in [scope], in their order, repeats included. */
    fun of(
        scope: Scope,
        annotations: List<Annotation>,
    ): List<RialtoAnnotation> =
        annotations.mapNotNull { annotation ->
            resolve(scope, annotation.name).rialto?.let { RialtoAnnotation(it, annotation) }
        }

    /**
     * Returns the annotations among [annotations] written in [scope] that may be Rialto's but cannot be told apart.
     *
     * These are the names that a wildcard or module import of Rialto brings, but that another import makes ambiguous,
     * or may make ambiguous where the export cannot look into it. Each comes as its written name with the reason, for a
     * `RIALTO-E003`. A name that another import certainly takes, such as `@Pattern` beside `import java.util.regex.*`,
     * is not here: it is simply not Rialto's.
     */
    fun hidden(
        scope: Scope,
        annotations: List<Annotation>,
    ): List<Pair<String, String>> =
        annotations.mapNotNull { annotation ->
            val resolved = resolve(scope, annotation.name)
            resolved.hidden?.let { annotation.name to it }
        }

    /** Resolves [written] in [scope] to an annotation of Rialto, to the reason it cannot be told, or to neither. */
    private fun resolve(
        scope: Scope,
        written: String,
    ): Resolved {
        if ('.' in written) {
            return Resolved(rialto(written))
        }

        val file = scope.file
        val found = classes.named(listOf(written), scope)
        val starred = classes.starred(written, scope)
        val imported = file.imports.firstOrNull { !it.all && it.name == written }
        val name = rialto("$PACKAGE.$written")
        return when {
            found != null && (found as? Found.Class)?.located !in starred -> NONE
            imported != null -> Resolved(rialto(imported.path))
            file.packageName == PACKAGE -> Resolved(name)
            name == null -> NONE
            file.imports.none { it.all && it.path == PACKAGE } -> module(scope, name)
            starred.isNotEmpty() -> Resolved(hidden = "ambiguous with ${starred.first().qualified}, $STARRED")
            else -> Resolved(name)
        }
    }

    /**
     * Resolves the annotation [name] in [scope] through `import module dev.buijs.rialto.annotations;`, which only Java
     * has.
     *
     * Without that module import it is no annotation of Rialto. An import with `*`, static or not, that brings a class
     * of the name goes first, and another module that brings one makes it ambiguous. The export cannot tell what an
     * import of a class, or of a package or module outside the sources and the JDK, brings: such an import makes the
     * name one it cannot tell.
     */
    private fun module(
        scope: Scope,
        name: String,
    ): Resolved {
        val file = scope.file
        if (JavaModules.RIALTO !in file.modules) {
            return NONE
        }

        val brought =
            file.imports
                .filter { it.all }
                .map { it.path to classes.brings(it.path, name) }

        // A class of the sources that such an import brings, also one nested in a class, goes first as well.
        val first = brought.any { (_, brings) -> brings == true } || classes.starred(name, scope).isNotEmpty()
        val unknown = brought.firstOrNull { (_, brings) -> brings == null }?.first
        val conflict = file.modules.filter { it != JavaModules.RIALTO }.firstNotNullOfOrNull { conflict(it, name) }
        return when {
            first -> {
                NONE
            }
            unknown != null -> {
                Resolved(
                    hidden =
                        "perhaps a class of $unknown.*, which goes before an import module " +
                            "and which the export cannot tell",
                )
            }
            conflict != null -> {
                Resolved(hidden = conflict)
            }
            else -> {
                Resolved(name)
            }
        }
    }

    /**
     * Returns why `import module [module];` makes the annotation [name] ambiguous, or null when it brings no class of
     * that name.
     */
    private fun conflict(
        module: String,
        name: String,
    ): String? {
        val classes =
            JavaModules.classes(module, name)
                ?: return "perhaps a class of the module $module as well, which the export cannot tell"
        return classes.firstOrNull()?.let { "ambiguous with $it, which import module $module brings as well" }
    }

    /**
     * The outcome of resolving an annotation.
     *
     * @property rialto the simple name of the annotation of Rialto it is, if any
     * @property hidden why it may be Rialto's but cannot be told, if so
     */
    private class Resolved(
        val rialto: String? = null,
        val hidden: String? = null,
    )

    /**
     * Returns the simple name of [qualified] when it names an annotation of Rialto, or null otherwise.
     *
     * Only the annotations of [Signature.ALL] count, so `@Deprecated` or `@JvmInline` under a wildcard import of the
     * package stay those of Kotlin.
     */
    private fun rialto(qualified: String): String? = Signature.ALL.keys.firstOrNull { qualified == "$PACKAGE.$it" }

    private companion object {
        const val PACKAGE = "dev.buijs.rialto.annotations"
        const val STARRED = "as both are imported with *"

        /** No annotation of Rialto, and nothing to report. */
        val NONE = Resolved()
    }
}
