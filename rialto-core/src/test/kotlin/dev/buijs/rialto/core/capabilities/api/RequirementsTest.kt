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

package dev.buijs.rialto.core.capabilities.api

import dev.buijs.rialto.core.contract.api.ContractFiles
import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.profiles.format.contractOf
import dev.buijs.rialto.core.resourcePath
import dev.buijs.rialto.core.schema.ContractSchema
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.readText

/**
 * Tests [Requirements] against the specification.
 *
 * The `# capabilities:` line of every shared test contract must name exactly what [Requirements] detects. A conformance
 * runner uses that line to select the test contracts of a level.
 *
 * The capabilities of each profile must also be those of its capability table.
 */
class RequirementsTest {
    @TestFactory
    fun `the capabilities line of every test contract equals what is detected`() =
        TEST_CONTRACTS.map { file ->
            DynamicTest.dynamicTest(CONTRACTS.relativize(file).joinToString("/")) {
                // given
                val line = file.readLines().takeWhile { it.startsWith("#") }.firstOrNull { it.startsWith(LINE) }

                // when
                val expected =
                    modelOf(file)?.let { contract ->
                        val names = Requirements.of(contract).map { it.notation }.toSortedSet()
                        LINE + names.joinToString(", ").ifEmpty { "none" }
                    }

                // then
                assertThat(line).isEqualTo(expected)
            }
        }

    @Test
    fun `each capability table names its profile's capabilities once, with prerequisites and requirements of its own`() {
        // expect
        assertThat(TABLES).isNotEmpty()
        TABLES.forEach { (profile, table) ->
            val (prefix, rows) = table
            val identifiers = rows.map { it.identifier }
            assertThat(rows).describedAs(profile).isNotEmpty()
            assertThat(identifiers).describedAs(profile).doesNotHaveDuplicates()
            assertThat(identifiers).describedAs(profile).allMatch {
                Regex("$profile(\\.[a-z][a-z0-9-]*)+").matches(it)
            }

            rows.forEach { row ->
                assertThat(identifiers).describedAs(row.identifier).containsAll(row.prerequisites.flatten())
                assertThat(row.requirements).describedAs(row.identifier).allMatch {
                    Regex("$prefix\\d+\\.\\d+").matches(it)
                }
            }
        }
    }

    @Test
    fun `every capability detected of a profile with a table is in that table`() {
        // given
        val models = TEST_CONTRACTS.mapNotNull(::modelOf) + shipmentModel()

        // when
        val detected = models.flatMap { Requirements.of(it) }.filter { !it.strategy && it.profile in TABLES }

        // then
        assertThat(detected.map { it.profile }).contains("domain", "mapping", "rest")
        detected.forEach { requirement ->
            val identifiers = TABLES.getValue(requirement.profile).second.map { it.identifier }
            assertThat(identifiers).describedAs(requirement.pointer).contains(requirement.identifier)
        }
    }

    @Test
    fun `every capability detected comes with its prerequisites`() {
        // given
        val prerequisites = TABLES.values.flatMap { it.second }.associate { it.identifier to it.prerequisites }
        val models = TEST_CONTRACTS.mapNotNull(::modelOf) + shipmentModel()

        // expect
        models.forEach { contract ->
            val detected = Requirements.of(contract).map { it.identifier }
            detected.forEach { identifier ->
                prerequisites[identifier].orEmpty().forEach { alternatives ->
                    assertThat(detected).describedAs(identifier).containsAnyElementsOf(alternatives)
                }
            }
        }
    }

    @Test
    fun `each capability is found where a contract uses it, also in contracts no test contract covers`() {
        // given
        val full = contractOf(sections = FULL)
        val small = contractOf(sections = SMALL)

        // when
        val found = Requirements.of(full).map { it.identifier }
        val none = Requirements.of(small).map { it.identifier }

        // then
        assertThat(found).contains(
            "query.pagination.offset",
            "presentation.batch",
            "presentation.file",
            "presentation.condition",
            "presentation.list.unpaged",
            "presentation.list.chips",
            "presentation.list.where",
            "presentation.read-view",
            "presentation.screen-replacement",
            "auth.server.api-key",
            "auth.server.introspection",
            "auth.server.actor-via",
            "auth.view",
            "lifecycle.reference-or-create",
            "lifecycle.transition.create",
            "persistence.join.path",
            "persistence.join.value",
            "persistence.reference",
        )
        assertThat(found).doesNotContain("query.count.none", "presentation.navigation", "events.publish.Missing")
        assertThat(none).containsExactly("domain.shape", "auth.server")
    }

