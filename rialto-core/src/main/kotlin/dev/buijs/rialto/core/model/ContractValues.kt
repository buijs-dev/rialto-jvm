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

package dev.buijs.rialto.core.model

/**
 * The fixed words that a contract document can hold as values, with one constant per spelling.
 *
 * **Which words.** The JSON Schema of the specification names these words in an `enum` or `const`. Examples are the
 * `kind` of a type and the `role` of a shape property. The keys before the values are in [ContractKeys].
 *
 * **Use.** The model binds the constants of its enums to these words. It also uses them to tell a variant written as a
 * word from a variant written as a mapping.
 *
 * **Why constants.** The compiler does not notice a misspelled value. The contract would fail to read, or be read as
 * the wrong variant. A test therefore compares each constant with the JSON Schema.
 *
 * **Reuse.** A value has one constant, even when the format uses the word in several places. For example: [ACTOR] is a
 * role, the `by` of a subject, a value that a transition sets and the source of a scope.
 */
internal object ContractValues {
    // The kind of a type ------------------------------------------------------------------------
    const val ENTITY: String = "entity"
    const val ENUM: String = "enum"
    const val PROJECTION: String = "projection"
    const val UNION: String = "union"
    const val VALUE: String = "value"

    // Other values ------------------------------------------------------------------------------
    const val ACTOR: String = "actor"
    const val ADD: String = "add"
    const val APPLICATION: String = "application"
    const val ASC: String = "asc"
    const val ASYNCAPI: String = "asyncapi"
    const val AUTHORIZATION_CODE: String = "authorizationCode"
    const val BOTH: String = "both"
    const val BUSINESS: String = "business"
    const val CALLER: String = "caller"
    const val CLIENT_CREDENTIALS: String = "clientCredentials"
    const val COMMAND: String = "command"
    const val CREATE: String = "create"
    const val CURRENT: String = "current"
    const val CUSTOM: String = "custom"
    const val DECODE: String = "decode"
    const val DELETE: String = "delete"
    const val DEPRECATED: String = "deprecated"
    const val DERIVED: String = "derived"
    const val ELEMENT: String = "element"
    const val IDENTITY: String = "identity"
    const val INCLUDE: String = "include"
    const val INTROSPECTION: String = "introspection"
    const val JSONSCHEMA: String = "jsonschema"
    const val JWT: String = "jwt"
    const val KEEP: String = "keep"
    const val KEEP_FIRST: String = "keepFirst"
    const val MERGE_PATCH: String = "merge-patch"
    const val NONE: String = "none"
    const val NOW: String = "now"
    const val ONLY: String = "only"
    const val OPENAPI: String = "openapi"
    const val OWNED: String = "owned"
    const val PASS: String = "pass"
    const val PHYSICAL: String = "physical"
    const val REFERENCE: String = "reference"
    const val REJECT: String = "reject"
    const val RELOAD: String = "reload"
    const val REMOVE: String = "remove"
    const val REPLACE: String = "replace"
    const val REPLACE_ALL: String = "replaceAll"
    const val RESET: String = "reset"
    const val RESTORE: String = "restore"
    const val SKIP: String = "skip"
    const val SQL: String = "sql"
    const val STORAGE: String = "storage"
    const val STORED: String = "stored"
    const val TENANT: String = "tenant"
    const val TO_SOURCE: String = "toSource"
    const val TO_TARGET: String = "toTarget"
    const val UPDATE: String = "update"
    const val WHOLE: String = "whole"
}
