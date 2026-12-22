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

package dev.buijs.rialto.export.annotations

import dev.buijs.rialto.export.jvmsource.Annotation
import dev.buijs.rialto.export.names.JavaModules
import dev.buijs.rialto.export.names.SourceClasses
import dev.buijs.rialto.export.names.SourceName
import dev.buijs.rialto.export.names.SourceScope

/**
 * Tells which annotations in the sources are annotations of `dev.buijs.rialto.annotations`.
 *
 * The name of an annotation can also stand for one of another library or of the sources. Kotlin and Java decide by what
 * is in scope where the name is written. This class follows the same rules.
 *
 * **Declarations of the sources.** A class or type alias of the sources can have the same name. It goes first when it
 * is nested, imported by name or in the same package.
 *
 * **Qualified and imported names.** A qualified name stands for the annotation it spells out. A name that is imported
 * by name, or in Kotlin by alias, stands for the annotation that is imported.
 *
 * **Wildcard imports.** The name is ambiguous when one import with `*` brings Rialto's annotation and another one
 * brings a class of the sources.
 *
 * **Module imports.** In Java, `import module dev.buijs.rialto.annotations;` also brings the annotations, but every
 * import with `*` goes before it. The name is ambiguous when another module import brings a class of the same name (JEP
 * 511).
 */
internal class RialtoAnnotations(
    private val classes: SourceClasses,
) {
    /**
     * Returns the annotations among [annotations], written in [scope], that are Rialto's.
     *
     * They keep their order, and repeated annotations stay in the list.
     */
    fun of(
        scope: SourceScope,
        annotations: List<Annotation>,
    ): List<RialtoAnnotation> =
        annotations.mapNotNull { annotation ->
            resolve(scope, annotation.name).rialto?.let { RialtoAnnotation(it, annotation) }
        }

    /**
     * Returns the annotations among [annotations], written in [scope], that may be Rialto's but cannot be told apart.
     *
     * Each pair holds the name as written and the reason, for a `RIALTO-E003`. There are two cases:
     *
     * - A wildcard or module import of Rialto brings the name, but another import makes the name ambiguous.
     * - A module import of Rialto brings the name, but the export cannot see whether another import brings it too.
     *
     * A name that certainly belongs to another import is left out. For example: `@Pattern` when the file has
     * `import java.util.regex.*` beside the module import of Rialto.
     */
    fun hidden(
        scope: SourceScope,
        annotations: List<Annotation>,
    ): List<Pair<String, String>> =
        annotations.mapNotNull { annotation ->
            val resolved = resolve(scope, annotation.name)
            resolved.hidden?.let { annotation.name to it }
        }

    /**
     * Resolves the annotation name [written] in [scope].
     *
     * The result holds the annotation of Rialto, or the reason why the export cannot tell. It holds neither when the
     * annotation is not Rialto's.
     */
    private fun resolve(
        scope: SourceScope,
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
            found != null && (found as? SourceName.Class)?.located !in starred -> NONE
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
     * The other imports of the file decide the result:
     *
     * - Without that module import, the annotation is not Rialto's.
     * - An import with `*`, static or not, that brings a class of the same name goes first. The annotation is then not
     *   Rialto's.
     * - Another module import that brings a class of the same name makes the name ambiguous.
     *
     * The export cannot see what an import with `*` of a class brings. The same goes for a package or module outside
     * the sources and the JDK. Such an import leaves open whether the annotation is Rialto's.
     */
    private fun module(
        scope: SourceScope,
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
     * Returns why `import module [module];` makes the annotation [name] ambiguous.
     *
     * Null when the module brings no class of that name. A module that the export cannot see into may bring one, so it
     * gives a reason too.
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
     * Both properties are null when the annotation is not Rialto's.
     *
     * @property rialto the simple name of the annotation of Rialto
     * @property hidden the reason why the export cannot tell whether the annotation is Rialto's
     */
    private class Resolved(
        val rialto: String? = null,
        val hidden: String? = null,
    )

    /**
     * Returns the simple name of [qualified] when it names an annotation of Rialto, or null otherwise.
     *
     * Only the annotations of [AnnotationSignature.ALL] count. Under a wildcard import of the package, `@Deprecated`
     * and `@JvmInline` are therefore still Kotlin's own.
     */
    private fun rialto(qualified: String): String? =
        AnnotationSignature.ALL.keys.firstOrNull {
            qualified ==
                "$PACKAGE.$it"
        }

    private companion object {
        const val PACKAGE = "dev.buijs.rialto.annotations"
        const val STARRED = "as both are imported with *"

        /** No annotation of Rialto, and nothing to report. */
        val NONE = Resolved()
    }
}
