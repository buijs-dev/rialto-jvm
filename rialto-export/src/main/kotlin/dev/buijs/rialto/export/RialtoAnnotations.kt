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
import dev.buijs.rialto.export.jvmsource.Argument
import dev.buijs.rialto.export.jvmsource.Expr

/** An annotation of `dev.buijs.rialto.annotations`, by its [name] there, whatever name the source gives it. */
internal class RialtoAnnotation(
    val name: String,
    private val annotation: Annotation,
) {
    /** The argument [name], passed by name or else at its position in the [signature]. */
    fun argument(name: String): Expr? =
        named(name) ?: annotation.arguments
            .getOrNull(signature.position(name))
            ?.takeIf { it.name == null }
            ?.value

    /** The argument [name], when passed by name. */
    fun named(name: String): Expr? = annotation.arguments.firstOrNull { it.name == name }?.value

    /** The arguments passed by position, in order. */
    val positional: List<Argument>
        get() = annotation.arguments.filter { it.name == null }

    /** Its parameters, as `rialto-annotations` declares them. */
    val signature: Signature
        get() = Signature.ALL.getValue(name)

    /** What Kotlin or Java would refuse in its arguments, against its [signature]. */
    fun mistakes(): List<String> = signature.mistakes(annotation.arguments)
}

/** [this] by name: the first of each, as a repeated annotation is a finding of its own. */
internal fun List<RialtoAnnotation>.byName(): Map<String, RialtoAnnotation> =
    distinctBy { it.name }.associateBy { it.name }

/**
 * Tells the annotations of `dev.buijs.rialto.annotations` apart from those of other tools, by the names in scope where
 * they are written, as Kotlin and Java resolve them: a class of the sources of that name goes first when [Classes]
 * finds it nested, imported by its name or in the same package; an annotation written qualified, or imported by name
 * or (in Kotlin) alias, is the one it names; a class of the sources that another import with `*` brings beside that
 * of Rialto makes the name ambiguous. In Java, `import module dev.buijs.rialto.annotations;` brings them after every
 * import with `*`, `java.lang` included, and another module that brings a class of the name makes it ambiguous
 * (JEP 511).
 */
internal class RialtoAnnotations(
    private val classes: Classes,
) {
    /** The annotations of Rialto among [annotations] written in [scope], in order, a repeated one each time. */
    fun of(
        scope: Scope,
        annotations: List<Annotation>,
    ): List<RialtoAnnotation> =
        annotations.mapNotNull { annotation ->
            resolve(scope, annotation.name).rialto?.let { RialtoAnnotation(it, annotation) }
        }

    /**
     * The annotations among [annotations] written in [scope] that an import of all of Rialto would bring, but that the
     * language finds elsewhere first or as well, such as `@Enum`: their names, each with where it is found.
     */
    fun hidden(
        scope: Scope,
        annotations: List<Annotation>,
    ): List<Pair<String, String>> =
        annotations.mapNotNull { annotation ->
            val resolved = resolve(scope, annotation.name)
            resolved.hidden?.let { annotation.name to it }
        }

    /** What [written] stands for in [scope]: an annotation of Rialto by its name there, or one it hides, or neither. */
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
        val name = known(written)
        return when {
            found != null && (found as? Found.Class)?.located !in starred -> NONE
            imported != null -> Resolved(rialto(imported.path))
            file.packageName == PACKAGE -> Resolved(name)
            name == null -> NONE
            file.imports.none { it.all && it.path == PACKAGE } -> module(scope, name)
            scope.dialect.isDefault(name) -> Resolved(hidden = scope.dialect.defaultFirst(name))
            starred.isNotEmpty() -> Resolved(hidden = "ambiguous with ${starred.first().qualified}, $STARRED")
            else -> Resolved(name)
        }
    }

    /**
     * What `import module dev.buijs.rialto.annotations;` makes of the annotation [name] in [scope], of a Java file: an
     * import with `*`, static or not, that brings a class of the name goes first, `java.lang` included, and another
     * module that brings one makes it ambiguous. The export cannot tell what an import of a class, or of a package or
     * module outside the sources and the JDK, brings.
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
            Dialect.JAVA.isDefault(name) -> {
                Resolved(hidden = "java.lang.$name, which goes before an import module")
            }
            conflict != null -> {
                Resolved(hidden = conflict)
            }
            else -> {
                Resolved(name)
            }
        }
    }

    /** Why the class [name] that `import module [module];` may bring makes the annotation of Rialto ambiguous. */
    private fun conflict(
        module: String,
        name: String,
    ): String? {
        val classes =
            JavaModules.classes(module, name)
                ?: return "perhaps a class of the module $module as well, which the export cannot tell"
        return classes.firstOrNull()?.let { "ambiguous with $it, which import module $module brings as well" }
    }

    /** An annotation of Rialto by its name, or the reason an annotation of its name is not Rialto's. */
    private class Resolved(
        val rialto: String? = null,
        val hidden: String? = null,
    )

    /** The name of [qualified] in `dev.buijs.rialto.annotations`, when it is an annotation of that package. */
    private fun rialto(qualified: String): String? =
        known(qualified.removePrefix("$PACKAGE.")).takeIf { qualified.startsWith("$PACKAGE.") }

    /**
     * [name] when it is an annotation of Rialto: a wildcard import also brings in `@Deprecated` or `@JvmInline`,
     * which Kotlin finds elsewhere.
     */
    private fun known(name: String): String? = name.takeIf { it in Signature.ALL }

    private companion object {
        const val PACKAGE = "dev.buijs.rialto.annotations"
        const val STARRED = "as both are imported with *"

        /** No annotation of Rialto. */
        val NONE = Resolved()
    }
}
