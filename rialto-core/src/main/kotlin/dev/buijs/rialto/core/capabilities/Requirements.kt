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

package dev.buijs.rialto.core.capabilities

import dev.buijs.rialto.core.model.Action
import dev.buijs.rialto.core.model.As
import dev.buijs.rialto.core.model.ColumnRef
import dev.buijs.rialto.core.model.Command
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.DeleteMode
import dev.buijs.rialto.core.model.Flow
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.RestRef
import dev.buijs.rialto.core.model.Role
import dev.buijs.rialto.core.model.SourceKind
import dev.buijs.rialto.core.model.SourceStatus
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.model.UpdateStrategy
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.model.Verification
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.format.Pointer

/**
 * The capabilities and strategies a contract uses (K1.4, C8.3), per profile: what a generator must support to
 * generate from it. A generator checks only the requirements of the profiles it implements; it ignores the others.
 *
 * Every shared test contract names these on its `# capabilities:` line, so a conformance runner can select the test
 * contracts of a level. This object is the one place that decides what a contract uses.
 */
object Requirements {
    /** The requirements of [contract], per profile; each capability once, at the first place that uses it. */
    fun of(contract: Contract): List<Requirement> =
        mapping(contract) + domain(contract) + lifecycle(contract) + persistence(contract) + errors(contract) +
            auth(contract) + events(contract) + versioning(contract) + query(contract) + rest(contract) +
            presentation(contract) + strategies(contract)

    /** Collects the capabilities of one [profile], each once. */
    private class Found(
        private val profile: String,
        private val side: Side? = null,
    ) {
        private val found = mutableListOf<Requirement>()

        fun add(
            capability: String,
            pointer: Pointer,
            side: Side? = this.side,
        ) {
            found += Requirement(profile, "$profile.$capability", pointer.text, side = side)
        }

        fun all(): List<Requirement> = found.distinctBy { it.identifier }
    }

    private fun at(vararg segments: Any): Pointer = Pointer.of(*segments)

    /** The query capabilities of lists; both ends of a list need them. */
    private fun query(contract: Contract): List<Requirement> {
        val found = Found("query")
        contract.operations.forEach { (name, operation) ->
            val list = operation.list ?: return@forEach
            val listAt = at(Keys.OPERATIONS, name, Keys.LIST)
            list.filter?.encoding?.let { found.add("filter.$it", listAt / Keys.FILTER / Keys.ENCODING) }
            list.sort?.encoding?.let { found.add("sort.$it", listAt / Keys.SORT / Keys.ENCODING) }
            found.add("pagination.${list.pagination.strategy}", listAt / Keys.PAGINATION / Keys.STRATEGY)
            // `none` counts nothing; `inline` and `operation` are counts, a capability each (Q5.1).
            val count = list.count?.strategy
            if (count != null && count != Values.NONE) {
                found.add("count.$count", listAt / Keys.COUNT / Keys.STRATEGY)
            }
        }

        return found.all()
    }

    /** The REST capabilities: models on both ends, a client or a server adapter, and preconditions. */
    private fun rest(contract: Contract): List<Requirement> {
        val found = Found("rest")
        contract.operations.forEach { (name, operation) ->
            val operationAt = at(Keys.OPERATIONS, name)
            if (operation.rest != null) {
                found.add("model", operationAt / Keys.REST)
                found.add("client", operationAt / Keys.REST, Side.CLIENT)
                found.add("server", operationAt / Keys.REST, Side.SERVER)
                val data = listOfNotNull(operation.input, operation.outputType)
                if (data.any { carriesBinary(contract, it) }) {
                    found.add("binary", operationAt / Keys.REST)
                }
            }

            if (operation.precondition != null) {
                found.add("concurrency", operationAt / Keys.PRECONDITION)
            }

            if (operation.conditional != null) {
                found.add("conditional-read", operationAt / Keys.CONDITIONAL)
            }
        }

        return found.all()
    }

