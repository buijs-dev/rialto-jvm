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
package dev.buijs.rialto.core.diagnostics.api

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

/** Tests how a finding names its place in text. */
class LocationTest {
    @Test
    fun `a file is named by its name, or relative to the directory of the root when that is known (K5_5)`() {
        // given
        val root = Path.of("/work/contract")
        val inside = Location(root.resolve("x/types.yaml"), line = 3, column = 7, pointer = "/types/A")
        val outside = Location(Path.of("/work/support/api.json"))

        // expect
        assertThat(inside.toString()).isEqualTo("types.yaml:3:7 #/types/A")
        assertThat(inside.toString(root)).isEqualTo("x/types.yaml:3:7 #/types/A")
        assertThat(outside.toString(root)).isEqualTo(Path.of("/work/support/api.json").toAbsolutePath().toString())
        assertThat(Diagnostic(Severity.ERROR, Code.SCHEMA, "wrong", inside).toString(root))
            .isEqualTo("error[RIALTO-K002] x/types.yaml:3:7 #/types/A: wrong (K1.7)")
    }
}
