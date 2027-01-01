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

package dev.buijs.rialto.core.profiles.domain

import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.document.existing
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.profiles.format.contractOf
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import tools.jackson.databind.JsonNode
import java.nio.file.Path

/**
 * Tests whether [DomainDefaults] accepts a default only when it fits the type and constraints of its property (D3.1).
 */
class DomainDefaultsTest {
    private val values = DomainDefaults(contract = contractOf(sections = TYPES))

    @TestFactory
    fun `a default fits its type and constraints, or the finding says why not`() =
        CASES.map { (case, expected) ->
            val (type, constraints, json) = case
            DynamicTest.dynamicTest("$type$constraints: $json") {
                // when
                val misfit = values.misfit(default(json), property(type, constraints))

                // then
                assertThat(misfit).isEqualTo(expected)
            }
        }

    /** Reads the default [json] in the same way as a contract, so that a number keeps its exact value. */
    private fun default(json: String): JsonNode =
        LocatedDocument.parse(file = Path.of("contract.json"), text = "{\"default\": $json}").existing("/default")

    /**
     * Returns a property of [type] with the [constraints].
     *
     * @param constraints the constraints in YAML, each with a comma before it, such as `, minimum: 1`
     */
    private fun property(
        type: String,
        constraints: String = "",
    ): Property =
        ContractMapper.json.treeToValue(
            LocatedDocument.parse(file = Path.of("contract.yaml"), text = "{type: '$type'$constraints}").root,
            Property::class.java,
        )

