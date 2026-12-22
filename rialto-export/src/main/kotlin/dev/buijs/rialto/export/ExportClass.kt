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
import dev.buijs.rialto.export.annotations.RialtoAnnotation
import dev.buijs.rialto.export.annotations.RialtoAnnotations
import dev.buijs.rialto.export.annotations.byName
import dev.buijs.rialto.export.jvmsource.ClassDecl
import dev.buijs.rialto.export.jvmsource.ClassKind
import dev.buijs.rialto.export.jvmsource.DocComment
import dev.buijs.rialto.export.jvmsource.Parameter
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.names.SourceClass
import dev.buijs.rialto.export.names.SourceScope

/**
 * A class, interface, object or record of the sources, with the Rialto annotations on it and on its properties.
 *
 * The properties are the parameters of the primary constructor, or the components of a record.
 */
internal class ExportClass(
    val located: SourceClass,
    resolver: RialtoAnnotations,
) {
    val file: SourceFile = located.file
    val declaration: ClassDecl = located.declaration

    /** The scope of an annotation on the class, which is outside the body of the class. */
    val outside: SourceScope = located.outside

    /**
     * The scope of an annotation on a parameter, which is the body of the class. The constants of the class are visible
     * there.
     */
    val inside: SourceScope = located.inside

    val name: String
        get() = declaration.name

    private val onClass = resolver.of(outside, declaration.annotations)
    private val onParameters = declaration.constructor.orEmpty().map { it to resolver.of(inside, it.annotations) }

    val annotations: Map<String, RialtoAnnotation> = onClass.byName()

    /** The dialect of the source language, used for the types of the class and for the findings about it. */
    val dialect: Dialect = Dialect.of(file.language)

    /** The parameters of the primary constructor or the components of a record, each with its Rialto annotations. */
    val parameters: List<Pair<Parameter, Map<String, RialtoAnnotation>>> =
        onParameters.map { (parameter, annotations) -> parameter to annotations.byName() }

    /**
     * Every annotation of Rialto as written, including repeated ones.
     *
     * The annotations on the class come first, under the key null. The annotations on each parameter follow, under the
     * name of the parameter.
     */
    val written: List<Pair<String?, List<RialtoAnnotation>>>
        get() = listOf(null to onClass) + onParameters.map { (parameter, annotations) -> parameter.name to annotations }

    val location: Location
        get() = Location(file.path, declaration.line)

    /**
     * Returns the location of the parameter named [parameter], at the line of its name.
     *
     * The result is the location of the class when [parameter] is null or is not the name of a parameter.
     */
    fun location(parameter: String?): Location {
        val declared = declaration.constructor.orEmpty().firstOrNull { it.name == parameter }
        return Location(file.path, declared?.line ?: declaration.line)
    }

    val doc: DocComment? by lazy { declaration.doc?.let { DocComment.parse(it, javadoc = located.isJava) } }

    val description: String?
        get() = doc?.description?.takeIf { it.isNotEmpty() }

    /**
     * Whether the class has no form that can hold properties, such as a class without a primary constructor.
     *
     * In Java only a record has such a form. An `object` has no constructor either, but it counts as a class with zero
     * properties, so this is false.
     */
    val lacksConstructor: Boolean
        get() = declaration.constructor == null && declaration.kind != ClassKind.OBJECT

    fun annotation(name: String): RialtoAnnotation? = annotations[name]

    /** Returns the subject of a finding, which is the class or its [parameter], written as `Class.parameter`. */
    fun subject(parameter: String?): String = listOfNotNull(name, parameter).joinToString(".")
}
