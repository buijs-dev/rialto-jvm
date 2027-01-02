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

package dev.buijs.rialto.core.sources.api

import dev.buijs.rialto.core.utilities.JsonPointer

/**
 * The OpenAPI operation that the `rest` binding of an operation names.
 *
 * The binding has the form `<source>#/paths/<path>/<method>`. A reference to another place in the document does not
 * name an operation, such as the path item `/paths/~1orders` or its `parameters`.
 *
 * @property source the name of the API source under `sources`
 * @property path the path template, such as `/orders/{orderId}`
 * @property method the HTTP method in lower case, such as `get`
 */
public data class OpenApiOperation(
    val source: String,
    val path: String,
    val method: String,
) {
    public companion object {
        /** The HTTP methods of an OpenAPI path item. */
        internal val METHODS: Set<String> = setOf("get", "put", "post", "delete", "options", "head", "patch", "trace")

        /** Returns the operation [reference] names, or null when it does not point at `/paths/<path>/<method>`. */
        public fun of(reference: String): OpenApiOperation? {
            val ref = SourceRef.of(reference)
            val segments =
                JsonPointer.segments(ref.location)
                    ?: return null

            if (segments.size != 3 || segments.first() != "paths") {
                return null
            }

            val (_, path, method) = segments
            return if (method in METHODS) {
                OpenApiOperation(ref.source, path, method)
            } else {
                null
            }
        }
    }
}
