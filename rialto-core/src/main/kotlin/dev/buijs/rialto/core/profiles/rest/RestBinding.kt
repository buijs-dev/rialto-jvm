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
package dev.buijs.rialto.core.profiles.rest

import dev.buijs.rialto.core.model.api.Operation
import dev.buijs.rialto.core.sources.OpenApiDocument
import dev.buijs.rialto.core.sources.api.OpenApiOperation
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.sources.api.SchemaDialect
import dev.buijs.rialto.core.sources.api.SourceContent
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.CheckContext

/**
 * One OpenAPI operation that the `rest` of an operation refers to.
 *
 * @property reference the reference as the contract writes it
 * @property source the name of the API source
 * @property parameters its path and query parameters
 */
internal class RestBinding(
    val reference: String,
    val source: String,
    val parameters: List<OpenApiDocument.Parameter>,
    readSuccessResponses: () -> List<List<Schema?>>,
) {
    /**
     * For each of its success responses, the schemas of the JSON bodies.
     *
     * A schema is null for a body that declares none. The responses are only read for an operation that needs them.
     */
    val successResponses: List<List<Schema?>> by lazy(readSuccessResponses)

    companion object {
        /** Returns each OpenAPI operation that [operation] refers to, which is none for a local operation. */
        fun of(
            operation: Operation,
            context: CheckContext,
        ): List<RestBinding> =
            operation.rest
                ?.all
                .orEmpty()
                .map { of(it, context) }

        private fun of(
            reference: String,
            context: CheckContext,
        ): RestBinding {
            val target = OpenApiOperation.of(reference).orBug("'$reference' names no operation")
            val targetSource = target.source
            val content = context.sources.loaded.getValue(targetSource) as SourceContent.Document
            val kind =
                context.contract.sources
                    .getValue(targetSource)
                    .kind
            val document = OpenApiDocument(content.document, SchemaDialect.of(kind, content.document.root))
            return RestBinding(
                reference = reference,
                source = targetSource,
                parameters = document.parametersOf(target),
                readSuccessResponses = { document.successResponsesOf(target) },
            )
        }
    }
}