    /**
     * The presentation capabilities of the views. `presentation.action.body` is not found here: it depends on the
     * request body in the OpenAPI document.
     */
    private fun presentation(contract: Contract): List<Requirement> {
        val found = Found("presentation", Side.VIEW)

        // A form submits through an operation: versioned with a precondition, a file with a binary, a batch.
        fun form(
            name: String,
            pointer: Pointer,
        ) {
            found.add("form", pointer)
            val operation = contract.operations[name] ?: return
            if (operation.precondition != null) {
                found.add("versioned-edit", pointer)
            }

            if (operation.input?.let { carriesBinary(contract, it) } == true) {
                found.add("file", pointer)
            }

            if (operation.batch != null) {
                found.add("batch", pointer)
            }
        }

        fun action(
            action: Action,
            pointer: Pointer,
        ) {
            found.add("action", pointer)
            if (action.values.isNotEmpty()) {
                found.add("action.values", pointer / Keys.VALUES)
            }

            if (action.visibleWhen.isNotEmpty() || action.enabledWhen.isNotEmpty()) {
                found.add("condition", pointer)
            }
        }

        val types = ContractTypes(contract)
        contract.navigation?.let { found.add("navigation.menu", at(Keys.NAVIGATION)) }
        contract.views.forEach { (name, view) ->
            val viewAt = at(Keys.VIEWS, name)
            view.route?.let { found.add("navigation", viewAt / Keys.ROUTE) }
            view.list?.let { list ->
                val listAt = viewAt / Keys.LIST
                found.add("list", listAt)
                val operation = contract.operations[list.operation]
                val unpaged = operation?.list == null && operation?.outputList == true
                if (unpaged) {
                    found.add("list.unpaged", listAt / Keys.OPERATION)
                }

                val row = operation?.outputType
                list.columns.forEachIndexed { index, column ->
                    if (row != null && types.resolvePath(row, column)?.crossesCollection == true) {
                        found.add("list.chips", listAt / Keys.COLUMNS / index)
                    }
                }

                if (list.where.isNotEmpty()) {
                    found.add("list.where", listAt / Keys.WHERE)
                }

                list.actions.forEach { (key, declaration) ->
                    found.add("list.action", listAt / Keys.ACTIONS / key)
                    action(declaration, listAt / Keys.ACTIONS / key)
                }

                list.open?.let { found.add("link", listAt / Keys.OPEN) }
            }

            if (view.load != null && view.list == null) {
                found.add("read-view", viewAt / Keys.LOAD)
            }

            view.submit?.let { form(it, viewAt / Keys.SUBMIT) }
            if (view.tabs.isNotEmpty()) {
                found.add("tabs", viewAt / Keys.TABS)
            }

            view.fields.forEach { (field, declaration) ->
                val fieldAt = viewAt / Keys.FIELDS / field
                declaration.edit?.let { form(it, fieldAt / Keys.EDIT) }
                if (declaration.partial) {
                    found.add("partial-edit", fieldAt / Keys.PARTIAL)
                }

                if (declaration.component == Values.CUSTOM) {
                    found.add("custom-field", fieldAt / Keys.COMPONENT)
                }

                if (declaration.visibleWhen.isNotEmpty() || declaration.enabledWhen.isNotEmpty()) {
                    found.add("condition", fieldAt)
                }

                declaration.link?.let { found.add("link", fieldAt / Keys.LINK) }
                declaration.options?.let { found.add("options", fieldAt / Keys.OPTIONS) }
            }

            view.actions.forEach { (key, declaration) ->
                action(declaration, viewAt / Keys.ACTIONS / key)
            }

            if (view.slots.isNotEmpty()) {
                found.add("slot", viewAt / Keys.SLOTS)
            }

            if (view.replaceable) {
                found.add("screen-replacement", viewAt / Keys.REPLACEABLE)
            }

            if (view.refreshOn.isNotEmpty()) {
                found.add("live", viewAt / Keys.REFRESH_ON)
            }
        }

        return found.all()
    }

