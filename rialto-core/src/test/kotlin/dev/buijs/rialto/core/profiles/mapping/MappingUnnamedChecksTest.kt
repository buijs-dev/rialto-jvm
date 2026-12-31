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
package dev.buijs.rialto.core.profiles.mapping

import dev.buijs.rialto.core.validation.InlineContract
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * Tests that an entry names each property of both sides (M2.11), and covers what a path key builds (M2.10).
 *
 * Each case gives the message of every finding.
 */
class MappingUnnamedChecksTest {
    @TempDir
    lateinit var work: Path

    private val contract by lazy { InlineContract(work = work, files = mapOf("api.json" to API, "schema.sql" to SQL)) }

    @TestFactory
    fun `an equal name maps nothing, and a nullable property needs a name too`(): List<DynamicTest> =
        cases(
            "{source: Row, target: Row, direction: toTarget}" to
                listOf(
                    "Required property 'city' of Row has no coverage toTarget from Row",
                    "Property 'street' of Row is not named by the mapping to Row",
                    "Property 'city' of Row is not named by the mapping to Row",
                    "Property 'street' of Row is not named by the mapping from Row",
                ),
            "{source: Row, target: Row, direction: both, properties: {city: {source: city}}, ignore: [street]}" to
                emptyList(),
        )

    @TestFactory
    fun `a required property without a name is reported once, also when it is ignored`(): List<DynamicTest> =
        cases(
            "{source: Empty, target: Row, direction: toTarget, ignore: [street]}" to
                listOf("Required property 'city' of Row has no coverage toTarget from Empty"),
            "{source: Empty, target: Row, direction: toTarget, ignore: [street, city]}" to
                listOf("Required property 'city' of Row has no coverage toTarget from Empty"),
            // Toward the source, the target is only read.
            "{source: Empty, target: Row, direction: toSource, ignore: [street]}" to
                listOf("Property 'city' of Row is not named by the mapping from Empty"),
        )

    @TestFactory
    fun `a custom key names both sides, a stored version the external side, and presence only the flag`():
        List<DynamicTest> =
        cases(
            "{source: Row, target: Row, direction: both, " +
                "properties: {city: {custom: true}, street: {custom: true}}}" to
                emptyList(),
            "{source: Doc, target: ${SCHEMAS}DocDto, direction: toTarget, " +
                "properties: {id: {source: id}, version: {version: stored}}}" to
                listOf("Property 'version' of Doc is not named by the mapping to ${SCHEMAS}DocDto"),
            "{source: ${SCHEMAS}DocDto, target: Doc, direction: toTarget, " +
                "properties: {id: {source: id}, version: {version: stored}}}" to
                listOf("Property 'version' of Doc is not named by the mapping from ${SCHEMAS}DocDto"),
            "{source: ${SCHEMAS}Patch, target: Flags, direction: toTarget, properties: {noteSet: {presence: note}}}" to
                listOf("Property 'note' of ${SCHEMAS}Patch is not named by the mapping to Flags"),
        )

    @TestFactory
    fun `a path names one property, and the others of its type need a name as well`(): List<DynamicTest> =
        cases(
            "{source: Row, target: Person, direction: toTarget, " +
                "properties: {address.city: {source: city}}, ignore: [street]}" to
                listOf("Property 'address.street' of Person is not named by the mapping from Row"),
            "{source: Person, target: Town, direction: toTarget, properties: {city: {source: address.city}}}" to
                listOf("Property 'address.street' of Person is not named by the mapping to Town"),
            // An entry that also maps the property as a whole names all of it.
            "{source: Person, target: Card, direction: toTarget, " +
                "properties: {address: {source: address}, city: {source: address.city}}}" to emptyList(),
            // Without a path into it, the property itself is what has no name.
            "{source: Person, target: Empty, direction: toTarget, ignore: [address.city, address.street]}" to
                listOf("Property 'address' of Person is not named by the mapping to Empty"),
        )

