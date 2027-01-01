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

/** The contract and the OpenAPI documents of [RestChecksTest]. */
internal object RestCases {
    /** Returns the sections of a contract with the [operations], and optionally a [type] and a [mapping] of its own. */
    fun contract(
        vararg operations: String,
        type: String = "",
        mapping: String = "",
    ): String {
        val mappings = if (mapping.isEmpty()) "" else "mappings:\n  - $mapping\n"
        return "$TYPES  $type\n${mappings}operations:\n" + operations.joinToString("") { "  $it\n" }
    }

    private val TYPES =
        """
        sources:
          api: {kind: openapi, path: api.json, version: 2.0.0, status: current}
          v1: {kind: openapi, path: v1.json, version: 1.0.0, status: deprecated, deprecated: '2026-11-01'}
        shapes:
          RenameClub: {source: Club, command: update, strategy: merge-patch, properties: {name: {role: caller}}}
        types:
          ClubId: {kind: value, wraps: string}
          Level: {kind: enum, members: [junior, senior]}
          State: {kind: enum, members: [open, closed]}
          Place: {kind: value, properties: {code: {type: uuid}}}
          Lookup: {kind: value, properties: {club: {type: Club, relation: reference}}}
          Search: {kind: value, properties: {name: {type: string}, tags: {type: list<string>}}}
          Amount: {kind: value, properties: {name: {type: int32}}}
          Area: {kind: value, properties: {city: {type: string}}}
          Nearby: {kind: value, properties: {area: {type: Area}, areas: {type: list<Area>}, byName: {type: "map<string, Area>"}}}
          Tag: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
          Mark: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
          Member: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
          Guest: {kind: union, discriminator: kind, variants: {tag: Tag, mark: Mark}}
          Line:
            kind: entity
            identity: [lineId]
            properties: {lineId: {type: uuid}, label: {type: string}, place: {type: Place}}
          Rate:
            kind: entity
            identity: [carrier, zone]
            properties: {carrier: {type: string}, zone: {type: string}}
          Copy:
            kind: entity
            identity: [carrier, zone]
            properties: {carrier: {type: string}, zone: {type: string}}
          Export:
            kind: entity
            identity: [carrier, country]
            properties: {carrier: {type: string}, country: {type: string}}
          SameNames: {kind: union, discriminator: kind, variants: {rate: Rate, copy: Copy}}
          OtherNames: {kind: union, discriminator: kind, variants: {rate: Rate, export: Export}}
          Offer:
            kind: entity
            identity: [id]
            properties: {id: {type: uuid}, rates: {type: list<Rate>, relation: reference}}
          Group: {kind: entity, identity: [id], properties: {id: {type: uuid}, lines: {type: list<Line>, relation: reference}}}
          Club:
            kind: entity
            identity: [id]
            transitions: {property: state, rules: {close: {from: [open], to: closed}}}
            properties:
              id: {type: uuid}
              name: {type: string}
              size: {type: int32}
              founded: {type: date}
              level: {type: list<Level>}
              state: {type: State, default: {value: open, phase: business}}
              home: {type: Place}
              places: {type: list<Place>}
              owner: {type: Member, relation: reference}
              members: {type: set<Member>, relation: reference}
              guests: {type: list<Guest>, relation: reference}
              groups: {type: list<Group>, relation: reference}
              lines: {type: list<Line>, relation: owned}
              rates: {type: list<Rate>, relation: owned}
              sameNames: {type: list<SameNames>, relation: reference}
              otherNames: {type: list<OtherNames>, relation: reference}
        """.trimIndent() + "\n"

    /** The schema of the response of each `/lists/<name>` that has one success response with one JSON body. */
    private val LISTS =
        mapOf(
            "untyped-items" to """{"type": "array", "items": {}}""",
            "null-items" to """{"type": "array", "items": {"type": "null"}}""",
            "object-items" to """{"type": "array", "items": {"type": ["object", "null"]}}""",
            "object-or-text-items" to """{"type": "array", "items": {"type": ["object", "string"]}}""",
            "array-or-text" to """{"type": ["array", "string"], "items": {"type": "object"}}""",
            "only-null" to """{"type": "null", "items": {"type": "object"}}""",
            "one-of" to $$"""{"type": "array", "items": {"$ref": "#/components/schemas/Guest"}}""",
            "one-of-with-text" to
                $$"""{"type": "array", "items": {"anyOf": [{"$ref": "#/components/schemas/Guest"}, {"type": "string"}]}}""",
            "annotated" to
                $$"""{"type": "array", "items": {"allOf": [{"$ref": "#/components/schemas/ClubAlias"}], "description": "d"}}""",
            "composed" to
                $$"""{"type": "array", "items": {"allOf": [{"$ref": "#/components/schemas/Club"}, {"type": "object"}]}}""",
            "two-maxima" to
                """{"type": "array", "maxItems": 5, "items": {"type": "object"}, "allOf": [{"maxItems": 4}]}""",
        ).entries.joinToString("") { (name, schema) ->
            """
              "/lists/$name": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": $schema}}}}}},"""
        }

