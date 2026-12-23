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

package dev.buijs.rialto.core.api.capabilities

import dev.buijs.rialto.core.api.ContractFiles
import dev.buijs.rialto.core.api.ContractValidator
import dev.buijs.rialto.core.api.diagnostics.Outcome
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.profiles.format.contractOf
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
                assertThat(identifiers).describedAs(row.identifier).containsAll(row.prerequisites)
                assertThat(row.requirements).describedAs(row.identifier).allMatch {
                    Regex("$prefix\\d+\\.\\d+").matches(it)
                }
            }
        }
    }

    @Test
    fun `every capability detected of a profile with a table is in that table`() {
        // given
        val models = TEST_CONTRACTS.mapNotNull(::modelOf) + modelOf(SHIPMENT.resolve("shipment.rialto.yaml"))!!

        // when
        val detected = models.flatMap { Requirements.of(it) }.filter { !it.strategy && it.profile in TABLES }

        // then
        assertThat(detected.map { it.profile }).contains("domain", "mapping")
        detected.forEach { requirement ->
            val identifiers = TABLES.getValue(requirement.profile).second.map { it.identifier }
            assertThat(identifiers).describedAs(requirement.pointer).contains(requirement.identifier)
        }
    }

    @Test
    fun `every capability detected comes with its prerequisites`() {
        // given
        val prerequisites = TABLES.values.flatMap { it.second }.associate { it.identifier to it.prerequisites }
        val models = TEST_CONTRACTS.mapNotNull(::modelOf) + modelOf(SHIPMENT.resolve("shipment.rialto.yaml"))!!

        // expect
        models.forEach { contract ->
            val detected = Requirements.of(contract).map { it.identifier }
            detected.forEach { identifier ->
                assertThat(detected).describedAs(identifier).containsAll(prerequisites[identifier].orEmpty())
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

    /** One row of the capability table of a profile, for one capability. */
    private data class Row(
        val identifier: String,
        val prerequisites: List<String>,
        val requirements: List<String>,
    )

    private companion object {
        const val LINE = "# capabilities: "
        val SPEC: Path = Path.of(RequirementsTest::class.java.getResource("/rialto-spec")!!.toURI())
        val CONTRACTS: Path = SPEC.resolve("examples/contracts")
        val SHIPMENT: Path = Path.of(RequirementsTest::class.java.getResource("/shipment")!!.toURI())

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
                val prefix = Regex("Requirements use the prefix ([A-Z]+)").find(text)!!.groupValues[1]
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
                                prerequisites = Regex("[a-z][a-z0-9.-]+").findAll(cells[2]).map { it.value }.toList(),
                                requirements = cells[3].split(',').map { it.trim() },
                            )
                        }

                file.name.removeSuffix(".md") to (prefix to rows)
            }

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