    @TestFactory
    fun `each step of a path is followed, through lists, sets and maps`(): List<DynamicTest> =
        cases(
            "{source: Trip, target: Town, direction: toTarget, " +
                "properties: {city: {source: legs.stop.address.city}}}" to
                listOf(
                    "Property 'legs.length' of Trip is not named by the mapping to Town",
                    "Property 'legs.stop.name' of Trip is not named by the mapping to Town",
                    "Property 'legs.stop.address.street' of Trip is not named by the mapping to Town",
                ),
            "{source: ${SCHEMAS}TripDto, target: Town, direction: toTarget, " +
                "properties: {city: {source: byDay.city}}}" to
                listOf(
                    "Property 'legs' of ${SCHEMAS}TripDto is not named by the mapping to Town",
                    "Property 'byDay.street' of ${SCHEMAS}TripDto is not named by the mapping to Town",
                    "Property 'loop' of ${SCHEMAS}TripDto is not named by the mapping to Town",
                ),
            // A path of the contract does not resolve through a map (M2.8), but its values have properties all the same.
            "{source: Week, target: Town, direction: toTarget, properties: {city: {source: days.city}}}" to
                listOf(
                    "'days.city' (source of 'city') does not name a property of the source Week",
                    "Property 'days.street' of Week is not named by the mapping to Town",
                ),
            // A scalar has no properties to name.
            "{source: Town, target: Town, direction: toTarget, properties: {city: {source: city.zip}}}" to
                listOf("'city.zip' (source of 'city') does not name a property of the source Town"),
            // The elements of loop are loop again, so a path into it finds no property to name.
            "{source: ${SCHEMAS}TripDto, target: Town, direction: toTarget, " +
                "properties: {city: {source: loop.city}}, ignore: [byDay, legs]}" to emptyList(),
        )

    @TestFactory
    fun `a path key builds its property, so it covers what the type requires (M2_10)`(): List<DynamicTest> =
        cases(
            // Neither ignore nor an equal name is coverage.
            "{source: Row, target: Person, direction: toTarget, " +
                "properties: {address.street: {source: street}}, ignore: [city, address.city]}" to
                listOf("Required property 'address.city' of Person has no coverage toTarget from Row"),
            "{source: Row, target: Person, direction: toTarget, " +
                "properties: {address.street: {source: street}}, ignore: [city]}" to
                listOf("Required property 'address.city' of Person has no coverage toTarget from Row"),
            // Toward the source the keys only read, so the property needs a name but no coverage.
            "{source: Row, target: Person, direction: toSource, " +
                "properties: {address.city: {source: city}}, ignore: [street, address.street]}" to emptyList(),
            // The generators check the coverage of a shape (M2.1), so there it may be ignored.
            "{source: Row, target: CreatePerson, direction: toTarget, " +
                "properties: {address.street: {source: street}}, ignore: [city, address.city]}" to emptyList(),
            "{source: Row, target: CreatePerson, direction: toTarget, " +
                "properties: {address.street: {source: street}}, ignore: [city]}" to
                listOf("Property 'address.city' of CreatePerson is not named by the mapping from Row"),
            // The discriminator of a variant has the constant of that variant.
            "{source: Town, target: Boxed, direction: toTarget, properties: {item.size: {source: city}}}" to
                emptyList(),
        )

    @TestFactory
    fun `a shape has the properties of the caller, and those of the shape that a command names`(): List<DynamicTest> =
        cases(
            "{source: Empty, target: CreateDoc, direction: toTarget}" to
                listOf("Property 'version' of CreateDoc is not named by the mapping from Empty"),
            "{source: CreateOrder, target: Town, direction: toTarget, properties: {city: {source: lines.text}}}" to
                listOf("Property 'lines.note' of CreateOrder is not named by the mapping to Town"),
        )

    @TestFactory
    fun `a discriminator of a variant and the sides of a union mapping need no name`(): List<DynamicTest> =
        cases(
            """
            {source: Pet, target: Pet, direction: toTarget, variants: {cat: cat, dog: dog}}
            - {source: Cat, target: Cat, direction: toTarget, ignore: [name]}
            - {source: Dog, target: Dog, direction: toTarget}
            """.trimIndent() to emptyList(),
            "{source: ${SCHEMAS}Home, target: Town, direction: toTarget, properties: {city: {source: cat.name}}}" to
                listOf("Property 'cat.age' of ${SCHEMAS}Home is not named by the mapping to Town"),
        )