    /** The errors capabilities: what servers, clients and views do with problems. */
    private fun errors(contract: Contract): List<Requirement> {
        if (contract.errors == null) {
            return emptyList()
        }

        val found = Found("errors")
        found.add("server", at(Keys.ERRORS), Side.SERVER)
        found.add("client", at(Keys.ERRORS), Side.CLIENT)
        contract.operations.entries.firstOrNull { it.value.batch != null }?.let { (name, _) ->
            found.add("batch", at(Keys.OPERATIONS, name, Keys.BATCH), Side.SERVER)
        }

        if (contract.views.isNotEmpty()) {
            found.add("view", at(Keys.VIEWS), Side.VIEW)
        }

        return found.all()
    }

    /** The auth capabilities: enforcement on servers, sign-in on clients, guards in views. */
    private fun auth(contract: Contract): List<Requirement> {
        val found = Found("auth", Side.SERVER)
        val auth = contract.auth
        if (auth != null) {
            found.add("server", at(Keys.AUTH))
            auth.apiKeys.keys
                .firstOrNull()
                ?.let { found.add("server.api-key", at(Keys.AUTH, Keys.API_KEYS, it)) }
            auth.providers.entries.firstOrNull { it.value.verification == Verification.INTROSPECTION }?.let {
                found.add("server.introspection", at(Keys.AUTH, Keys.PROVIDERS, it.key, Keys.VERIFICATION))
            }
        }

        contract.operations.forEach { (name, operation) ->
            // R1.8: a subject by actor comes from the verified principal (S4.1).
            val authorized = operation.principals.isNotEmpty() || operation.policy != null
            if (authorized || operation.subject?.actor == true) {
                found.add("server", at(Keys.OPERATIONS, name))
            }
        }

        contract.shapes.forEach { (name, shape) ->
            shape.properties.forEach { (property, declaration) ->
                if (declaration.role == Role.ACTOR) {
                    found.add("server", at(Keys.SHAPES, name, Keys.PROPERTIES, property, Keys.ROLE))
                }

                if (declaration.via != null) {
                    found.add("server.actor-via", at(Keys.SHAPES, name, Keys.PROPERTIES, property, Keys.VIA))
                }
            }
        }

        // P6.11: the values of a scope come from the verified tenant or actor (S4.1, S4.2).
        contract.storage.filterValues { it.scope.isNotEmpty() }.keys.forEach {
            found.add("server", at(Keys.STORAGE, it, Keys.SCOPE))
        }

        auth?.clients?.forEach { (name, client) ->
            val flow =
                when (client.flow) {
                    Flow.AUTHORIZATION_CODE -> "client.authorization-code"
                    Flow.CLIENT_CREDENTIALS -> "client.client-credentials"
                }

            found.add(flow, at(Keys.AUTH, Keys.CLIENTS, name, Keys.FLOW), Side.CLIENT)
        }

        if (auth != null && contract.views.isNotEmpty()) {
            found.add("view", at(Keys.VIEWS), Side.VIEW)
        }

        return found.all()
    }

    /** The events capabilities: publishing, consuming, content modes and streams. */
    private fun events(contract: Contract): List<Requirement> {
        val found = Found("events", Side.SERVER)
        val used = mutableSetOf<String>()
        contract.operations.forEach { (name, operation) ->
            if (operation.emits.isNotEmpty()) {
                found.add("publish", at(Keys.OPERATIONS, name, Keys.EMITS))
            }

            used += operation.emits
        }

        // A rule's events are published whichever operation performs it (L5.10).
        contract.types.forEach { (name, type) ->
            val rules = (type as? TypeDecl.Entity)?.transitions?.rules.orEmpty()
            rules.filterValues { it.emits.isNotEmpty() }.forEach { (rule, declaration) ->
                found.add("publish", at(Keys.TYPES, name, Keys.TRANSITIONS, Keys.RULES, rule, Keys.EMITS))
                used += declaration.emits
            }
        }

        contract.subscriptions.forEach { (name, subscription) ->
            found.add("consume", at(Keys.SUBSCRIPTIONS, name))
            used += subscription.event
        }

        used.forEach { name ->
            contract.events[name]?.let { found.add("mode.${it.mode}", at(Keys.EVENTS, name, Keys.MODE)) }
        }

        // A stream has a server end and a client end (A5.2).
        contract.streams.forEach { (name, stream) ->
            found.add("stream.${stream.transport}", at(Keys.STREAMS, name, Keys.TRANSPORT), side = null)
        }

        return found.all()
    }

