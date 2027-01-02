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

import dev.buijs.rialto.core.sources.OpenApiDocument
import dev.buijs.rialto.core.sources.api.Schema

/**
 * One path or query parameter of the operation at [reference].
 *
 * @property reference the `rest` reference, which differs per API source
 */
internal class RestParameter(
    val reference: String,
    parameter: OpenApiDocument.Parameter,
) {
    val name: String = parameter.name
    val inPath: Boolean = parameter.inPath
    val schema: Schema? = parameter.schema
}

/** What is wrong with a [RestParameter] or its entry in `parameters`, and how to solve it. */
internal class RestParameterProblem(
    val requirement: String,
    val message: String,
    val hint: String? = null,
)