    @TestFactory
    fun `a schema may use any name, and the longest name that it declares wins (M2_12)`(): List<DynamicTest> =
        cases(
            "{source: ${SCHEMAS}Odd, target: Row, direction: toTarget, properties: {street: {source: first-name}, " +
                "city: {source: place.city}}, ignore: [\$type, '@id', a/b, place.zip.code]}" to
                listOf("Property 'place' of ${SCHEMAS}Odd is not named by the mapping to Row"),
            "{source: ${SCHEMAS}Odd, target: Row, direction: toTarget, " +
                "properties: {street: {source: place.zip.code}, city: {source: place.city}}, " +
                "ignore: [\$type, '@id', a/b, first-name]}" to
                emptyList(),
            // A path to a property that the schema does not declare still goes into place.
            "{source: ${SCHEMAS}Odd, target: Row, direction: toTarget, " +
                "properties: {street: {source: place.gone.x}, city: {source: place.city}}, " +
                "ignore: [\$type, '@id', a/b, first-name]}" to
                listOf("Property 'place.zip.code' of ${SCHEMAS}Odd is not named by the mapping to Row"),
            // Toward a schema a key is a name, and an entry for place.city does not fill place.
            "{source: Row, target: ${SCHEMAS}Odd, direction: toTarget, properties: {place.city: {source: city}, " +
                "place: {custom: true}, \$type: {source: street}}, ignore: ['@id', a/b, first-name]}" to
                emptyList(),
            "{source: Row, target: ${SCHEMAS}Odd, direction: toTarget, properties: {place.gone: {source: city}}, " +
                "ignore: [street, place.city, \$type, '@id', a/b, first-name]}" to
                listOf(
                    "'place.gone' under properties is not a property of the target ${SCHEMAS}Odd",
                    "Property 'place.zip.code' of ${SCHEMAS}Odd is not named by the mapping from Row",
                ),
            // Such a name of the source alone, as a custom key, is no path into the contract type.
            "{source: ${SCHEMAS}Odd, target: Card, direction: toSource, properties: {place.city: {custom: true}, " +
                "city: {source: first-name}}, ignore: [address, place, \$type, '@id', a/b]}" to
                emptyList(),
            // Nor is it as the key of a stored version.
            "{source: ${SCHEMAS}Odd, target: Doc, direction: toSource, properties: {place.city: {version: stored}, " +
                "id: {source: first-name}}, ignore: [version, place, \$type, '@id', a/b]}" to
                emptyList(),
        )

    @TestFactory
    fun `a path key into a contract type has two names and a source (M2_10)`(): List<DynamicTest> =
        cases(
            "{source: Town, target: CreatePerson, direction: toTarget, " +
                "properties: {address.city.zip: {source: city}}, ignore: [address.street]}" to
                listOf("Path key 'address.city.zip' must have exactly two names and a source"),
            "{source: Town, target: CreatePerson, direction: toTarget, " +
                "properties: {address.city: {custom: true}}, ignore: [city, address.street]}" to
                listOf("Path key 'address.city' must have exactly two names and a source"),
        )

    private fun cases(vararg cases: Pair<String, List<String>>): List<DynamicTest> =
        cases.mapIndexed { index, (mapping, expected) ->
            DynamicTest.dynamicTest("$index: $mapping") {
                assertThat(contract.messages("${TYPES}mappings:\n- $mapping")).containsExactlyElementsOf(expected)
            }
        }

