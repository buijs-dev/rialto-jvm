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

import dev.buijs.rialto.core.validation.InlineContract
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The parameters of an operation (R1.5) and its plain list (R2.7). */
class RestChecksTest {
    @TempDir
    lateinit var work: Path

    private val contract by lazy { InlineContract(work, RestCases.FILES) }

    // R1.5, P015 -----------------------------------------------------------------------------------------------------

    @TestFactory
    fun `every path and query parameter is mapped, other parameters are not (R1_5b)`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                operation("clubs~1{clubId}/get", "output: Club, parameters: {clubId: id}") to emptyList(),
                operation("clubs~1{clubId}/get", "output: Club") to listOf("$P015/parameters"),
                operation("clubs~1suggestions/get", "input: Search") to
                    listOf("$P015/parameters", "$P015/parameters"),
                // A parameter without a name, and one without a place, are no parameters.
                operation("broken/get", "output: Club") to emptyList(),
                // A local operation has no parameters of an API to map.
                local("output: Club, parameters: {clubId: nothing}") to emptyList(),
            ),
        )

    @TestFactory
    fun `a key is a path or query parameter of one of the sources (R1_5c)`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                operation("clubs~1{clubId}/get", "output: Club, parameters: {clubId: id, other: id}") to
                    listOf("$P015/parameters/other"),
                operation("clubs~1{clubId}/get", "output: Club, parameters: {clubId: id, trace: id}") to
                    listOf("$P015/parameters/trace"),
                // The old version of the API has no parameter tags.
                versions("input: Search, parameters: {q: name, tags: tags}") to emptyList(),
                versions("input: Search, parameters: {q: name, tags: tags, other: name}") to
                    listOf("$P015/parameters/other"),
            ),
        )

    @TestFactory
    fun `a value is a property of a type that the operation names (R1_5d)`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                operation("clubs~1{clubId}/get", "output: Club, parameters: {clubId: nothing}") to
                    listOf("$P015/parameters/clubId"),
                operation("clubs~1{clubId}/get", "parameters: {clubId: id}") to listOf("$P015/parameters/clubId"),
                operation("clubs~1{clubId}/get", "input: Lookup, parameters: {clubId: club.id}") to emptyList(),
                operation("clubs~1{clubId}/get", "output: list<Club>, maxItems: 3, parameters: {clubId: nothing}") to
                    listOf("$P015/parameters/clubId", "RIALTO-P033 /operations/o/output"),
                // Every property of the source of a shape counts, also one that the shape does not select.
                operation("clubs~1{clubId}/get", "input: RenameClub, parameters: {clubId: id}") to emptyList(),
                operation("clubs~1{clubId}/get", "transition: Club.close, parameters: {clubId: id}") to emptyList(),
                operation("clubs~1{clubId}/get", "link: {to: Club.members, action: add}, parameters: {clubId: id}") to
                    emptyList(),
                // With a subject, a path parameter maps to the subject only, and a query parameter to any type.
                operation(
                    "clubs~1{clubId}~1lines/get",
                    "subject: Club, input: Search, parameters: {clubId: id, q: name}",
                ) to
                    emptyList(),
                operation(
                    "clubs~1{clubId}~1lines/get",
                    "subject: Club, input: Line, parameters: {clubId: id, q: label}",
                ) to
                    emptyList(),
                operation(
                    "clubs~1{clubId}~1lines/get",
                    "subject: Club, input: Line, parameters: {clubId: lineId, q: label}",
                ) to
                    listOf("$P015/parameters/clubId"),
            ),
        )

    @TestFactory
    fun `a path through a list ends at the identity of its element (R1_5e)`(): List<DynamicTest> =
        contract.cases(
            listOf(
                "lines.lineId" to true,
                "lines.label" to false,
                "members.id" to true,
                // A property of something in the element is not the identity of the element.
                "lines.place.code" to false,
                // The elements of a list of value objects have no identity.
                "places.code" to false,
                // The variants of a union of entities share their identity, and it is the last list that counts.
                "guests.id" to true,
                "groups.lines.lineId" to true,
                // A path that goes through no list ends anywhere.
                "home.code" to true,
                "id" to true,
            ).associate { (path, valid) ->
                operation("lines~1{lineId}/get", "output: Club, parameters: {lineId: $path}") to
                    (if (valid) emptyList() else listOf("$P015/parameters/lineId"))
            },
        )

    @TestFactory
    fun `the types of a parameter and its property correspond (R1_5f)`(): List<DynamicTest> =
        contract.cases(
            listOf(
                "id" to true,
                "name" to true,
                "size" to false,
                "founded" to false,
                // A reference is sent as its identity.
                "owner" to true,
                "level" to false,
            ).associate { (path, valid) ->
                operation("clubs~1{clubId}/get", "output: Club, parameters: {clubId: $path}") to
                    (if (valid) emptyList() else listOf("$P015/parameters/clubId"))
            } +
                mapOf(
                    // A list as query parameter maps to a list, and not to one value.
                    operation("clubs~1suggestions/get", "input: Search, parameters: {q: name, tags: tags}") to
                        emptyList(),
                    operation("clubs~1suggestions/get", "input: Search, parameters: {q: name, tags: name}") to
                        listOf("$P015/parameters/tags"),
                    // JSON content has a schema too, and other content is not compared.
                    operation("content/get", "output: Club, parameters: {filter: id}") to emptyList(),
                    operation("content/get", "output: Club, parameters: {filter: size}") to
                        listOf("$P015/parameters/filter"),
                    operation("plain/get", "output: Club, parameters: {filter: size}") to emptyList(),
                    // One entry is for the parameter in the path and the one in the query.
                    operation("twice~1{id}/get", "output: Club, parameters: {id: name}") to
                        listOf("$P015/parameters/id"),
                    // The parameter of the operation replaces the one of the path item.
                    operation("replaced~1{clubId}/get", "output: Club, parameters: {clubId: size}") to emptyList(),
                ),
        )

    @TestFactory
    fun `the first type that has the property counts, in a fixed order (R1_5d)`(): List<DynamicTest> {
        // The name of an Amount is an integer, which does not correspond to the text of the parameter q.
        fun query(keys: String) = operation("clubs~1{clubId}~1lines/get", "$keys, parameters: {clubId: id, q: name}")
        return contract.cases(
            mapOf(
                query("subject: Club, input: Amount") to listOf("$P015/parameters/q"),
                query("subject: Club, input: Line, output: Amount") to emptyList(),
                query("input: Club, output: Amount") to emptyList(),
            ),
        )
    }

    @TestFactory
    fun `the parameters give the whole identity of an element (R1_5e)`(): List<DynamicTest> {
        fun rates(
            keys: String,
            parameters: String,
        ) = operation("rates~1{carrier}/get", "$keys, parameters: {$parameters}")

        val both = "carrier: rates.carrier, zone: rates.zone"
        val rest = "rest: {api: 'api#/paths/~1rates~1{carrier}/get', v1: 'v1#/paths/~1rates~1{carrier}/get'}"
        return contract.cases(
            mapOf(
                rates("output: Club", both) to emptyList(),
                rates("output: Club", "carrier: rates.carrier, zone: name") to listOf("$P015/parameters/carrier"),
                // A shape has the lists of its source, so both parameters are about the same list.
                rates("subject: Club, input: RenameClub", both) to emptyList(),
                // The rates of the input are not those of the subject.
                rates("subject: Club, input: Offer", both) to
                    listOf("$P015/parameters/carrier", "$P015/parameters/zone"),
                rates("output: Club", "carrier: rates.carrier, zone: nothing") to
                    listOf("$P015/parameters/carrier", "$P015/parameters/zone"),
                // The old version has no parameter for the zone.
                RestCases.contract("o: {$rest, output: Club, parameters: {$both}}") to
                    listOf("$P015/parameters/carrier"),
            ),
        )
    }

    @Test
    fun `a property without a known form is not compared (R1_5f)`() {
        // when
        val found =
            contract.findings(
                operation(
                    place = "clubs~1{clubId}/get",
                    keys = "output: Lost, parameters: {clubId: lost}",
                    type =
                        "Lost: {kind: entity, identity: [no], " +
                            "properties: {lost: {type: Lost, relation: reference}}}",
                ),
            )

        // then
        assertThat(found).containsExactly("RIALTO-P001 /types/Lost/identity/0")
    }

    @TestFactory
    fun `the parameters of the wire of a list are not mapped, also in the operation that counts it (R1_5a)`():
        List<DynamicTest> {
        fun list(count: String = "") =
            "l: {rest: 'api#/paths/~1pages/get', output: Club, parameters: {q: name}, list: {fields: {id: {}}, $count" +
                "pagination: {strategy: offset, limit: {default: 1, max: 2}}, " +
                "wire: {parameters: {limit: limit, offset: offset}, response: {items: /items}}}}"

        val counts = "count: {strategy: operation, operation: o, response: /count}, "
        val count = "output: Club, parameters: {q: name}"
        return contract.cases(
            mapOf(
                RestCases.contract(list()) to emptyList(),
                operation("pages/get", count, more = list(counts)) to emptyList(),
                // Without a wire, nothing says what the other parameters are for.
                operation(
                    place = "pages/get",
                    keys =
                        "$count, list: {fields: {id: {}}, " +
                            "pagination: {strategy: offset, limit: {default: 1, max: 2}}}",
                ) to listOf("$P015/parameters", "$P015/parameters"),
                // A list that this operation does not count makes no difference.
                operation("pages/get", count, more = list(counts.replace("operation: o", "operation: l"))) to
                    listOf("$P015/parameters", "$P015/parameters"),
                operation("pages/get", count, more = list()) to listOf("$P015/parameters", "$P015/parameters"),
            ),
        )
    }

    @Test
    fun `a finding says what is wrong with a parameter`() {
        // when
        val messages =
            listOf("", "parameters: {clubId: id, x: id}", "parameters: {clubId: x}", "parameters: {clubId: size}")
                .flatMap { contract.messages(operation("clubs~1{clubId}/get", "output: Club, $it")) } +
                contract.messages(operation("clubs~1{clubId}/get", "parameters: {clubId: id}"))

        // then
        assertThat(messages).containsExactly(
            "Parameter 'clubId' of api#/paths/~1clubs~1{clubId}/get is not mapped",
            "'x' is no path or query parameter of api#/paths/~1clubs~1{clubId}/get",
            "'x' is not a property of Club",
            "The parameter is a string schema with format uuid and 'size' is int32, so they do not correspond",
            "'id' belongs to no type, because the operation names none",
        )
    }

    @TestFactory
    fun `a shared parameter of a path item has a ref that leads to a parameter (K1_12)`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                operation("dangling/get", "output: Club") to listOf("RIALTO-S002 /operations/o/rest"),
                operation("external/get", "output: Club") to listOf("RIALTO-S006 /operations/o/rest"),
                // References that go round in a circle lead to no parameter.
                operation("circle/get", "output: Club") to emptyList(),
            ),
        )

    // R2.7, P033 -----------------------------------------------------------------------------------------------------

    @TestFactory
    fun `a plain list declares how long it can get, and only a plain list does (R2_7a)`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                local("output: list<Club>, maxItems: 3") to emptyList(),
                local("output: list<Club>") to listOf("$P033/output"),
                local("output: Club, maxItems: 3") to listOf("$P033/maxItems"),
                local("maxItems: 3") to listOf("$P033/maxItems"),
            ),
        )

    @TestFactory
    fun `a plain list is not a list with pages (R2_7b)`(): List<DynamicTest> {
        val pages = "list: {fields: {id: {}}, pagination: {strategy: offset, limit: {default: 1, max: 2}}}"
        return contract.cases(
            mapOf(
                local("output: list<Club>, maxItems: 3, $pages") to listOf("$P033/list"),
                local("output: Club, $pages") to emptyList(),
            ),
        )
    }

    @TestFactory
    fun `each success response is a JSON array of the type (R2_7c)`(): List<DynamicTest> =
        contract.cases(
            listOf(
                Triple("clubs", "Club", true),
                Triple("json-suffix", "Club", true),
                Triple("nullable", "Club", true),
                Triple("clubs", "Level", false),
                Triple("levels", "Level", true),
                Triple("levels", "ClubId", true),
                Triple("numbers", "ClubId", false),
                Triple("numbers", "Club", false),
                Triple("clubs", "RenameClub", true),
                Triple("clubs", "Guest", true),
                // No array, no items, and no JSON body at all.
                Triple("object", "Club", false),
                Triple("no-type", "Club", false),
                Triple("no-items", "Club", false),
                Triple("text", "Club", false),
                Triple("lines-of-json", "Club", false),
                Triple("no-schema", "Club", false),
                Triple("only-errors", "Club", false),
                Triple("no-responses", "Club", false),
                // A response without a body, next to the array.
                Triple("or-nothing", "Club", false),
                // One of the two bodies is no array.
                Triple("mixed", "Club", false),
            ).associate { (path, type, valid) ->
                operation("lists~1$path/get", "output: list<$type>, maxItems: 3") to
                    (if (valid) emptyList() else listOf("$P033/output"))
            },
        )

    @TestFactory
    fun `a plain list is not longer than the array of the API (R2_7d)`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                operation("lists~1at-most-five/get", "output: list<Club>, maxItems: 4") to emptyList(),
                operation("lists~1at-most-five/get", "output: list<Club>, maxItems: 5") to emptyList(),
                operation("lists~1at-most-five/get", "output: list<Club>, maxItems: 6") to listOf("$P033/maxItems"),
                // Without maxItems there is nothing to compare.
                operation("lists~1at-most-five/get", "output: list<Club>") to listOf("$P033/output"),
            ),
        )

    @TestFactory
    fun `the items are the schema that a mapping pairs with the type (R2_7c)`(): List<DynamicTest> {
        fun mapped(
            schema: String,
            path: String = "clubs",
            source: String = "api",
            toContract: Boolean = false,
        ): String {
            val external = "$source#/components/schemas/$schema"
            val sides = if (toContract) "source: '$external', target: Tag" else "source: Tag, target: '$external'"
            return operation(
                place = "lists~1$path/get",
                keys = "output: list<Tag>, maxItems: 3",
                mapping = "{$sides, direction: toTarget, properties: {id: {source: id}}}",
            )
        }

        return contract.cases(
            mapOf(
                mapped("Club") to emptyList(),
                mapped("Club", toContract = true) to emptyList(),
                // An alias is a $ref to the schema, on either side.
                mapped("ClubAlias") to emptyList(),
                mapped("Club", path = "aliases") to emptyList(),
                mapped("Tag") to listOf("$P033/output"),
                // A mapping with another source, or between two types of the contract, says nothing about this API.
                mapped("Tag", source = "v1") to emptyList(),
                operation(
                    place = "lists~1clubs/get",
                    keys = "output: list<Tag>, maxItems: 3",
                    mapping = "{source: Tag, target: Mark, direction: toTarget, properties: {id: {source: id}}}",
                ) to emptyList(),
            ),
        )
    }

    /** Returns a contract whose operation `o` refers to the operation of the API at [place] and has the other [keys]. */
    private fun operation(
        place: String,
        keys: String,
        type: String = "",
        mapping: String = "",
        more: String = "",
    ) = RestCases.contract("o: {rest: 'api#/paths/~1$place', $keys}", more, type = type, mapping = mapping)

    /** Returns a contract whose operation `o` is in two versions of the API. */
    private fun versions(keys: String) =
        RestCases.contract(
            "o: {rest: {api: 'api#/paths/~1clubs~1suggestions/get', v1: 'v1#/paths/~1clubs~1suggestions/get'}, $keys}",
        )

    /** Returns a contract whose operation `o` is not in an API. */
    private fun local(keys: String) = RestCases.contract("o: {$keys}")

    private companion object {
        const val P015 = "RIALTO-P015 /operations/o"
        const val P033 = "RIALTO-P033 /operations/o"
    }
}