    /** The versioning capabilities: several API versions, and deprecation. */
    private fun versioning(contract: Contract): List<Requirement> {
        val found = Found("versioning")
        val openApi = contract.sources.filterValues { it.kind == SourceKind.OPENAPI }
        if (openApi.size > 1) {
            found.add("multi-source", at(Keys.SOURCES))
        }

        contract.operations.forEach { (name, operation) ->
            if (operation.rest is RestRef.PerSource) {
                found.add("multi-source", at(Keys.OPERATIONS, name, Keys.REST))
            }

            operation.deprecated?.let { found.add("deprecation", at(Keys.OPERATIONS, name, Keys.DEPRECATED)) }
        }

        openApi.filterValues { it.status == SourceStatus.DEPRECATED }.keys.forEach {
            found.add("deprecation", at(Keys.SOURCES, it, Keys.STATUS))
        }

        return found.all()
    }

    /** The domain capabilities the types and shapes use. */
    private fun domain(contract: Contract): List<Requirement> {
        val found = Found("domain")
        contract.types.forEach { (name, type) ->
            val typeAt = at(Keys.TYPES, name)
            when (type) {
                is TypeDecl.Entity -> found.add("entity", typeAt)
                is TypeDecl.Value -> found.add("value-object", typeAt)
                is TypeDecl.Projection -> found.add("projection", typeAt)
                is TypeDecl.Union -> found.add("union", typeAt)
                is TypeDecl.Enum -> Unit
            }

            propertiesOf(type).forEach { (property, declaration) ->
                val propertyAt = typeAt / Keys.PROPERTIES / property
                if (declaration.relation != null) {
                    found.add("relationship", propertyAt / Keys.RELATION)
                }

                if (declaration.requiredWhen.isNotEmpty() || declaration.absentWhen.isNotEmpty()) {
                    found.add("conditional", propertyAt)
                }

                if (declaration.minimumOf != null || declaration.maximumOf != null) {
                    found.add("relative-bound", propertyAt)
                }
            }
        }

        contract.shapes.forEach { (name, shape) ->
            val shapeAt = at(Keys.SHAPES, name)
            found.add("shape", shapeAt)
            if (shape.partial || shape.strategy == UpdateStrategy.MERGE_PATCH) {
                found.add("shape.partial", shapeAt)
            }

            shape.properties.filterValues { it.provider != null }.keys.forEach {
                found.add("value-provider", shapeAt / Keys.PROPERTIES / it / Keys.PROVIDER)
            }
        }

        return found.all()
    }

