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

import dev.buijs.rialto.export.annotations.RialtoAnnotation
import dev.buijs.rialto.export.jvmsource.Parameter
import dev.buijs.rialto.export.jvmsource.TypeRef
import dev.buijs.rialto.export.names.SourceClass
import dev.buijs.rialto.export.names.SourceClasses

/**
 * The properties of the exported classes, including the properties they inherit.
 *
 * The properties of a class are the `val` and `var` parameters of primary constructors. Those of the topmost superclass
 * come first, and those of the class itself come last.
 *
 * An overridden property counts once. It keeps the position of the first declaration, but takes its type and
 * annotations from the declaration nearest to the class. This matches kotlinc 2.4.21.
 *
 * @param declaredOf returns the [ExportClass] of a class of the sources
 */
internal class ClassProperties(
    private val classes: SourceClasses,
    private val declaredOf: (SourceClass) -> ExportClass,
) {
    /**
     * A property of an exported class.
     *
     * @property owner the class whose constructor declares the property, which is the exported class itself or a
     *   superclass. The type and the annotations of the property are read in the scope of this class.
     */
    class Owned(
        val owner: ExportClass,
        val parameter: Parameter,
        val annotations: Map<String, RialtoAnnotation>,
    )

    /** Returns the superclasses of [declared] that the sources declare, the topmost first. */
    fun superclasses(declared: ExportClass): List<ExportClass> = lineage(declared).drop(1).asReversed()

    /**
     * Returns the properties of [declared], each name once.
     *
     * A parameter without `val` or `var` is left out when it only passes a value on to the superclass. It then has the
     * name of an inherited property and no annotation of Rialto. Any other such parameter of [declared] is kept, so
     * that the scan can report it.
     */
    fun of(declared: ExportClass): List<Owned> {
        val properties = linkedMapOf<String, Owned>()
        superclasses(declared).flatMap(::own).filter { it.parameter.property }.forEach {
            properties[it.parameter.name] = it
        }

        val inherited = properties.keys.toSet()
        own(declared).filterNot { passesOn(it) && it.parameter.name in inherited }.forEach {
            properties[it.parameter.name] = it
        }

        return properties.values.toList()
    }

    /**
     * Returns the first superclass above [declared] that the sources do not declare, or null when there is none.
     *
     * The search goes up from [declared]. The superclass is returned as it is written in the source.
     */
    fun unknownSuperclass(declared: ExportClass): TypeRef? =
        lineage(declared).firstNotNullOfOrNull { current ->
            current.declaration.superclass?.takeIf { it.name !in ANY && find(it, current) == null }
        }

    private fun lineage(declared: ExportClass): List<ExportClass> =
        classes.lineage(declared.located, java = false).map(declaredOf)

    private fun find(
        superclass: TypeRef,
        declared: ExportClass,
    ): SourceClass? = classes.find(superclass.name.split('.'), declared.outside)

    private fun own(declared: ExportClass): List<Owned> =
        declared.parameters.map { (parameter, annotations) -> Owned(declared, parameter, annotations) }

    /** Returns whether [owned] is a plain parameter, without `val` or `var` and without an annotation of Rialto. */
    private fun passesOn(owned: Owned): Boolean = !owned.parameter.property && owned.annotations.isEmpty()

    private companion object {
        /** The superclass of every class, which has no properties. */
        val ANY = setOf("Any", "kotlin.Any")
    }
}
