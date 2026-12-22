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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.model.SourceKind
import dev.buijs.rialto.core.api.sources.SchemaDialect
import dev.buijs.rialto.core.api.sources.SourceContent
import dev.buijs.rialto.core.document.shortText
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that each `jsonschema` source uses a dialect that a tool supports (K1.14, `RIALTO-S008`).
 *
 * The `$schema` at the root must name draft-07, 2019-09 or 2020-12. Without `$schema` the dialect is 2020-12. A source
 * that could not be loaded is skipped, because loading already reported it.
 */
internal object FormatDialectChecks {
    fun run(context: CheckContext) {
        context.sources.loaded.values.filterIsInstance<SourceContent.Document>().forEach { source ->
            val kind =
                context.contract.sources
                    .getValue(source.name)
                    .kind
            val schema = source.document.root.get(SchemaDialect.SCHEMA)
            if (kind == SourceKind.JSONSCHEMA && SchemaDialect.named(schema) == SchemaDialect.UNSUPPORTED) {
                context.error(
                    code = Code.SCHEMA_DIALECT,
                    message =
                        $$"Source '$${source.name}' names $schema $${schema.shortText()}, which is not a " +
                            "supported dialect",
                    pointer = Pointer.of(ContractKeys.SOURCES, source.name, ContractKeys.PATH).text,
                    hint = "Use draft-07, 2019-09 or 2020-12, such as https://json-schema.org/draft/2020-12/schema",
                    requirement = "K1.14",
                )
            }
        }
    }
}
