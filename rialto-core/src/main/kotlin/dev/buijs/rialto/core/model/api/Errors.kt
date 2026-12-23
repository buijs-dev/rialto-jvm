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

package dev.buijs.rialto.core.model.api

import java.util.Collections

/**
 * The `errors` section (errors profile, E).
 *
 * It describes how errors look on the wire, and how a client tells them apart ([identify]). The application can declare
 * its own [codes] next to the [ErrorStandardCodes].
 */
public data class Errors(
    val format: String,
    val validationStatus: Int,
    val types: Map<String, String> = emptyMap(),
    val identify: String,
    /**
     * The URI template for the `type` of every code that has no `type` of its own (E2.2).
     *
     * It contains `{code}` exactly once, and is only used with `identify: type`.
     */
    val codeTypes: String? = null,
    val wire: ErrorWire,
    val codes: Map<String, ErrorCode> = emptyMap(),
) {
    /**
     * Returns the problem `type` of [code] when a client identifies errors by their `type`.
     *
     * This is the `type` of the code itself, or else [codeTypes] with the code filled in. Returns null when [identify]
     * is not `type`, or when neither the code nor [codeTypes] gives a `type`.
     */
    internal fun typeOf(code: String): String? =
        if (identify != "type") {
            null
        } else {
            codes[code]?.type ?: codeTypes?.replace(CODE_PLACEHOLDER, code)
        }

    public companion object {
        /** The placeholder in [codeTypes] that is replaced by the code. */
        public const val CODE_PLACEHOLDER: String = "{code}"
    }
}

/** The standard codes of the errors profile, which application codes must not reuse (E1.1). */
public object ErrorStandardCodes {
    private const val CONFLICT = "conflict"

    /** Each standard code with its category. */
    public val CATEGORIES: Map<String, String> =
        Collections.unmodifiableMap(
            listOf(
                "required",
                "type",
                "enum",
                "const",
                "oneOf",
                "minLength",
                "maxLength",
                "pattern",
                "format",
                "minimum",
                "maximum",
                "exclusiveMinimum",
                "exclusiveMaximum",
                "multipleOf",
                "minItems",
                "maxItems",
                "uniqueItems",
                "additionalProperties",
                "malformed",
                "precision",
                "invalidQuery",
                "invalidCursor",
                "idempotencyKeyReused",
            ).associateWith { "validation" } +
                mapOf(
                    "notFound" to "not-found",
                    "unique" to CONFLICT,
                    "reference" to CONFLICT,
                    "invalidTransition" to CONFLICT,
                    "idempotencyKeyInUse" to CONFLICT,
                    "versionMismatch" to "precondition-failed",
                    "preconditionRequired" to "precondition-required",
                    "maxSize" to "payload-too-large",
                    "mediaType" to "unsupported-media-type",
                    "actorUnresolved" to "authorization",
                ),
        )

    /** The standard code names. */
    public val NAMES: Set<String> = CATEGORIES.keys
}

/**
 * The place of the error code and the field errors in an error response.
 *
 * @property locationFormat how a field error names its field, such as `pointer` for a JSON Pointer
 */
public data class ErrorWire(
    val code: String? = null,
    val fieldErrors: String,
    val field: ErrorFieldWire,
    val locationFormat: String,
)

/** The names of the members of one field error in an error response. */
public data class ErrorFieldWire(
    val location: String,
    val code: String,
    val detail: String? = null,
)

/**
 * An error that the service can return, declared under `errors`.
 *
 * The [category] decides how a client treats the error. The other properties fill the error response.
 */
public data class ErrorCode(
    val category: String,
    val title: String? = null,
    val type: String? = null,
    val status: Int? = null,
    val description: String? = null,
)
