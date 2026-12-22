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
import dev.buijs.rialto.export.jvmsource.Argument
import dev.buijs.rialto.export.jvmsource.Expr

/**
 * An annotation of `dev.buijs.rialto.annotations` as written in a source.
 *
 * [name] is its simple name in that package. The source may use another name, such as an import alias.
 */
internal class RialtoAnnotation(
    val name: String,
    private val annotation: Annotation,
) {
    /**
     * Returns the argument [name], or null when it is not given.
     *
     * An argument that is passed by name goes first. Otherwise the result is the unnamed argument at the position of
     * [name] in the [signature].
     */
    fun argument(name: String): Expr? =
        named(name) ?: annotation.arguments
            .getOrNull(signature.position(name))
            ?.takeIf { it.name == null }
            ?.value

    /** Returns the argument [name] when it is passed by name, or null otherwise. */
    fun named(name: String): Expr? = annotation.arguments.firstOrNull { it.name == name }?.value

    /** The arguments passed without a name, in their order. */
    val positional: List<Argument>
        get() = annotation.arguments.filter { it.name == null }

    /** The parameters of this annotation, as `rialto-annotations` declares them. */
    val signature: AnnotationSignature
        get() = AnnotationSignature.ALL.getValue(name)

    /** Returns the mistakes in the arguments that Kotlin or Java would refuse, one message each. */
    fun mistakes(): List<String> = signature.mistakes(annotation.arguments)
}

/**
 * Returns these annotations by their name, keeping the first of each name.
 *
 * The later ones are dropped, because a repeated annotation is reported elsewhere.
 */
internal fun List<RialtoAnnotation>.byName(): Map<String, RialtoAnnotation> =
    distinctBy { it.name }.associateBy { it.name }