    @Test
    fun `the Shipment example needs exactly these capabilities and strategies, each at its first use`() {
        // when
        val found =
            Requirements
                .of(shipmentModel())
                .map { "${it.notation} at ${it.pointer}" }

        // then
        assertThat(found).containsExactlyElementsOf(SHIPMENT_REQUIREMENTS.trimIndent().lines())
    }

    @Test
    fun `a join is found at its column, whether it stores a value or a reference`() {
        // when
        val pointers = Requirements.of(contractOf(sections = FULL)).associate { it.identifier to it.pointer }

        // then
        assertThat(pointers["persistence.join.value"]).isEqualTo("/storage/Thing/columns/ref")
        assertThat(pointers["persistence.reference"]).isEqualTo("/storage/Thing/columns/owned")
    }

    @Test
    fun `a property needs a nested mapping when its type maps through a mapping of its own (M4_1)`() {
        // given
        fun needs(type: String): List<String> {
            val contract =
                contractOf(
                    sections = """
                    types:
                      Tag: {kind: value, properties: {name: {type: string}}}
                      Code: {kind: value, wraps: string}
                      Thing: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
                      ThingView: {kind: projection, source: Thing, properties: [id]}
                      Label: {kind: union, discriminator: kind, variants: {tag: Tag}}
                      Holder: {kind: value, properties: {held: {type: $type}}}
                    mappings:
                      - {source: Holder, target: 'api#/x', direction: toTarget}
                    """,
                )
            return Requirements.of(contract).filter { it.profile == "mapping" }.map { it.identifier }
        }

        // expect
        listOf("Tag", "Thing", "ThingView").forEach { type ->
            assertThat(needs(type)).describedAs(type).containsExactly("mapping.nested")
        }

        assertThat(needs("Label")).containsExactlyInAnyOrder("mapping.nested", "mapping.union")
        assertThat(needs("Code")).containsExactly("mapping.wrapper")
        assertThat(needs("Missing")).isEmpty()
    }

    @Test
    fun `an enum mapping is found at the first key that declares it, also without members (M3_5)`() {
        // given
        fun found(property: String): List<String> {
            val contract =
                contractOf(
                    sections = """
                    types:
                      Holder: {kind: value, properties: {held: {type: string}}}
                    mappings:
                      - {source: Holder, target: 'api#/x', direction: toTarget, properties: {held: $property}}
                    """,
                )
            return Requirements.of(contract).filter { it.profile == "mapping" }.map { "${it.identifier} ${it.pointer}" }
        }

        // expect
        val at = "/mappings/0/properties/held"
        assertThat(found("{members: {a: b}, fallback: b}")).containsExactly("mapping.enum $at/members")
        assertThat(found("{fallback: a}")).containsExactly("mapping.enum $at/fallback")
        assertThat(found("{unknown: keep}")).containsExactly("mapping.enum $at/unknown")
        assertThat(found("{}")).isEmpty()
    }

    @Test
    fun `a mapping between projections needs what the properties they take from their source need`() {
        // given
        val contract =
            contractOf(
                sections = """
                types:
                  Tag: {kind: value, properties: {name: {type: string}}}
                  Thing: {kind: entity, identity: [id], properties: {id: {type: uuid}, tags: {type: list<Tag>}}}
                  ThingTags: {kind: projection, source: Thing, properties: [id, tags]}
                  TagsView: {kind: projection, source: ThingTags, properties: [id, tags]}
                mappings:
                  - {source: ThingTags, target: TagsView, direction: toTarget}
                """,
            )

        // expect
        assertThat(Requirements.of(contract).map { it.identifier }).contains("mapping.collection")
    }

    @Test
    fun `a capability of a mapping side is found at that side, and a strategy counts per concern`() {
        // given: nothing is validated, so two concerns of one profile can share the name of a strategy
        val contract =
            contractOf(
                sections = """
                types:
                  Thing: {kind: entity, identity: [id], properties: {id: {type: uuid}, tags: {type: list<string>}}}
                events:
                  made: {type: t, source: s, subject: id, data: Thing, channel: bus#/channels/made, mode: sse}
                streams:
                  feed: {events: [made], channel: bus#/channels/feed, transport: sse, replay: none}
                mappings:
                  - {source: Thing, target: api#/components/schemas/Thing, direction: toTarget}
                """,
            )

        // when
        val requirements = Requirements.of(contract)

        // then
        assertThat(requirements.first { it.identifier == "mapping.collection" }.pointer).isEqualTo("/mappings/0/source")
        assertThat(requirements.filter { it.strategy }.map { it.notation })
            .containsExactly("mode: sse", "transport: sse")
    }

