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

import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.api.ContractExporter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

/**
 * Tests that the export reads Java in every form of syntax it meets around and in an annotated record.
 *
 * A source it cannot read is reported as `RIALTO-E005`, instead of skipping what follows.
 */
class JavaExportSyntaxTest : ExportTestBase() {
    @Test
    fun `Java with every form the exporter reads past exports its annotated records alone`() {
        // when
        val types =
            ContractExporter
                .build(listOf(fixture("syntax-java")), base = null)
                .valueOrFail()
                .contract.types

        // then
        assertThat(types).containsOnlyKeys("Syntax", "After")
        assertThat(types["Syntax"]).isEqualTo(
            TypeDecl.Entity(
                identity = listOf("id"),
                properties =
                    mapOf(
                        "id" to Property(type = "uuid", description = "the identity"),
                        "name" to Property(type = "string", maxLength = 80),
                        "code" to Property(type = "string", maxLength = 8),
                    ),
                description =
                    "Java as it is written around and in annotated records: every form here reads, and what the " +
                        "exporter does not need is read past.",
            ),
        )
        assertThat(types["After"]).isEqualTo(TypeDecl.Value(properties = mapOf("label" to Property(type = "string"))))
    }

    @Test
    fun `a Java source with Windows line breaks reports the line where reading stops`() {
        // when
        val finding =
            buildFiles(
                mapOf("Types.java" to "package example;\r\n\r\n@ValueObject\r\nrecord Broken(int a int b) {}\r\n"),
            ).diagnostics
                .single()

        // then
        assertThat("${finding.id} ${finding.location.line} ${finding.message}")
            .isEqualTo("RIALTO-E005 4 Broken: ')' expected, but found 'int'")
    }

    @Test
    fun `a Java lexical mistake is reported at its line, before any declaration is read`() {
        // when
        val finding =
            buildJava(
                "@ValueObject\nrecord Text(String a) {\n    static final String X = \"open;\n}",
            ).diagnostics.single()

        // then
        assertThat("${finding.id} ${finding.location.line} ${finding.message}")
            .isEqualTo("RIALTO-E005 16 A string literal is not closed")
    }

    private fun fixture(name: String): Path = Path.of(javaClass.getResource("/export/$name")!!.toURI())
}