    private companion object {
        /** The types the cases use. */
        const val TYPES = """
            types:
              Status: {kind: enum, members: [open, closed]}
              Code: {kind: value, wraps: int32}
              Price: {kind: value, wraps: 'decimal(5,2)'}
              Open: {kind: enum, extensible: true, members: [known]}
              Point: {kind: value, properties: {x: {type: int32}, label: {type: string, nullable: true}}}
              Thing: {kind: entity, identity: [id], properties: {id: {type: uuid}, owner: {type: Thing, relation: reference, nullable: true}}}
              Labelled: {kind: entity, identity: [id], properties: {id: {type: uuid}, note: {type: string, default: {value: x, phase: decode}}}}
              Shape: {kind: union, discriminator: kind, variants: {point: Point, thing: Thing}}
              PointView: {kind: projection, source: Point, properties: [x]}
              Circle: {kind: projection, source: Round, properties: [a]}
              Round: {kind: projection, source: Circle, properties: [a]}
              ThingId: {kind: value, wraps: uuid}
              Pair: {kind: entity, identity: [a, b], properties: {a: {type: int32}, b: {type: string}, note: {type: string}}}
              Party: {kind: union, discriminator: kind, variants: {thing: Thing, labelled: Labelled}}
              Keyless: {kind: entity, identity: [nope], properties: {x: {type: int32}}}
              Person: {kind: entity, identity: [bsn], properties: {bsn: {type: string, maxLength: 3}, name: {type: string}}}
              Firm: {kind: entity, identity: [kvk], properties: {kvk: {type: string, minLength: 5}, name: {type: string}}}
              Client: {kind: union, discriminator: kind, variants: {person: Person, firm: Firm}}
              Couple: {kind: entity, identity: [x, y], properties: {x: {type: int32}, y: {type: string}}}
              Duo: {kind: union, discriminator: kind, variants: {pair: Pair, couple: Couple}}
              Points: {kind: union, discriminator: kind, variants: {point: Point}}
              Self: {kind: entity, identity: [self], properties: {self: {type: Self, relation: reference}}}
              Selfish: {kind: entity, identity: [self], properties: {self: {type: Self, relation: reference}}}
              Holder: {kind: value, properties: {thing: {type: Thing, relation: reference}, id: {type: ThingId, relation: reference, nullable: true}}}
            """

        /** The constraint that makes a property refer to its type instead of holding a value of it. */
        private const val REFERENCE = ", relation: reference"

        /** Two identities, as JSON. */
        private const val ID = "\"1b4e28ba-2fa1-11d2-883f-0016d3cca427\""
        private const val OTHER_ID = "\"2b4e28ba-2fa1-11d2-883f-0016d3cca427\""

        /** A variant of the union `Client`. */
        private const val PERSON = "{\"kind\": \"person\", \"bsn\": \"123\", \"name\": \"a\"}"

        /** Two entities with the same identity and different notes. */
        private const val SAME_IDENTITY =
            "[{\"id\": \"1b4e28ba-2fa1-11d2-883f-0016d3cca427\", \"note\": \"a\"}, " +
                "{\"id\": \"1b4e28ba-2fa1-11d2-883f-0016d3cca427\", \"note\": \"b\"}]"

        /**
         * The cases, each with the reason why the default does not fit, or null when it fits.
         *
         * A case holds the type, its constraints and the default in JSON.
         */
        val CASES =
            listOf(
                Triple("string", ", nullable: true", "null") to null,
                Triple("string", "", "null") to "null, but the property is not nullable",
                Triple("boolean", "", "true") to null,
                Triple("boolean", "", "1") to "1 is not a boolean",
                Triple("int32", "", "2147483648") to "2147483648 is not an int32",
                Triple("int64", "", "2147483648") to null,
                Triple("int64", "", "1.5") to "1.5 is not an int64",
                // An integer as JSON Schema has it: a number without a fraction, however it is written.
                Triple("int32", "", "1.0") to null,
                Triple("int32", "", "1e2") to null,
                Triple("int32", "", "2147483647.0") to null,
                Triple("int32", "", "1.1") to "1.1 is not an int32",
                Triple("int32", "", "2147483648.0") to "2147483648.0 is not an int32",
                Triple("int64", "", "-9223372036854775808.0") to null,
                Triple("int64", "", "9223372036854775808") to "9223372036854775808 is not an int64",
                Triple("float64", "", "1.5") to null,
                Triple("float64", "", "1e1000") to "the number is too large for a float64",
                Triple("float64", "", "-1e1000") to "the number is too large for a float64",
                Triple("float64", "", "1${"0".repeat(400)}") to "the number is too large for a float64",
                Triple("float64", "", "1e308") to null,
                Triple("int32", "", "1e1000") to "1E+1000 is not an int32",
                // K2.12: a plain decimal has no limit, as a number or as a string.
                Triple("decimal", "", "-1e1000") to null,
                Triple("decimal", "", "\"1e1000\"") to null,
                Triple("decimal(5,2)", "", "1e1000") to "1E+1000 is not a decimal",
                Triple("decimal(5,2)", "", "100e2147483647") to "1.00E+2147483649 is not a decimal",
                Triple("json", "", "1e1000") to null,
                Triple("uuid", "", "\"1b4e28ba-2fa1-11d2-883f-0016d3cca427\"") to null,
                Triple("uuid", "", "\"1B4E28BA-2FA1-11D2-883F-0016D3CCA427\"") to null,
                Triple("uuid", "", "\"1-1-1-1-1\"") to "'1-1-1-1-1' is not a uuid",
                Triple("uuid", "", "\"nope\"") to "'nope' is not a uuid",
                Triple("date", "", "\"2026-01-31\"") to null,
                Triple("date", "", "20260131") to "20260131 is not a date",
                Triple("localTime", "", "\"10:15:30\"") to null,
                Triple("localDateTime", "", "\"2026-01-31T10:15:30\"") to null,
                Triple("instant", "", "\"2026-01-31T10:15:30Z\"") to null,
                // K2.13: an instant is read with any offset, and written in UTC with Z.
                Triple("instant", "", "\"2026-01-31T10:15:30+01:00\"") to null,
                Triple("instant", "", "\"nope\"") to "'nope' is not an instant",
                Triple("offsetDateTime", "", "\"2026-01-31T10:15:30+01:00\"") to null,
                Triple("zonedDateTime", "", "\"2026-01-31T10:15:30+01:00[Europe/Amsterdam]\"") to null,
                // K2.13: without a zone, the zone of a zonedDateTime is its offset.
                Triple("zonedDateTime", "", "\"2026-01-31T10:15:30+01:00\"") to null,
                // K2.15: the JVM holds the time zone database, so a name it lacks, or an offset that does not fit the
                // zone, is no value, and is never corrected.
                Triple("zonedDateTime", "", "\"2026-01-31T10:15:30+05:00[Europe/Amsterdam]\"") to
                    "'2026-01-31T10:15:30+05:00[Europe/Amsterdam]' is not a zonedDateTime",
                Triple("zonedDateTime", "", "\"2026-01-31T10:15:30+01:00[Mars/Olympus]\"") to
                    "'2026-01-31T10:15:30+01:00[Mars/Olympus]' is not a zonedDateTime",
                Triple("zonedDateTime", "", "\"nope\"") to "'nope' is not a zonedDateTime",
                Triple("duration", "", "\"PT1H\"") to null,
                Triple("period", "", "\"P1D\"") to null,
                Triple("bytes", "", "\"aGk=\"") to null,
                Triple("bytes", "", "\"%%\"") to "'%%' is not a bytes",
                // K2.13 and K2.14: a year of four digits within 0001..9999, the seconds when they are not zero, and an offset
                // of hours and minutes.
                Triple("date", "", "\"0000-01-01\"") to "'0000-01-01' is not a date",
                Triple("date", "", "\"+12026-01-31\"") to "'+12026-01-31' is not a date",
                Triple("date", "", "\"2026-02-30\"") to "'2026-02-30' is not a date",
                Triple("localTime", "", "\"09:30:00.125\"") to null,
                Triple("localTime", "", "\"09:30\"") to null,
                Triple("localTime", "", "\"25:00:00\"") to "'25:00:00' is not a localTime",
                Triple("localDateTime", "", "\"2026-01-31T10:15:30.5\"") to null,
                Triple("localDateTime", "", "\"2026-01-31T10:15\"") to null,
                Triple("localDateTime", "", "\"+12026-01-31T10:15:30\"") to
                    "'+12026-01-31T10:15:30' is not a localDateTime",
                Triple("instant", "", "\"2026-01-31T10:15Z\"") to null,
                Triple("instant", "", "\"2026-01-31t10:15:30Z\"") to null,
                Triple("offsetDateTime", "", "\"2026-01-31T10:15:30Z\"") to null,
                Triple("offsetDateTime", "", "\"2026-01-31T10:15+01:00\"") to null,
                Triple("offsetDateTime", "", "\"2026-01-31T10:15:30+14:30\"") to
                    "'2026-01-31T10:15:30+14:30' is not an offsetDateTime",
                Triple("offsetDateTime", "", "\"2026-01-31T10:15:30+01:00:30\"") to
                    "'2026-01-31T10:15:30+01:00:30' is not an offsetDateTime",
                Triple("zonedDateTime", "", "\"2026-01-31T10:15+01:00[Europe/Amsterdam]\"") to null,
                Triple("zonedDateTime", "", "\"2026-01-31T09:15:30Z[Europe/London]\"") to null,
                // A period has years, months and days, and weeks are read as days (K2.13); base64 has its padding (RFC 4648).
                Triple("period", "", "\"P1Y2M10D\"") to null,
                Triple("period", "", "\"P2W\"") to null,
                Triple("period", "", "\"P1Y-2M\"") to "'P1Y-2M' is not a period",
                Triple("period", "", "\"P\"") to "'P' is not a period",
                Triple("bytes", "", "\"\"") to null,
                Triple("bytes", "", "\"aGkh\"") to null,
                Triple("bytes", "", "\"aGk\"") to "'aGk' is not a bytes",
                Triple("json", "", "{}") to null,
                Triple("binary", "", "\"x\"") to "'x' is not a binary",
                Triple("decimal", "", "\"12.345\"") to null,
                Triple("decimal(5,2)", "", "123.45") to null,
                Triple("decimal(5,2)", "", "\"123.450\"") to null,
                Triple("decimal(5,2)", "", "1.234") to "1.234 is not a decimal",
                Triple("decimal(5,2)", "", "1234.5") to "1234.5 is not a decimal",
                Triple("decimal(5,2)", "", "\"x\"") to "'x' is not a decimal",
                Triple("decimal(5,2)", "", "true") to "true is not a decimal",
                // Zero has no digits before the point.
                Triple("decimal(2,2)", "", "0") to null,
                Triple("decimal(2,2)", "", "\"0.00\"") to null,
                Triple("decimal(2,2)", "", "1") to "1 is not a decimal",
                // A decimal written as a string meets the numeric constraints too, also through a wrapper.
                Triple("decimal(5,2)", ", maximum: 10", "\"999\"") to "999 is above the maximum",
                Triple("decimal(5,2)", ", multipleOf: 2", "\"3\"") to "3 is not a multiple of 2",
                Triple("Price", ", minimum: 1", "\"0.5\"") to "0.5 is below the minimum",
                Triple("string", ", maxLength: 3, maximum: 10", "\"999\"") to null,
                Triple("Status", "", "\"open\"") to null,
                Triple("Status", "", "\"draft\"") to "'draft' is not a member of 'Status'",
                Triple("Status", "", "1") to "1 is not a member of 'Status'",
                Triple("Code", "", "7") to null,
                Triple("Code", "", "\"7\"") to "'7' is not an int32",
                Triple("Point", "", "{\"x\": 1}") to null,
                Triple("Point", "", "1") to "1 is not an object of 'Point'",
                // D3.1: the default of an enum property is one of its members, also of an extensible enum.
                Triple("Open", "", "\"known\"") to null,
                Triple("Open", "", "\"other\"") to "'other' is not a member of 'Open'",
                // A structured value fits property by property; a nullable property or one with a default may be left out.
                Triple("Point", "", "{\"x\": \"zero\"}") to "'x' of 'Point': 'zero' is not an int32",
                Triple("Point", "", "{\"x\": 1, \"y\": 2}") to "'y' is not a property of 'Point'",
                Triple("Point", "", "{}") to "'x' of 'Point' is missing",
                Triple("Point", "", "{\"x\": 1, \"label\": null}") to null,
                Triple("Labelled", "", "{\"id\": \"1b4e28ba-2fa1-11d2-883f-0016d3cca427\"}") to null,
                // A reference in a structured value is written as the identity of its target, and null only when nullable.
                Triple("Thing", "", "{\"id\": $ID, \"owner\": $ID}") to null,
                Triple("Thing", "", "{\"id\": $ID, \"owner\": null}") to null,
                Triple("Thing", "", "{\"id\": $ID, \"owner\": 1}")
                    to "'owner' of 'Thing': the identity of 'Thing': 1 is not a uuid",
                Triple("Holder", "", "{\"thing\": $ID}") to null,
                Triple("Holder", "", "{\"thing\": 42}")
                    to "'thing' of 'Holder': the identity of 'Thing': 42 is not a uuid",
                Triple("Holder", "", "{\"thing\": null}")
                    to "'thing' of 'Holder': null, but the property is not nullable",
                // A value that is the identity type of an entity (D3.9) fits as its own type.
                Triple("Holder", "", "{\"thing\": $ID, \"id\": 42}") to "'id' of 'Holder': 42 is not a uuid",
                Triple("Holder", "", "{\"thing\": $ID, \"id\": null}") to null,
                Triple("ThingId", REFERENCE, "42") to "42 is not a uuid",
                // On the property itself a reference is written the same way: not as the entity it refers to.
                Triple("Thing", REFERENCE, ID) to null,
                Triple("Thing", REFERENCE, "1") to "the identity of 'Thing': 1 is not a uuid",
                Triple("Thing", REFERENCE, "{\"id\": $ID}") to "the identity of 'Thing': {\"id\":$ID} is not a uuid",
                // An identity of several properties is an object of them, and of no other property.
                Triple("Pair", REFERENCE, "{\"a\": 1, \"b\": \"x\"}") to null,
                Triple("Pair", REFERENCE, "{\"a\": 1}") to "'b' of the identity of 'Pair' is missing",
                Triple("Pair", REFERENCE, "{\"a\": 1, \"b\": 2}") to "'b' of the identity of 'Pair': 2 is not a string",
                Triple("Pair", REFERENCE, "{\"a\": 1, \"b\": \"x\", \"note\": \"n\"}")
                    to "'note' is not a property of the identity of 'Pair'",
                Triple("Pair", REFERENCE, "1") to "1 is not an object of the identity of 'Pair'",
                // A union of entities has the identity its variants share.
                Triple("Party", REFERENCE, ID) to null,
                Triple("Party", REFERENCE, "1") to "the identity of 'Party': 1 is not a uuid",
                // They share its type, whatever each variant calls it: the identity of one of them fits.
                Triple("Client", REFERENCE, "\"123\"") to null,
                Triple("Client", REFERENCE, "\"12345\"") to null,
                Triple("Client", REFERENCE, "\"1234\"") to
                    "the identity of 'Client': '1234' is longer than maxLength",
                Triple("Client", REFERENCE, "42") to "the identity of 'Client': 42 is not a string",
                Triple("Duo", REFERENCE, "{\"a\": 1, \"b\": \"x\"}") to null,
                Triple("Duo", REFERENCE, "{\"x\": 1, \"y\": \"x\"}") to null,
                Triple("Duo", REFERENCE, "{\"a\": 1, \"y\": \"x\"}")
                    to "'y' is not a property of the identity of 'Duo'",
                // An identity that names no property, or leads back to itself (RIALTO-P001), has no value to fit; nor
                // has a reference to a union of value objects (RIALTO-P049).
                Triple("Keyless", REFERENCE, "1") to null,
                Triple("Self", REFERENCE, "1") to null,
                Triple("Selfish", REFERENCE, "1") to null,
                Triple("Points", REFERENCE, "1") to null,
                // Each element of a collection of references is an identity, and so they compare.
                Triple("list<Thing>", REFERENCE, "[$ID, $OTHER_ID]") to null,
                Triple("list<Thing>", REFERENCE, "[$ID, 1]") to "the identity of 'Thing': 1 is not a uuid",
                Triple("list<Thing>", "$REFERENCE, uniqueItems: true", "[$ID, $OTHER_ID]") to null,
                Triple("list<Thing>", "$REFERENCE, uniqueItems: true", "[$ID, $ID]") to "it has two equal items",
                Triple("set<Thing>", REFERENCE, "[$ID, $OTHER_ID]") to null,
                Triple("set<Thing>", REFERENCE, "[$ID, $ID]") to "it has two equal items",
                Triple("map<string, Thing>", REFERENCE, "{\"a\": $ID}") to null,
                Triple("map<string, Thing>", REFERENCE, "{\"a\": 1}") to "the identity of 'Thing': 1 is not a uuid",
                Triple("Thing", "", "{}") to "'id' of 'Thing' is missing",
                // A union value is one of the variant its discriminator names.
                Triple("Shape", "", "{\"kind\": \"point\", \"x\": 1}") to null,
                Triple("Shape", "", "{\"kind\": \"circle\", \"x\": 1}") to
                    "{\"kind\":\"circle\",\"x\":1} names no variant of 'Shape' in 'kind'",
                Triple("Shape", "", "{\"kind\": 1}") to "{\"kind\":1} names no variant of 'Shape' in 'kind'",
                Triple("Shape", "", "{\"kind\": \"point\"}") to "'x' of 'Point' is missing",
                Triple("Shape", "", "[]") to "[] names no variant of 'Shape' in 'kind'",
                // A projection has the properties its paths end in; one that goes round in a circle has none.
                Triple("PointView", "", "{\"x\": 1}") to null,
                Triple("PointView", "", "{\"x\": \"a\"}") to "'x' of 'PointView': 'a' is not an int32",
                Triple("Circle", "", "{}") to null,
                Triple("list<int32>", "", "[1, 2]") to null,
                Triple("list<int32>", "", "{}") to "{} is not a list",
                Triple("list<int32>", "", "[null]") to "null, but the elements are not nullable",
                Triple("list<int32?>", "", "[null]") to null,
                Triple("set<string>", "", "[\"a\", 1]") to "1 is not a string",
                // The elements of a set differ: of an entity, its identity.
                Triple("set<string>", "", "[\"a\", \"a\"]") to "it has two equal items",
                Triple("set<string>", "", "[\"a\", \"b\"]") to null,
                Triple("map<string, int32>", "", "{\"a\": 1}") to null,
                Triple("map<string, int32>", "", "[]") to "[] is not a map",
                Triple("map<string, int32>", "", "1") to "1 is not a map",
                // A key is written as its string form, and fits the key type.
                Triple("map<int32, string>", "", "{\"7\": \"a\"}") to null,
                Triple("map<int32, string>", "", "{\"07\": \"a\"}") to "the key '07' does not fit the key type",
                Triple("map<int32, string>", "", "{\"x\": \"a\"}") to "the key 'x' does not fit the key type",
                Triple("map<int64, string>", "", "{\"9223372036854775807\": \"a\"}") to null,
                Triple("map<int64, string>", "", "{\"x\": \"a\"}") to "the key 'x' does not fit the key type",
                Triple("map<uuid, string>", "", "{\"nope\": \"a\"}") to "the key 'nope' does not fit the key type",
                Triple("map<Status, string>", "", "{\"open\": \"a\"}") to null,
                Triple("map<Status, string>", "", "{\"draft\": \"a\"}") to "the key 'draft' does not fit the key type",
                Triple("map<string, int32?>", "", "{\"a\": null}") to null,
                Triple("string", ", minLength: 2", "\"a\"") to "'a' is shorter than minLength",
                Triple("string", ", maxLength: 2", "\"abc\"") to "'abc' is longer than maxLength",
                Triple("string", ", minLength: 1, maxLength: 2", "\"ab\"") to null,
                Triple("string", ", pattern: '^a'", "\"ba\"") to "'ba' does not match the pattern",
                Triple("string", ", pattern: '^a'", "\"ab\"") to null,
                // ECMA-262: \d is a digit, and a pattern matches anywhere in the text.
                Triple("string", ", pattern: '\\d{2}'", "\"a12\"") to null,
                Triple("int32", ", minimum: 2", "1") to "1 is below the minimum",
                Triple("int32", ", maximum: 2", "3") to "3 is above the maximum",
                Triple("int32", ", exclusiveMinimum: 2", "2") to "2 is not above the exclusiveMinimum",
                Triple("int32", ", exclusiveMaximum: 2", "2") to "2 is not below the exclusiveMaximum",
                Triple("int32", ", multipleOf: 2", "3") to "3 is not a multiple of 2",
                // Bounds are exact: no rounding through a binary floating point number.
                Triple("int64", ", minimum: 9007199254740993", "9007199254740992") to
                    "9007199254740992 is below the minimum",
                Triple("decimal", ", multipleOf: 0.1", "0.3") to null,
                Triple("decimal", ", multipleOf: 0.2", "0.3") to "0.3 is not a multiple of 0.2",
                Triple("decimal", ", multipleOf: 10", "0") to null,
                Triple("decimal", ", multipleOf: 10", "15") to "15 is not a multiple of 10",
                Triple("decimal", ", multipleOf: 1e1", "20") to null,
                Triple("decimal", ", multipleOf: 1e1", "-25") to "-25 is not a multiple of 1E+1",
                Triple("decimal", ", multipleOf: 10", "5") to "5 is not a multiple of 10",
                Triple("decimal", ", multipleOf: 1e2", "300") to null,
                Triple("decimal", ", multipleOf: 7", "0") to null,
                // An extreme exponent is compared without writing out its digits.
                Triple("int32", ", multipleOf: 1e-99999999", "5") to null,
                Triple("int32", ", multipleOf: 3e-99999999", "5") to "5 is not a multiple of 3E-99999999",
                Triple("int32", ", multipleOf: 1e99999999", "5") to "5 is not a multiple of 1E+99999999",
                Triple(
                    "int32",
                    ", minimum: 1, maximum: 3, exclusiveMinimum: 0, exclusiveMaximum: 4, multipleOf: 2",
                    "2",
                )
                    to null,
                Triple("list<int32>", ", minItems: 2", "[1]") to "it has fewer items than minItems",
                Triple("list<int32>", ", maxItems: 1", "[1, 2]") to "it has more items than maxItems",
                Triple("list<int32>", ", uniqueItems: true", "[1, 1]") to "it has two equal items",
                Triple("list<int32>", ", minItems: 1, maxItems: 2, uniqueItems: true", "[1, 2]") to null,
                // Two entities are equal when their identities are (D3.8).
                Triple("list<Labelled>", ", uniqueItems: true", SAME_IDENTITY) to "it has two equal items",
                Triple("list<Keyless>", ", uniqueItems: true", "[{\"x\": 1}, {\"x\": 2}]") to null,
                // So are two variants of a union of entities: the identity is all a reference to one holds.
                Triple("set<Client>", "", "[$PERSON, {\"kind\": \"person\", \"bsn\": \"123\", \"name\": \"b\"}]")
                    to "it has two equal items",
                Triple("list<Client>", ", uniqueItems: true", "[$PERSON, $PERSON]") to "it has two equal items",
                Triple("set<Client>", "", "[$PERSON, {\"kind\": \"firm\", \"kvk\": \"12345\", \"name\": \"a\"}]")
                    to null,
                Triple("set<Client?>", "", "[$PERSON, null]") to null,
                Triple("set<Points>", "", "[{\"kind\": \"point\", \"x\": 1}, {\"kind\": \"point\", \"x\": 2}]")
                    to null,
                // Two numbers are equal when their values are, however they are written, also in a set.
                Triple("list<decimal(5,2)>", ", uniqueItems: true", "[1, 1.0]") to "it has two equal items",
                Triple("list<decimal(5,2)>", ", uniqueItems: true", "[1.0, 1.00]") to "it has two equal items",
                Triple("list<float64>", ", uniqueItems: true", "[100, 1e2]") to "it has two equal items",
                Triple("list<float64>", ", uniqueItems: true", "[0, -0.0]") to "it has two equal items",
                Triple("list<float64>", ", uniqueItems: true", "[1, 1.5]") to null,
                Triple("set<float64>", "", "[1, 1.0]") to "it has two equal items",
                // Also inside an array or an object, whose members have no order.
                Triple("list<json>", ", uniqueItems: true", "[{\"a\": [1]}, {\"a\": [1.0]}]")
                    to "it has two equal items",
                Triple("list<json>", ", uniqueItems: true", "[{\"a\": 1, \"b\": 2}, {\"b\": 2, \"a\": 1}]")
                    to "it has two equal items",
                Triple("list<json>", ", uniqueItems: true", "[{\"a\": 1}, {\"a\": 2}, [1], [1, 1]]") to null,
                // A string is never a number, also where a decimal may be written as one (K2).
                Triple("list<json>", ", uniqueItems: true", "[\"1\", 1]") to null,
                Triple("list<decimal(5,2)>", ", uniqueItems: true", "[\"1\", 1]") to null,
                // Also a number beyond binary64 has its exact value.
                Triple("list<json>", ", uniqueItems: true", "[{\"a\": 1e1000}, {\"a\": 1e1000}]")
                    to "it has two equal items",
                Triple("list<json>", ", uniqueItems: true", "[{\"a\": 1e1000}, {\"a\": -1e1000}]") to null,
                Triple("Point", ", minLength: 1", "{\"x\": 1}") to null,
            )
    }
}