    /**
     * Returns the model of [file], also for an invalid contract.
     *
     * Returns null when the file cannot be read or does not match the contract schema, so no model can be built.
     */
    private fun modelOf(file: Path): Contract? {
        val document = (ContractFiles.read(file) as? Outcome.Ok)?.value ?: return null
        if (ContractSchema.checkContract(document).isNotEmpty()) {
            return null
        }

        return (ContractValidator.model(document) as Outcome.Ok).value
    }

    /** Returns the model of the Shipment example. */
    private fun shipmentModel(): Contract =
        requireNotNull(modelOf(SHIPMENT.resolve("shipment.rialto.yaml"))) { "The Shipment example has no model" }

    /**
     * One row of the capability table of a profile, for one capability.
     *
     * @property prerequisites what the capability needs, each as its alternatives: `a or b` needs one of the two
     */
    private data class Row(
        val identifier: String,
        val prerequisites: List<List<String>>,
        val requirements: List<String>,
    )

    private companion object {
        const val LINE = "# capabilities: "
        val SPEC: Path = resourcePath("/rialto-spec")
        val CONTRACTS: Path = SPEC.resolve("examples/contracts")
        val SHIPMENT: Path = resourcePath("/shipment")

        /** Returns the prerequisites in [cell], such as `domain.shape` or `rest.client or rest.server`. */
        private fun prerequisitesOf(cell: String): List<List<String>> =
            cell
                .split(',')
                .map { part -> part.split(" or ").map { it.trim() }.filter { it != "—" } }
                .filter { it.isNotEmpty() }

        /** The test contracts, which are single files and roots of contracts over several files. */
        val TEST_CONTRACTS: List<Path> =
            listOf("valid", "invalid")
                .flatMap { kind ->
                    CONTRACTS.resolve(kind).listDirectoryEntries().mapNotNull { path ->
                        when {
                            path.isDirectory() -> path.resolve("contract.rialto.yaml").takeIf { it.exists() }
                            path.name.endsWith(".yaml") -> path
                            else -> null
                        }
                    }
                }.sorted()

        /** The capability table of each profile in `spec/profiles`, paired with the prefix of its requirements. */
        val TABLES: Map<String, Pair<String, List<Row>>> =
            SPEC.resolve("spec/profiles").listDirectoryEntries("*.md").associate { file ->
                val text = file.readText()
                val prefix =
                    requireNotNull(Regex("Requirements use the prefix ([A-Z]+)").find(text)) {
                        "$file does not name the prefix of its requirements"
                    }.groupValues[1]
                val rows =
                    text
                        .substringAfter("## Capabilities")
                        .substringBefore("\n## ")
                        .lines()
                        .filter { it.startsWith("| `") }
                        .map { line ->
                            val cells = line.trim('|').split('|').map { it.trim() }
                            Row(
                                identifier = cells[0].trim('`'),
                                prerequisites = prerequisitesOf(cells[2]),
                                requirements = cells[3].split(',').map { it.trim() },
                            )
                        }

                file.name.removeSuffix(".md") to (prefix to rows)
            }

        /** What the Shipment example needs. It uses every profile, and most profiles have no test contracts yet. */
        const val SHIPMENT_REQUIREMENTS = """
            mapping.direction.reverse at /mappings/0/direction
            mapping.enum at /mappings/2/properties/state/members
            mapping.custom at /mappings/2/properties/priority/custom
            mapping.converter.external at /mappings/2/properties/createdAt/converter
            mapping.collection.set at /mappings/2/properties/serviceCodes/onDuplicate
            mapping.wrapper at /mappings/2/target
            mapping.nested at /mappings/2/target
            mapping.collection at /mappings/2/target
            mapping.union at /mappings/2/target
            mapping.partial at /mappings/6/target
            domain.value-object at /types/ShipmentId
            domain.entity at /types/ShipmentLine
            domain.relationship at /types/Shipment/properties/lines/relation
            domain.projection at /types/ShipmentSummary
            domain.union at /types/Recipient
            domain.shape at /shapes/CreateShipment
            domain.value-provider at /shapes/CreateShipment/properties/id/provider
            domain.shape.partial at /shapes/PatchShipmentNote
            lifecycle.create at /shapes/CreateShipment/command
            lifecycle.update.merge-patch at /shapes/PatchShipmentNote/strategy
            lifecycle.update.replace at /shapes/ReplaceCarrier/strategy
            lifecycle.idempotency at /operations/createShipment/idempotency
            lifecycle.delete at /operations/deleteShipment/lifecycle
            lifecycle.transition at /operations/deleteShipment/from
            lifecycle.transition.delete at /operations/deleteShipment/from
            lifecycle.transition.select at /operations/decideShipment/transition
            lifecycle.batch at /operations/createShipments/batch
            lifecycle.link at /operations/addShipmentTag/link
            lifecycle.restore at /operations/restoreCarrier/lifecycle
            lifecycle.transition.sets at /types/Shipment/transitions/rules/approve/sets
            lifecycle.immutable at /types/Shipment/properties/recipient/immutable
            persistence.read at /storage/Shipment
            persistence.reference at /storage/Shipment/columns/warehouse
            persistence.computed.count at /storage/Shipment/computed
            persistence.managed-link at /storage/Shipment/links
            persistence.order.position at /storage/Shipment/children/lines/order
            persistence.order.data at /storage/Shipment/links/tags/orderBy
            persistence.owned-child at /storage/Shipment/children/lines
            persistence.reconcile.identity at /storage/Shipment/children/lines/reconcile
            persistence.reconcile.replace-all at /storage/Shipment/children/packages/reconcile
            persistence.atomic-multi-write at /storage/Shipment
            persistence.optimistic-concurrency at /storage/Shipment/version
            persistence.retry at /storage/Shipment/retry
            persistence.delete.physical at /storage/Shipment/delete
            persistence.delete.soft at /storage/Carrier/delete
            persistence.composite-key at /types/CarrierRate/identity
            persistence.union at /storage/HandlingUnit/union
            persistence.blob at /storage/DeliveryProof/blobs
            persistence.insert at /shapes/CreateShipment
            persistence.partial-update at /shapes/PatchShipmentNote/strategy
            errors.server [server] at /errors
            errors.client [client] at /errors
            errors.batch [server] at /operations/createShipments/batch
            errors.view [view] at /views
            auth.server [server] at /auth
            auth.server.api-key [server] at /auth/apiKeys/warehouseKey
            auth.client.authorization-code [client] at /auth/clients/web/flow
            auth.client.client-credentials [client] at /auth/clients/warehouseSync/flow
            auth.view [view] at /views
            events.publish [server] at /operations/cancelShipment/emits
            events.consume [server] at /subscriptions/notifyWarehouse
            events.mode.binary [server] at /events/ShipmentCancelled/mode
            events.mode.structured [server] at /events/ShipmentApproved/mode
            events.stream.sse at /streams/shipmentUpdates/transport
            events.stream.websocket at /streams/shipmentSocket/transport
            versioning.multi-source at /sources
            versioning.deprecation at /operations/patchShipmentNote/deprecated
            query.filter.rsql at /operations/listShipments/list/filter/encoding
            query.sort.colon at /operations/listShipments/list/sort/encoding
            query.pagination.cursor at /operations/listShipments/list/pagination/strategy
            query.count.operation at /operations/listShipments/list/count/strategy
            query.sort.jsonapi at /operations/listCarriers/list/sort/encoding
            query.pagination.offset at /operations/listCarriers/list/pagination/strategy
            query.count.inline at /operations/listCarriers/list/count/strategy
            rest.model at /operations/listShipments/rest
            rest.client [client] at /operations/listShipments/rest
            rest.server [server] at /operations/listShipments/rest
            rest.concurrency at /operations/deleteShipment/precondition
            rest.conditional-read at /operations/getShipment/conditional
            rest.binary at /operations/uploadDeliveryProof/rest
            presentation.navigation.menu [view] at /navigation
            presentation.navigation [view] at /views/ShipmentList/route
            presentation.list [view] at /views/ShipmentList/list
            presentation.link [view] at /views/ShipmentList/list/open
            presentation.live [view] at /views/ShipmentList/refreshOn
            presentation.read-view [view] at /views/ShipmentDetail/load
            presentation.tabs [view] at /views/ShipmentDetail/tabs
            presentation.form [view] at /views/ShipmentDetail/fields/note/edit
            presentation.versioned-edit [view] at /views/ShipmentDetail/fields/note/edit
            presentation.partial-edit [view] at /views/ShipmentDetail/fields/note/partial
            presentation.custom-field [view] at /views/ShipmentDetail/fields/note/component
            presentation.options [view] at /views/ShipmentDetail/fields/warehouse/options
            presentation.action [view] at /views/ShipmentDetail/actions/approve
            presentation.action.values [view] at /views/ShipmentDetail/actions/reject/values
            presentation.slot [view] at /views/ShipmentDetail/slots
            presentation.file [view] at /views/ShipmentProof/submit
            presentation.list.unpaged [view] at /views/ShipmentLines/list/operation
            presentation.list.action [view] at /views/ShipmentLines/list/actions/remove
            pagination: cursor at /operations/listShipments/list/pagination/strategy
            filter: rsql at /operations/listShipments/list/filter/encoding
            sort: colon at /operations/listShipments/list/sort/encoding
            pagination: offset at /operations/listCarriers/list/pagination/strategy
            sort: jsonapi at /operations/listCarriers/list/sort/encoding
            update: merge-patch at /shapes/PatchShipmentNote/strategy
            update: replace at /shapes/ReplaceCarrier/strategy
            identify: member at /errors/identify
            location: pointer at /errors/wire/locationFormat
            mode: structured at /events/ShipmentApproved/mode
            mode: binary at /events/ShipmentCancelled/mode
            transport: sse at /streams/shipmentUpdates/transport
            transport: websocket at /streams/shipmentSocket/transport
        """

        /** A contract that uses the capabilities no test contract covers, alongside elements that use none. */
        const val FULL = """
types:
  Doc: {kind: value, properties: {file: {type: binary}}}
  Tag: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
  Thing:
    kind: entity
    identity: [id]
    properties:
      id: {type: uuid}
      tags: {type: list<Tag>}
      ref: {type: Tag}
      owned: {type: Tag, relation: owned}
      odd: {type: 'list<'}
      other: {type: Nope}
      view: {type: ThingView}
  ThingView: {kind: projection, source: Thing, properties: [id]}
  Code: {kind: value, wraps: string}
operations:
  listThings:
    output: list<Thing>
    list:
      fields: {}
      pagination: {strategy: offset, limit: {default: 1, max: 2}}
      count: {strategy: none}
  pagedThings:
    output: list<Thing>
    list: {fields: {}, pagination: {strategy: offset, limit: {default: 1, max: 2}}}
  allThings: {output: list<Thing>}
  getThing: {output: Thing}
  upload: {input: Doc, batch: {atomic: true, wire: {}}}
  plain: {input: Thing}
  act: {principals: [user]}
  decide: {policy: seam}
  mine: {subject: {type: Thing, by: actor}}
  theirs: {subject: Thing}
  create: {lifecycle: create, transition: Thing.open, emits: [Missing]}
  change: {transition: Thing.open}
auth:
  providers: {p: {issuer: x, verification: introspection}}
  apiKeys: {k: {scheme: s, lookup: l}}
views:
  Things:
    load: allThings
    list:
      operation: allThings
      columns: [tags.id, id, nope]
      where: [{field: id, operator: eq, value: x}]
      actions:
        a: {operation: act, visibleWhen: {x: 1}}
        b: {operation: act, enabledWhen: {x: 1}}
        c: {operation: act}
  Paged: {list: {operation: pagedThings}}
  Gone: {list: {operation: missing, columns: [id]}}
  One: {list: {operation: getThing}}
  Detail:
    load: getThing
    replaceable: true
    submit: upload
    fields:
      a: {visibleWhen: {x: 1}}
      b: {enabledWhen: {x: 1}}
  Plain: {submit: plain}
  Act: {submit: act}
  Nowhere: {submit: missing}
shapes:
  CreateThing:
    source: Thing
    command: create
    properties:
      tags: {role: caller, as: [identity, command]}
      ref: {role: actor, via: seam}
      owned: {role: actor}
  OfUnknown: {source: Nope, properties: {}}
storage:
  Thing:
    table: db#thing
    columns:
      id: id
      tags: {join: [{column: a, table: db#b}], key: k}
      ref: {join: ref_id, table: db#tag, key: id}
      owned: {join: owned_id, table: db#tag, key: id}
      other: {join: other_id, table: db#tag, key: id}
      ghost: {join: ghost_id, table: db#tag, key: id}
    links: {tags: {table: db#t, ownerKey: o, targetKey: t, onDelete: cascade}}
  Tag: {table: db#tag, columns: {id: id}}
mappings:
  - {source: Thing, target: OfUnknown, direction: toTarget}
  - {source: Code, target: ThingView, direction: toTarget}
"""

        /** A contract that uses almost nothing. It has auth without views, and a shape of an unknown type. */
        const val SMALL = "auth: {providers: {p: {issuer: x}}}\nviews: {}\nshapes: {S: {source: Nope, properties: {}}}"
    }
}
