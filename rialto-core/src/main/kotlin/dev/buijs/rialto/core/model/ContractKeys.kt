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
 * The keys of a contract document that the code spells out, with one constant per spelling.
 *
 * **Which keys.** Most keys never appear in code, because the model binds them by the name of its properties. The code
 * spells out a key in these cases:
 *
 * - It reads or writes the document as a tree.
 * - A property of the model has another name than its key.
 * - A check builds the JSON Pointer of a finding.
 *
 * **Why constants.** The compiler does not notice a misspelled key. The code would find nothing, or report a finding on
 * the wrong line. A test therefore compares each constant with the JSON Schema of the specification.
 *
 * **Reuse.** A key has one constant, even when the format uses the word in several places. For example: [TYPE] is the
 * type of a property, of an event and of a subject.
 *
 * **Values.** Words that a contract holds as a value, such as `entity` or `physical`, are in [ContractValues].
 */
internal object ContractKeys {
    // Top-level sections ------------------------------------------------------------------------
    const val AUTH: String = "auth"
    const val EVENTS: String = "events"
    const val INCLUDE: String = "include"
    const val INFO: String = "info"
    const val MAPPINGS: String = "mappings"
    const val NAVIGATION: String = "navigation"
    const val OPERATIONS: String = "operations"
    const val RIALTO: String = "rialto"
    const val SHAPES: String = "shapes"
    const val SOURCES: String = "sources"
    const val STORAGE: String = "storage"
    const val STREAMS: String = "streams"
    const val SUBSCRIPTIONS: String = "subscriptions"
    const val TYPES: String = "types"
    const val VIEWS: String = "views"