    private companion object {
        const val SCHEMAS = "api#/components/schemas/"

        const val SQL = "CREATE TABLE doc (id UUID PRIMARY KEY, revision INT, version INT);\n"

        const val TYPES = """
sources:
  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}
  db: {kind: sql, path: schema.sql, dialect: postgresql}
types:
  Empty: {kind: value, properties: {}}
  Address: {kind: value, properties: {street: {type: string, nullable: true}, city: {type: string}}}
  Row: {kind: value, properties: {street: {type: string, nullable: true}, city: {type: string}}}
  Town: {kind: value, properties: {city: {type: string}}}
  Person: {kind: value, properties: {address: {type: Address}}}
  Card: {kind: value, properties: {address: {type: Address}, city: {type: string}}}
  Flags: {kind: value, properties: {noteSet: {type: boolean}}}
  Stop: {kind: value, properties: {name: {type: string}, address: {type: Address}}}
  Leg: {kind: value, properties: {length: {type: int32}, stop: {type: Stop}}}
  Trip: {kind: value, properties: {legs: {type: set<Leg>}}}
  Week: {kind: value, properties: {days: {type: "map<string, Row>"}}}
  Doc: {kind: entity, identity: [id], properties: {id: {type: uuid}, version: {type: int32, nullable: true}}}
  Line: {kind: entity, identity: [id], properties: {id: {type: uuid}, text: {type: string}, note: {type: string}}}
  Order: {kind: entity, identity: [id], properties: {id: {type: uuid}, lines: {type: list<Line>, relation: owned}}}
  Cat: {kind: value, properties: {kind: {type: string}, name: {type: string, nullable: true}}}
  Dog: {kind: value, properties: {}}
  Pet: {kind: union, discriminator: kind, variants: {cat: Cat, dog: Dog}}
  Box: {kind: value, properties: {form: {type: string}, size: {type: string}}}
  Item: {kind: union, discriminator: form, variants: {box: Box, town: Town}}
  Boxed: {kind: value, properties: {item: {type: Box}}}
shapes:
  CreatePerson: {source: Person, properties: {address: {role: caller}}}
  CreateDoc:
    source: Doc
    command: create
    properties: {id: {role: application, provider: newId}, version: {role: caller}}
  CreateLine:
    source: Line
    command: create
    properties: {id: {role: application, provider: newId}, text: {role: caller}, note: {role: caller}}
  CreateOrder:
    source: Order
    command: create
    properties:
      id: {role: application, provider: newId}
      lines: {role: caller, as: command, shape: CreateLine}
storage:
  Doc: {table: db#doc, columns: {id: id, version: revision}, version: version}
"""

        const val API = $$"""
{
  "openapi": "3.1.0",
  "info": {"title": "api", "version": "1.0.0"},
  "paths": {},
  "components": {
    "schemas": {
      "DocDto": {"type": "object", "properties": {"id": {"type": "string"}, "version": {"type": "integer"}}},
      "Patch": {"type": "object", "properties": {"note": {"type": "string"}}},
      "Odd": {
        "type": "object",
        "properties": {
          "first-name": {"type": "string"},
          "$type": {"type": "string"},
          "@id": {"type": "string"},
          "a/b": {"type": "string"},
          "place.city": {"type": "string"},
          "place": {"type": "object", "properties": {"zip.code": {"type": "string"}}}
        }
      },
      "AddressDto": {"type": "object", "properties": {"street": {"type": "string"}, "city": {"type": "string"}}},
      "Loop": {"type": "array", "items": {"$ref": "#/components/schemas/Loop"}},
      "TripDto": {
        "type": "object",
        "properties": {
          "legs": {"type": "array", "items": {"$ref": "#/components/schemas/AddressDto"}},
          "byDay": {
            "type": "object",
            "additionalProperties": {"type": "array", "items": {"$ref": "#/components/schemas/AddressDto"}}
          },
          "loop": {"$ref": "#/components/schemas/Loop"}
        }
      },
      "PetDto": {"type": "object", "discriminator": {"propertyName": "kind"}},
      "CatDto": {
        "allOf": [{"$ref": "#/components/schemas/PetDto"}],
        "properties": {"kind": {"type": "string"}, "name": {"type": "string"}, "age": {"type": "integer"}}
      },
      "Home": {"type": "object", "properties": {"cat": {"$ref": "#/components/schemas/CatDto"}}}
    }
  }
}
"""
    }
}