    /** The lifecycle capabilities of commands and operations. */
    private fun lifecycle(contract: Contract): List<Requirement> {
        val found = Found("lifecycle")
        contract.shapes.forEach { (name, shape) ->
            val shapeAt = at(Keys.SHAPES, name)
            when {
                shape.command == Command.CREATE -> found.add("create", shapeAt / Keys.COMMAND)
                shape.strategy == UpdateStrategy.MERGE_PATCH -> found.add("update.merge-patch", shapeAt / Keys.STRATEGY)
                shape.strategy == UpdateStrategy.REPLACE -> found.add("update.replace", shapeAt / Keys.STRATEGY)
            }

            // A reference the create command links or creates (L1.7).
            shape.properties.filterValues { it.asForm == As.IDENTITY_OR_COMMAND }.keys.forEach {
                found.add("reference-or-create", shapeAt / Keys.PROPERTIES / it / Keys.AS)
            }
        }

        contract.operations.forEach { (name, operation) ->
            val operationAt = at(Keys.OPERATIONS, name)
            if (operation.lifecycle == Values.DELETE) {
                found.add("delete", operationAt / Keys.LIFECYCLE)
            }

            if (operation.lifecycle == Values.RESTORE) {
                found.add("restore", operationAt / Keys.LIFECYCLE)
            }

            if (operation.idempotency != null) {
                found.add("idempotency", operationAt / Keys.IDEMPOTENCY)
            }

            if (operation.batch != null) {
                found.add("batch", operationAt / Keys.BATCH)
            }

            operation.transitionRef?.let { transition ->
                found.add("transition", operationAt / Keys.TRANSITION)
                if (transition.select != null) {
                    found.add("transition.select", operationAt / Keys.TRANSITION)
                }

                if (operation.lifecycle == Values.CREATE) {
                    found.add("transition.create", operationAt / Keys.TRANSITION)
                }
            }

            if (operation.from.isNotEmpty()) {
                found.add("transition", operationAt / Keys.FROM)
                found.add("transition.delete", operationAt / Keys.FROM)
            }

            if (operation.link != null) {
                found.add("link", operationAt / Keys.LINK)
            }
        }

        contract.types.forEach { (name, type) ->
            val entity = type as? TypeDecl.Entity ?: return@forEach
            entity.transitions?.rules?.filterValues { it.sets.isNotEmpty() }?.keys?.forEach {
                found.add("transition", at(Keys.TYPES, name, Keys.TRANSITIONS, Keys.RULES, it, Keys.SETS))
                found.add("transition.sets", at(Keys.TYPES, name, Keys.TRANSITIONS, Keys.RULES, it, Keys.SETS))
            }

            entity.properties.filterValues { it.immutable }.keys.forEach {
                found.add("immutable", at(Keys.TYPES, name, Keys.PROPERTIES, it, Keys.IMMUTABLE))
            }
        }

        return found.all()
    }