    // Keys within a section ---------------------------------------------------------------------
    const val ABSENT_WHEN: String = "absentWhen"
    const val ACTIONS: String = "actions"
    const val AFTER: String = "after"
    const val API_KEYS: String = "apiKeys"
    const val AS: String = "as"
    const val BADGE: String = "badge"
    const val BATCH: String = "batch"
    const val BLOBS: String = "blobs"
    const val BY: String = "by"
    const val CHANNEL: String = "channel"
    const val CHILDREN: String = "children"
    const val CLIENTS: String = "clients"
    const val COLUMN: String = "column"
    const val COLUMNS: String = "columns"
    const val COMMAND: String = "command"
    const val COMPONENT: String = "component"
    const val COMPUTED: String = "computed"
    const val CONDITIONAL: String = "conditional"
    const val CONTEXT: String = "context"
    const val CONVERTER: String = "converter"
    const val COUNT: String = "count"
    const val CUSTOM: String = "custom"
    const val DATA: String = "data"
    const val DEAD_LETTER: String = "deadLetter"
    const val DEFAULT: String = "default"
    const val DELETE: String = "delete"
    const val DELIVERY: String = "delivery"
    const val DEPRECATED: String = "deprecated"
    const val DESCRIPTION: String = "description"
    const val DIRECTION: String = "direction"
    const val DISCRIMINATOR: String = "discriminator"
    const val EDIT: String = "edit"
    const val EMITS: String = "emits"
    const val ENCODING: String = "encoding"
    const val ERRORS: String = "errors"
    const val EVENT: String = "event"
    const val FALLBACK: String = "fallback"
    const val FIELD: String = "field"
    const val FIELDS: String = "fields"
    const val FILTER: String = "filter"
    const val FLOW: String = "flow"
    const val FROM: String = "from"
    const val HOME: String = "home"
    const val IDEMPOTENCY: String = "idempotency"
    const val IDENTIFY: String = "identify"
    const val IDENTITY: String = "identity"
    const val IGNORE: String = "ignore"
    const val IMMUTABLE: String = "immutable"
    const val INPUT: String = "input"
    const val JOIN: String = "join"
    const val KEY: String = "key"
    const val KIND: String = "kind"
    const val LIFECYCLE: String = "lifecycle"
    const val LINK: String = "link"
    const val LINKS: String = "links"
    const val LIST: String = "list"
    const val LOAD: String = "load"
    const val LOCATION_FORMAT: String = "locationFormat"
    const val MEDIA_TYPE: String = "mediaType"
    const val MEMBERS: String = "members"
    const val MODE: String = "mode"
    const val NAVIGATE: String = "navigate"
    const val ON_DUPLICATE: String = "onDuplicate"
    const val OPEN: String = "open"
    const val OPERATION: String = "operation"
    const val OPTIONS: String = "options"
    const val ORDER: String = "order"
    const val ORDER_BY: String = "orderBy"
    const val OUTPUT: String = "output"
    const val PARAMETERS: String = "parameters"
    const val OWNER_KEY: String = "ownerKey"
    const val PAGINATION: String = "pagination"
    const val PARENT_KEY: String = "parentKey"
    const val PARTIAL: String = "partial"
    const val PATH: String = "path"
    const val PRECONDITION: String = "precondition"
    const val PRESENCE: String = "presence"
    const val PRIMARY: String = "primary"
    const val PROPERTIES: String = "properties"
    const val PROVIDER: String = "provider"
    const val PROVIDERS: String = "providers"
    const val RECONCILE: String = "reconcile"
    const val REFRESH_ON: String = "refreshOn"
    const val RELATION: String = "relation"
    const val REPLACEABLE: String = "replaceable"
    const val REQUIRED_WHEN: String = "requiredWhen"
    const val REST: String = "rest"
    const val RESTORE: String = "restore"
    const val RETRY: String = "retry"
    const val ROLE: String = "role"
    const val ROUTE: String = "route"
    const val RULES: String = "rules"
    const val SCHEME: String = "scheme"
    const val SCOPE: String = "scope"
    const val SCOPES: String = "scopes"
    const val SECONDARY: String = "secondary"
    const val SELECT: String = "select"
    const val SETS: String = "sets"
    const val SHA256: String = "sha256"
    const val SHAPE: String = "shape"
    const val SIZE: String = "size"
    const val SLOTS: String = "slots"
    const val SOFT: String = "soft"
    const val SORT: String = "sort"
    const val SOURCE: String = "source"
    const val STATUS: String = "status"
    const val STORAGE_KEY: String = "storageKey"
    const val STRATEGY: String = "strategy"
    const val SUBJECT: String = "subject"
    const val SUBMIT: String = "submit"
    const val SUCCESSOR: String = "successor"
    const val TABLE: String = "table"
    const val TABS: String = "tabs"
    const val TARGET: String = "target"
    const val TARGET_KEY: String = "targetKey"
    const val TRANSITION: String = "transition"
    const val TRANSITIONS: String = "transitions"
    const val TRANSPORT: String = "transport"
    const val TYPE: String = "type"
    const val UNION: String = "union"
    const val UNKNOWN: String = "unknown"
    const val VALUES: String = "values"
    const val VARIANTS: String = "variants"
    const val VERIFICATION: String = "verification"
    const val VERSION: String = "version"
    const val VIA: String = "via"
    const val VIEW: String = "view"
    const val WHERE: String = "where"
    const val WIRE: String = "wire"
    const val WRAPS: String = "wraps"

    // Constraints of a property -----------------------------------------------------------------
    const val EXCLUSIVE_MAXIMUM: String = "exclusiveMaximum"
    const val EXCLUSIVE_MINIMUM: String = "exclusiveMinimum"
    const val FORMAT: String = "format"
    const val MAXIMUM_OF: String = "maximumOf"
    const val MAX_ITEMS: String = "maxItems"
    const val MAX_LENGTH: String = "maxLength"
    const val MAXIMUM: String = "maximum"
    const val MINIMUM_OF: String = "minimumOf"
    const val MIN_ITEMS: String = "minItems"
    const val MIN_LENGTH: String = "minLength"
    const val MINIMUM: String = "minimum"
    const val MULTIPLE_OF: String = "multipleOf"
    const val PATTERN: String = "pattern"
    const val UNIQUE_ITEMS: String = "uniqueItems"
}
