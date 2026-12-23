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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.export.annotations.RialtoAnnotations
import dev.buijs.rialto.export.jvmsource.Annotation
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.names.SourceScope

/**
 * Checks how the annotations of Rialto are written, before [ExportScan] exports anything.
 *
 * The class checks three things:
 *
 * - Each annotation is in a place that the export reads.
 * - No annotation is ambiguous between Rialto and another library.
 * - The arguments of each annotation fit its declaration.
 *
 * The scan itself checks whether an annotation fits its place in the contract.
 */
internal class ExportAnnotationChecks(
    private val resolver: RialtoAnnotations,
    private val diagnostics: ExportDiagnostics,
) {
    /** Checks the annotations in [files], whose classes are [declarations]. */
    fun check(
        files: List<SourceFile>,
        declarations: List<ExportClass>,
    ) {
        files.forEach { inCode(SourceScope(it, emptyList()), it.inCode) }
        declarations.forEach { inCode(it.inside, it.declaration.inCode) }
        declarations.forEach(::signatures)
    }

    /**
     * Reports each annotation of Rialto among [annotations], which are written inside code in [scope].
     *
     * The export does not read code, such as the body of a function. Without this finding, a class declared in a
     * function would be missing from the contract unnoticed.
     */
    private fun inCode(
        scope: SourceScope,
        annotations: List<Annotation>,
    ) = annotations.forEach { annotation ->
        resolver.of(scope, listOf(annotation)).forEach {
            diagnostics.error(
                code = Code.ANNOTATION_ARGUMENT,
                message = "@${it.name} is inside code, such as the body of a function, which the export does not read",
                location = Location(scope.file.path, annotation.line),
                hint = "Declare the class at the top level or in the body of a class",
            )
        }
    }

    /**
     * Checks each annotation of Rialto on [declared] and its parameters against the declaration of that annotation.
     *
     * The rules are those of Kotlin and Java:
     *
     * - Every argument belongs to a parameter.
     * - Each parameter gets at most one argument.
     * - Every parameter without a default gets an argument.
     * - The annotation is written once, because none is repeatable.
     *
     * An annotation that may or may not be Rialto's is reported as well, see [hidden].
     */
    private fun signatures(declared: ExportClass) {
        hidden(declared)
        declared.written.forEach { (parameter, annotations) ->
            val subject = declared.subject(parameter)
            annotations
                .groupBy { it.name }
                .filterValues { it.size > 1 }
                .keys
                .forEach {
                    diagnostics.invalid(
                        declared = declared,
                        message = "$subject: @$it is written twice, but it is not repeatable",
                        parameter = parameter,
                    )
                }

            annotations.forEach { annotation ->
                annotation.mistakes().forEach {
                    diagnostics.invalid(
                        declared = declared,
                        message = "$subject: $it",
                        hint = "It is declared as ${annotation.signature.declaration}",
                        parameter = parameter,
                    )
                }
            }
        }
    }

    /**
     * Reports each annotation on [declared] or its parameters that may or may not be Rialto's.
     *
     * A wildcard or module import of Rialto brings the name of such an annotation, but another import brings the same
     * name, or may bring it. [RialtoAnnotations.hidden] gives the exact rules.
     *
     * A default import never causes this, because Kotlin and Java import no class with a name of Rialto by default
     * (docs/annotations.md of rialto-spec, rule 5).
     */
    private fun hidden(declared: ExportClass) {
        val onClass = Triple(null, declared.outside, declared.declaration.annotations)
        val onParameters =
            declared.declaration.constructor
                .orEmpty()
                .map { Triple(it.name, declared.inside, it.annotations) }
        (listOf(onClass) + onParameters).forEach { (parameter, scope, annotations) ->
            resolver.hidden(scope, annotations).forEach { (name, found) ->
                diagnostics.invalid(
                    declared = declared,
                    message = "${declared.subject(parameter)}: @$name is $found",
                    hint = "Import dev.buijs.rialto.annotations.$name by its name",
                    parameter = parameter,
                )
            }
        }
    }
}