    /** The persistence capabilities of the storage section. */
    private fun persistence(contract: Contract): List<Requirement> {
        val found = Found("persistence")
        val types = ContractTypes(contract)
        contract.storage.forEach { (name, storage) ->
            val storageAt = at(Keys.STORAGE, name)
            found.add("read", storageAt)
            val type = contract.types[name] as? TypeDecl.Entity
            if (storage.union != null) {
                found.add("union", storageAt / Keys.UNION)
            }

            if (storage.blobs.isNotEmpty()) {
                found.add("blob", storageAt / Keys.BLOBS)
            }

            if (type != null && type.identity.size > 1) {
                found.add("composite-key", at(Keys.TYPES, name, Keys.IDENTITY))
            }

            storage.columns.forEach { (property, column) ->
                val columnAt = storageAt / Keys.COLUMNS / property
                when (column) {
                    is ColumnRef.JoinPath -> {
                        found.add("join.path", columnAt)
                    }
                    // A join without relation stores a value's id (P2.12).
                    is ColumnRef.Join -> {
                        val declaration = types.resolvePath(name, property)?.property
                        if (declaration != null && declaration.relation == null) {
                            found.add("join.value", columnAt)
                        } else {
                            found.add("reference", storageAt / Keys.COLUMNS)
                        }
                    }
                    is ColumnRef.Plain -> {
                        Unit
                    }
                }
            }

            if (storage.computed.isNotEmpty()) {
                found.add("computed.count", storageAt / Keys.COMPUTED)
            }

            if (storage.links.isNotEmpty()) {
                found.add("managed-link", storageAt / Keys.LINKS)
            }

            // The order of a list: a position column or an order of the data (P4.13).
            val orders =
                storage.children.map { (property, child) ->
                    Triple(storageAt / Keys.CHILDREN / property, child.order, child.orderBy)
                } +
                    storage.links.map { (property, link) ->
                        Triple(storageAt / Keys.LINKS / property, link.order, link.orderBy)
                    }

            orders.forEach { (pointer, order, orderBy) ->
                if (order != null) {
                    found.add("order.position", pointer / Keys.ORDER)
                }

                if (orderBy.isNotEmpty()) {
                    found.add("order.data", pointer / Keys.ORDER_BY)
                }
            }

            storage.children.forEach { (property, child) ->
                val childAt = storageAt / Keys.CHILDREN / property
                found.add("owned-child", childAt)
                val reconcile =
                    if (child.reconcile == Values.REPLACE_ALL) "reconcile.replace-all" else "reconcile.identity"
                found.add(reconcile, childAt / Keys.RECONCILE)
            }

            if (storage.children.isNotEmpty() || storage.links.isNotEmpty()) {
                found.add("atomic-multi-write", storageAt)
            }

            if (storage.version != null) {
                found.add("optimistic-concurrency", storageAt / Keys.VERSION)
            }

            if (storage.retry != null) {
                found.add("retry", storageAt / Keys.RETRY)
            }

            when (storage.delete) {
                is DeleteMode.Physical -> found.add("delete.physical", storageAt / Keys.DELETE)
                is DeleteMode.Soft -> found.add("delete.soft", storageAt / Keys.DELETE)
                else -> Unit
            }
        }

        contract.shapes.forEach { (name, shape) ->
            if (shape.source in contract.storage) {
                if (shape.command == Command.CREATE) {
                    found.add("insert", at(Keys.SHAPES, name))
                }

                if (shape.strategy == UpdateStrategy.MERGE_PATCH) {
                    found.add("partial-update", at(Keys.SHAPES, name, Keys.STRATEGY))
                }
            }
        }

        return found.all()
    }

    /** The mapping capabilities: of each entry, and of the properties of its contract sides. */
    private fun mapping(contract: Contract): List<Requirement> {
        val found = Found("mapping")
        contract.mappings.forEachIndexed { index, mapping ->
            val mappingAt = at(Keys.MAPPINGS, index)
            if (mapping.direction == Values.BOTH) {
                found.add("direction.reverse", mappingAt / Keys.DIRECTION)
            }

            if (mapping.variants.isNotEmpty()) {
                found.add("union", mappingAt / Keys.VARIANTS)
            }

            mapping.properties.forEach { (name, property) ->
                val propertyAt = mappingAt / Keys.PROPERTIES / name
                if (property.converter != null) {
                    found.add("converter.external", propertyAt / Keys.CONVERTER)
                }

                if (property.custom) {
                    found.add("custom", propertyAt / Keys.CUSTOM)
                }

                if (property.members.isNotEmpty()) {
                    found.add("enum", propertyAt / Keys.MEMBERS)
                }

                if (property.onDuplicate != null) {
                    found.add("collection.set", propertyAt / Keys.ON_DUPLICATE)
                }

                // A presence flag reads a partial input (M3.11 needs M3.2).
                if (property.presence != null) {
                    found.add("partial", propertyAt / Keys.PRESENCE)
                    found.add("presence", propertyAt / Keys.PRESENCE)
                }

                if ('.' in name) {
                    found.add("nested.path", propertyAt)
                }
            }

            listOf(mapping.source, mapping.target).filter { '#' !in it }.forEach { name ->
                properties(contract, name).values.forEach { declaration ->
                    typeCapabilities(contract, declaration).forEach { found.add(it, mappingAt / Keys.TARGET) }
                }

                val shape = contract.shapes[name]
                val partial = shape?.partial == true || shape?.strategy == UpdateStrategy.MERGE_PATCH
                if (partial) {
                    found.add("partial", mappingAt / Keys.TARGET)
                }

                if (contract.types[name] is TypeDecl.Union) {
                    found.add("union", mappingAt / Keys.TARGET)
                }
            }
        }

        return found.all()
    }