    private val API =
        $$"""
            {"openapi": "3.1.0", "info": {"title": "clubs", "version": "1.0.0"}, "paths": {$$LISTS
              "/areas/one": {"get": {"parameters": [{"name": "area", "in": "query", "style": "deepObject",
                "schema": {"$ref": "#/components/schemas/Area"}}]}},
              "/areas/content": {"get": {"parameters": [{"name": "area", "in": "query",
                "content": {"application/json": {"schema": {"$ref": "#/components/schemas/Area"}}}}]}},
              "/areas/list": {"get": {"parameters": [{"name": "area", "in": "query",
                "schema": {"type": "array", "items": {"$ref": "#/components/schemas/Area"}}}]}},
              "/areas/map": {"get": {"parameters": [{"name": "area", "in": "query",
                "schema": {"type": "object", "additionalProperties": {"$ref": "#/components/schemas/Area"}}}]}},
              "/areas/inline": {"get": {"parameters": [{"name": "area", "in": "query",
                "schema": {"type": "object", "properties": {"city": {"type": "string"}}}}]}},
              "/areas/untyped-list": {"get": {"parameters": [{"name": "area", "in": "query",
                "schema": {"type": "array"}}]}},
              "/areas/other": {"get": {"parameters": [{"name": "area", "in": "query",
                "schema": {"$ref": "#/components/schemas/Tag"}}]}},
              "/areas/null": {"get": {"parameters": [{"name": "area", "in": "query", "schema": {"type": "null"}}]}},
              "/moved/{id}": {"get": {"parameters": [{"name": "id", "in": "path", "schema": {"type": "string"}}]}},
              "/twice-text/{id}": {"get": {"parameters": [{"name": "id", "in": "path", "schema": {"type": "string"}},
                {"name": "id", "in": "query", "schema": {"type": "string"}}]}},
              "/pages/{limit}": {"get": {"parameters": [{"name": "limit", "in": "path", "schema": {"type": "string"}},
                {"name": "limit", "in": "query", "schema": {"type": "integer"}},
                {"name": "offset", "in": "query", "schema": {"type": "integer"}}]}},
              "/lists/half-a-schema": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array", "items": {"type": "object"}}},
                "application/vnd.club+json": {}}}}}},
              "/clubs/{clubId}": {"parameters": [{"$ref": "#/components/parameters/clubId"}],
                "get": {"parameters": [{"name": "trace", "in": "header", "schema": {"type": "string"}}]}},
              "/clubs/{clubId}/lines": {"parameters": [{"$ref": "#/components/parameters/clubId"}],
                "get": {"parameters": [{"name": "q", "in": "query", "schema": {"type": "string"}}]}},
              "/clubs/suggestions": {"get": {"parameters": [{"name": "q", "in": "query",
                "schema": {"type": "string"}}, {"name": "tags", "in": "query", "schema": {"type": "array",
                "items": {"type": "string"}}}]}},
              "/lines/{lineId}": {"get": {"parameters": [{"name": "lineId", "in": "path", "schema": {"type": "string",
                "format": "uuid"}}]}},
              "/content": {"get": {"parameters": [{"name": "filter", "in": "query",
                "content": {"application/json": {"schema": {"type": "string", "format": "uuid"}}}}]}},
              "/replaced/{clubId}": {"parameters": [{"$ref": "#/components/parameters/clubId"}],
                "get": {"parameters": [{"name": "clubId", "in": "path", "schema": {"type": "integer"}}]}},
              "/broken": {"get": {"parameters": [{"in": "query"}, {"name": "x"}]}},
              "/dangling": {"parameters": [{"$ref": "#/components/parameters/nothing"}], "get": {}},
              "/external": {"parameters": [{"$ref": "other.json#/x"}], "get": {}},
              "/circle": {"parameters": [{"$ref": "#/components/parameters/round"}], "get": {}},
              "/pages": {"get": {"parameters": [{"name": "limit", "in": "query", "schema": {"type": "integer"}},
                {"name": "offset", "in": "query", "schema": {"type": "integer"}}, {"name": "q", "in": "query",
                "schema": {"type": "string"}}]}},
              "/lists/clubs": {"get": {"responses": {"2XX": {"$ref": "#/components/responses/clubs"},
                "404": {"description": "d", "content": {"application/json": {"schema": {"type": "object"}}}}}}},
              "/lists/json-suffix": {"get": {"responses": {"200": {"description": "d",
                "content": {"Application/vnd.club+json; charset=utf-8": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/Club"}}}}}}}},
              "/lists/nullable": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": ["array", "null"],
                "items": {"$ref": "#/components/schemas/Club"}}}}}}}},
              "/lists/aliases": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/ClubAlias"}}}}}}}},
              "/rates/{carrier}": {"get": {"parameters": [{"name": "carrier", "in": "path", "schema": {"type": "string"}},
                {"name": "zone", "in": "query", "schema": {"type": "string"}}]}},
              "/plain": {"get": {"parameters": [{"name": "filter", "in": "query",
                "content": {"text/plain": {"schema": {"type": "string", "format": "uuid"}}}}]}},
              "/twice/{id}": {"get": {"parameters": [{"name": "id", "in": "path", "schema": {"type": "string"}},
                {"name": "id", "in": "query", "schema": {"type": "integer"}}]}},
              "/lists/at-most-five": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array", "maxItems": 5,
                "items": {"$ref": "#/components/schemas/Club"}}}}}}}},
              "/lists/or-nothing": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/Club"}}}}}, "204": {"description": "d"}}}},
              "/lists/levels": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array", "items": {"type": "string"}}}}}}}},
              "/lists/numbers": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array", "items": {"type": "integer"}}}}}}}},
              "/lists/object": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "object",
                "properties": {"items": {"type": "array", "items": {"$ref": "#/components/schemas/Club"}}}}}}}}}},
              "/lists/no-type": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"items": {"$ref": "#/components/schemas/Club"}}}}}}}},
              "/lists/no-items": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array"}}}}}}},
              "/lists/text": {"get": {"responses": {"200": {"description": "d",
                "content": {"text/plain": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/Club"}}}}}}}},
              "/lists/lines-of-json": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/x-ndjson": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/Club"}}}}}}}},
              "/lists/no-schema": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {}}}}}},
              "/lists/only-errors": {"get": {"responses": {"404": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/Club"}}}}}}}},
              "/lists/no-responses": {"get": {}},
              "/lists/mixed": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/Club"}}}}}, "201": {"description": "d",
                "content": {"application/json": {"schema": {"$ref": "#/components/schemas/Club"}}}}}}}
            }, "components": {
              "parameters": {"clubId": {"name": "clubId", "in": "path", "schema": {"type": "string",
                "format": "uuid"}, "required": true}, "round": {"$ref": "#/components/parameters/round"}},
              "responses": {"clubs": {"description": "d", "content": {"application/json": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/Club"}}}}}},
              "schemas": {"Club": {"type": "object", "properties": {"id": {"type": "string", "format": "uuid"}}},
                "Tag": {"type": "object", "properties": {"id": {"type": "string", "format": "uuid"}}},
                "Area": {"type": "object", "properties": {"city": {"type": "string"}}},
                "Guest": {"oneOf": [{"$ref": "#/components/schemas/Club"}, {"$ref": "#/components/schemas/Guest"},
                {"type": "null"}]},
                "ClubAlias": {"$ref": "#/components/schemas/Club"}}
            }}
        """

