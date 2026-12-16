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
package dev.buijs.rialto.export

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.readText

/** Tests the type index: the class of each exported type and shape, and the constant of each enum member. */
class TypeIndexTest : ExportTestBase() {
    @Test
    fun `each exported type and shape names the class that declares it, also a nested one`() {
        // when
        val index =
            indexed(
                mapOf(
                    "q/Domain.kt" to
                        """
                        package q

                        import dev.buijs.rialto.annotations.*
                        import java.util.UUID

                        @Entity
                        data class Order(@Identity val id: UUID, val total: Values.Money)

                        object Values {
                            @ValueObject
                            data class Money(val cents: Long)
                        }

                        @Shape(source = Order::class)
                        data class NewOrder(val total: Values.Money)
                        """.trimIndent(),
                ),
            )

        // then
        assertThat(index["types"]).containsExactly(
            entry("Order", IndexedClass("q.Order")),
            entry("Money", IndexedClass("q.Values.Money")),
        )
        assertThat(index["shapes"]).containsExactly(entry("NewOrder", IndexedClass("q.NewOrder")))
    }

    @Test
    fun `an enum class has its constants, annotated or only referenced`() {
        // when
        val types =
            indexed(
                mapOf(
                    "Domain.kt" to
                        HEADER +
                        """
                        @Enumeration
                        enum class Size { small, LARGE }

                        enum class Mood { calm }

                        @Entity
                        data class Box(@Identity val id: UUID, val size: Size, val mood: Mood)
                        """.trimIndent(),
                ),
            ).getValue("types")

        // then
        assertThat(types["Size"]).isEqualTo(
            IndexedClass("example.Size", EnumForm.CONSTANTS, mapOf("small" to "small", "LARGE" to "LARGE")),
        )
        assertThat(types["Mood"]).isEqualTo(IndexedClass("example.Mood", EnumForm.CONSTANTS, mapOf("calm" to "calm")))
    }

    @Test
    fun `an enum in the sealed form has the object of each wire value, and its holder when it is extensible`() {
        // when
        val types =
            indexed(
                mapOf(
                    "Domain.kt" to
                        HEADER +
                        """
                        @Enumeration
                        sealed interface Speed {
                            val wire: String

                            data object SameDay : Speed

                            data object Express : Speed { override val wire = "express-delivery" }
                        }

                        @Enumeration(extensible = true)
                        sealed interface Priority {
                            val wire: String

                            data object Standard : Priority

                            data class Other(override val wire: String) : Priority
                        }
                        """.trimIndent(),
                ),
            ).getValue("types")

        // then
        assertThat(types["Speed"]).isEqualTo(
            IndexedClass(
                "example.Speed",
                EnumForm.OBJECTS,
                mapOf("sameDay" to "SameDay", "express-delivery" to "Express"),
            ),
        )
        assertThat(types["Priority"]).isEqualTo(
            IndexedClass("example.Priority", EnumForm.OBJECTS, mapOf("standard" to "Standard"), other = "Other"),
        )
    }

    @Test
    fun `a Java enum has its constants, and a sealed one its records`() {
        // when
        val types =
            indexed(
                mapOf(
                    "Types.java" to
                        JAVA_HEADER +
                        """
                        @Enumeration
                        enum Size { SMALL, LARGE }

                        @Enumeration(extensible = true)
                        sealed interface Priority {
                            record Standard() implements Priority {
                                public String wire() { return "standard"; }
                            }

                            record Other(String wire) implements Priority {}
                        }
                        """.trimIndent(),
                ),
            ).getValue("types")

        // then
        assertThat(types["Size"]).isEqualTo(
            IndexedClass("example.Size", EnumForm.CONSTANTS, mapOf("SMALL" to "SMALL", "LARGE" to "LARGE")),
        )
        assertThat(types["Priority"]).isEqualTo(
            IndexedClass("example.Priority", EnumForm.RECORDS, mapOf("standard" to "Standard"), other = "Other"),
        )
    }

    @Test
    fun `the type index sits next to the contract, whatever its format`() {
        // expect
        assertThat(ContractExporter.typeIndexOf(Path.of("build/rialto/contract.rialto.yaml")))
            .isEqualTo(Path.of("build/rialto/contract.jvm.json"))
        assertThat(ContractExporter.typeIndexOf(Path.of("thing.json"))).isEqualTo(Path.of("thing.jvm.json"))
        assertThat(ContractExporter.typeIndexOf(Path.of("thing"))).isEqualTo(Path.of("thing.jvm.json"))
    }

    @Test
    fun `the type index is written as JSON, in the order of the contract`() {
        // given
        val path = work.resolve("index/contract.jvm.json")

        // when
        TypeIndex.write(
            path,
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
        )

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
}