    /** The properties an entity or value object declares; none for other kinds. */
    private fun propertiesOf(type: TypeDecl): Map<String, Property> =
        when (type) {
            is TypeDecl.Entity -> type.properties
            is TypeDecl.Value -> type.properties
            else -> emptyMap()
        }

    /** Whether a type or shape carries a binary (K2.11). */
    private fun carriesBinary(
        contract: Contract,
        name: String,
    ): Boolean = properties(contract, name).values.any { it.type == "binary" }

    /**
     * The properties of the type [name] as [ContractTypes] resolves them, also of a projection; of a shape the ones
     * it selects of its source (D4.2).
     */
    private fun properties(
        contract: Contract,
        name: String,
    ): Map<String, Property> {
        val properties = ContractTypes(contract).propertiesOf(name).orEmpty()
        val shape = contract.shapes[name] ?: return properties
        return properties.filterKeys { it in shape.properties }
    }

    /** The mapping capabilities the type of [property] needs. */
    private fun typeCapabilities(
        contract: Contract,
        property: Property,
    ): Set<String> {
        val expression = TypeExpression.parse(property.type) ?: return emptySet()
        val found = mutableSetOf<String>()
        when (expression) {
            is TypeExpression.ListOf -> found += "collection"
            is TypeExpression.SetOf, is TypeExpression.MapOf -> found += setOf("collection", "collection.set")
            else -> Unit
        }

        expression.names().forEach { name ->
            when (val type = contract.types[name]) {
                is TypeDecl.Enum -> found += "enum"
                is TypeDecl.Value -> found += if (type.wraps != null) "wrapper" else "nested"
                is TypeDecl.Entity -> found += "nested"
                is TypeDecl.Union -> found += "union"
                else -> Unit
            }
        }

        return found
    }

    /** The strategies a contract selects explicitly (C8.3), each with the concern it is chosen for. */
    private fun strategies(contract: Contract): List<Requirement> {
        val found = mutableListOf<Requirement>()

        fun add(
            profile: String,
            concern: String,
            strategy: String,
            pointer: Pointer,
            side: Side? = null,
        ) {
            found += Requirement(profile, strategy, pointer.text, strategy = true, side = side, concern = concern)
        }

        contract.operations.forEach { (name, operation) ->
            val list = operation.list ?: return@forEach
            val listAt = at(Keys.OPERATIONS, name, Keys.LIST)
            add("query", "pagination", list.pagination.strategy, listAt / Keys.PAGINATION / Keys.STRATEGY)
            // A local list has no encodings (Q1.6).
            list.filter?.encoding?.let { add("query", "filter", it, listAt / Keys.FILTER / Keys.ENCODING) }
            list.sort?.encoding?.let { add("query", "sort", it, listAt / Keys.SORT / Keys.ENCODING) }
        }

        contract.shapes.forEach { (name, shape) ->
            shape.strategy?.let {
                val strategy = if (it == UpdateStrategy.MERGE_PATCH) "merge-patch" else "replace"
                add("lifecycle", "update", strategy, at(Keys.SHAPES, name, Keys.STRATEGY))
            }
        }

        contract.errors?.let {
            add("errors", "identify", it.identify, at(Keys.ERRORS, Keys.IDENTIFY))
            add("errors", "location", it.wire.locationFormat, at(Keys.ERRORS, Keys.WIRE, Keys.LOCATION_FORMAT))
        }

        // The content mode is how a server puts events on a broker; a stream client receives them as JSON (A5.1).
        contract.events.forEach { (name, event) ->
            add("events", "mode", event.mode, at(Keys.EVENTS, name, Keys.MODE), Side.SERVER)
        }

        contract.streams.forEach { (name, stream) ->
            add("events", "transport", stream.transport, at(Keys.STREAMS, name, Keys.TRANSPORT))
        }

        return found.distinctBy { it.profile to it.identifier }
    }
}