    private const val V1 =
        $$"""
            {"openapi": "3.1.0", "info": {"title": "clubs", "version": "1.0.0"}, "paths": {
              "/moved": {"get": {"parameters": [{"name": "id", "in": "query", "schema": {"type": "integer"}}]}},
              "/lists/clubs": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array", "maxItems": 2,
                "items": {"type": "object"}}}}}}}},
              "/lists/numbers": {"get": {"responses": {"200": {"description": "d",
                "content": {"application/json": {"schema": {"type": "array", "items": {"type": "integer"}}}}}}}},
              "/rates/{carrier}": {"get": {"parameters": [{"name": "carrier", "in": "path", "schema": {"type": "string"}}]}},
              "/clubs/suggestions": {"get": {"parameters": [{"name": "q", "in": "query",
                "schema": {"type": "string"}}]}}
            }, "components": {
              "parameters": {"clubId": {"name": "clubId", "in": "path", "schema": {"type": "string",
                "format": "uuid"}, "required": true}, "round": {"$ref": "#/components/parameters/round"}},
              "responses": {"clubs": {"description": "d", "content": {"application/json": {"schema": {"type": "array",
                "items": {"$ref": "#/components/schemas/Club"}}}}}},
              "schemas": {"Club": {"type": "object", "properties": {"id": {"type": "string", "format": "uuid"}}},
                "Tag": {"type": "object", "properties": {"id": {"type": "string", "format": "uuid"}}},
                "ClubAlias": {"$ref": "#/components/schemas/Club"}}
            }}
        """

    /** The OpenAPI documents by the path at which the contract names them. */
    val FILES = mapOf("api.json" to API, "v1.json" to V1)
}
