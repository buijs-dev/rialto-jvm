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
package dev.buijs.rialto.core.index.api

import dev.buijs.rialto.core.index.api.TypeIndex.EnumForm
import dev.buijs.rialto.core.index.api.TypeIndex.IndexedClass
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Tests where the type index of an exported contract is, how it is written and how it is read. */
class TypeIndexTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `each type and shape has its class, and an enum its form, members and holder`() {
        // given
        val file =
            write(
                """
                {
                  "types" : {
                    "Order" : {"class" : "q.Order"},
                    "Size" : {"class" : "q.Size", "enum" : "constants", "members" : {"small" : "small"}},
                    "Priority" : {
                      "class" : "q.Priority", "enum" : "objects", "members" : {"standard" : "Standard"}, "other" : "Other"
                    },
                    "Speed" : {"class" : "q.Speed", "enum" : "records", "members" : {"fast" : "Fast"}}
                  },
                  "shapes" : {"NewOrder" : {"class" : "q.NewOrder"}}
                }
                """,
            )

        // when
        val index = TypeIndex.read(file)

        // then
        assertThat(index.types).containsExactlyEntriesOf(
            linkedMapOf(
                "Order" to IndexedClass("q.Order"),
                "Size" to IndexedClass("q.Size", EnumForm.CONSTANTS, mapOf("small" to "small")),
                "Priority" to IndexedClass("q.Priority", EnumForm.OBJECTS, mapOf("standard" to "Standard"), "Other"),
                "Speed" to IndexedClass("q.Speed", EnumForm.RECORDS, mapOf("fast" to "Fast")),
            ),
        )
        assertThat(index.shapes).containsExactlyEntriesOf(mapOf("NewOrder" to IndexedClass("q.NewOrder")))
    }

    @Test
    fun `a file that is missing, no JSON or no type index fails, naming it`() {
        // given
        val missing = directory.resolve("missing.jvm.json")
        val noJson = write("{", "broken.jvm.json")
        val noShapes = write("""{"types" : {}}""", "no-shapes.jvm.json")
        val noClass = write("""{"types" : {"A" : {}}, "shapes" : {}}""", "no-class.jvm.json")
        val badForm =
            write("""{"types" : {"A" : {"class" : "q.A", "enum" : "flags"}}, "shapes" : {}}""", "form.jvm.json")
        val listMembers =
            write("""{"types" : {"A" : {"class" : "q.A", "members" : ["a"]}}, "shapes" : {}}""", "list.jvm.json")
        val noMember =
            write("""{"types" : {"A" : {"class" : "q.A", "members" : {"a" : {}}}}, "shapes" : {}}""", "member.jvm.json")
        val numberOther =
            write("""{"types" : {"A" : {"class" : "q.A", "other" : 5}}, "shapes" : {}}""", "other.jvm.json")
        val numberForm =
            write("""{"types" : {"A" : {"class" : "q.A", "enum" : 1}}, "shapes" : {}}""", "number.jvm.json")

        // expect
        assertThatThrownBy { TypeIndex.read(missing) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageStartingWith("Cannot read the type index $missing")
        assertThatThrownBy { TypeIndex.read(noJson) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageStartingWith("The type index $noJson is no JSON")
        assertThatThrownBy { TypeIndex.read(noShapes) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("The type index $noShapes has no object 'shapes'")
        assertThatThrownBy { TypeIndex.read(noClass) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("$noClass: types.A has no class")
        assertThatThrownBy { TypeIndex.read(badForm) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("$badForm: types.A: '\"flags\"' is no enum form")
        assertThatThrownBy { TypeIndex.read(numberForm) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("$numberForm: types.A: '1' is no enum form")
        assertThatThrownBy { TypeIndex.read(listMembers) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("$listMembers: types.A.members is no object")
        assertThatThrownBy { TypeIndex.read(noMember) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("$noMember: types.A.members.a is no name")
        assertThatThrownBy { TypeIndex.read(numberOther) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("$numberOther: types.A.other is no name")
    }

    @Test
    fun `the type index sits next to the contract, whatever its format`() {
        // expect
        assertThat(TypeIndex.of(Path.of("build/rialto/contract.rialto.yaml")))
            .isEqualTo(Path.of("build/rialto/contract.jvm.json"))
        assertThat(TypeIndex.of(Path.of("thing.json"))).isEqualTo(Path.of("thing.jvm.json"))
        assertThat(TypeIndex.of(Path.of("thing"))).isEqualTo(Path.of("thing.jvm.json"))
    }

    @Test
    fun `the type index is written as JSON, in the order of the contract`() {
        // given
        val path = directory.resolve("index/contract.jvm.json")

        // when
        TypeIndex(
            types =
                linkedMapOf(
                    "Order" to IndexedClass("q.Order"),
                    "Priority" to
                        IndexedClass(
                            "q.Priority",
                            EnumForm.OBJECTS,
                            mapOf("standard" to "Standard"),
                            "Other",
                        ),
                    "Size" to IndexedClass("q.Size", EnumForm.CONSTANTS, mapOf("small" to "small")),
                ),
            shapes = linkedMapOf("NewOrder" to IndexedClass("q.NewOrder")),
        ).write(path)

        // then
        assertThat(path.readText().replace("\r\n", "\n")).isEqualTo(
            """
            {
              "types" : {
                "Order" : {
                  "class" : "q.Order"
                },
                "Priority" : {
                  "class" : "q.Priority",
                  "enum" : "objects",
                  "members" : {
                    "standard" : "Standard"
                  },
                  "other" : "Other"
                },
                "Size" : {
                  "class" : "q.Size",
                  "enum" : "constants",
                  "members" : {
                    "small" : "small"
                  }
                }
              },
              "shapes" : {
                "NewOrder" : {
                  "class" : "q.NewOrder"
                }
              }
            }

            """.trimIndent(),
        )
    }

    private fun write(
        json: String,
        name: String = "contract.jvm.json",
    ): Path = directory.resolve(name).also { it.writeText(json.trimIndent()) }
}
