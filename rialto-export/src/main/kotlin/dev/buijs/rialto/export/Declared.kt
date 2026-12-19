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

import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.export.jvmsource.ClassDecl
import dev.buijs.rialto.export.jvmsource.ClassKind
import dev.buijs.rialto.export.jvmsource.DocComment
import dev.buijs.rialto.export.jvmsource.Parameter
import dev.buijs.rialto.export.jvmsource.SourceFile

/**
 * A class, interface, object or record of the sources, with the annotations of Rialto on it and on its properties.
 *
 * Its properties are the parameters of its primary constructor, or the components of a record.
 */
internal class Declared(
    val located: Located,
    resolver: RialtoAnnotations,
) {
    val file: SourceFile = located.file
    val declaration: ClassDecl = located.declaration

    /** The scope of an annotation on the class: outside its body. */
    val outside: Scope = located.outside

    /** The scope of an annotation on a parameter: the body of the class, which sees its constants. */
    val inside: Scope = located.inside

    val name: String
        get() = declaration.name

    private val onClass = resolver.of(outside, declaration.annotations)
    private val onParameters = declaration.constructor.orEmpty().map { it to resolver.of(inside, it.annotations) }

    val annotations: Map<String, RialtoAnnotation> = onClass.byName()

    /** The dialect of its language, used for its types and for the findings about it. */
    val dialect: Dialect = Dialect.of(file.language)

    /** The parameters of the primary constructor or the components of a record, each with its annotations of Rialto. */
    val parameters: List<Pair<Parameter, Map<String, RialtoAnnotation>>> =
        onParameters.map { (parameter, annotations) -> parameter to annotations.byName() }

    /**
     * Every annotation of Rialto as written, repeats included.
     *
     * Those on the class come first, under null, then those on each parameter, under its name.
     */
    val written: List<Pair<String?, List<RialtoAnnotation>>>
        get() = listOf(null to onClass) + onParameters.map { (parameter, annotations) -> parameter.name to annotations }

    val location: Location
        get() = Location(file.path, declaration.line)

    /**
     * Returns where the parameter named [parameter] is declared, at the line of its name.
     *
     * For null, or a name it has no parameter of, that is where the class itself is declared.
     */
    fun location(parameter: String?): Location {
        val declared = declaration.constructor.orEmpty().firstOrNull { it.name == parameter }
        return Location(file.path, declared?.line ?: declaration.line)
    }

    val doc: DocComment? by lazy { declaration.doc?.let { DocComment.parse(it, javadoc = located.isJava) } }

    val description: String?
        get() = doc?.description?.takeIf { it.isNotEmpty() }

    /**
     * Whether it has no properties to export: no primary constructor, or in Java no record.
     *
     * An `object` has no constructor either, but counts as a class without properties.
     */
    val lacksConstructor: Boolean
        get() = declaration.constructor == null && declaration.kind != ClassKind.OBJECT

    fun annotation(name: String): RialtoAnnotation? = annotations[name]
}
