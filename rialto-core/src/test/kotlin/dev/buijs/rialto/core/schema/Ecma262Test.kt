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
package dev.buijs.rialto.core.schema

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Tests that only ECMA-262 patterns are accepted, even though the underlying engine accepts more. */
class Ecma262Test {
    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
        strings = [
            "(?i)abc",
            "(?i:abc)",
            "(?-i)abc",
            "(?>abc)",
            "(?#note)abc",
            "(?P<name>abc)",
            "a*+",
            "a++",
            "a?+",
            "a{2}+",
            "a{2,3}+",
            "[[:alpha:]]",
            "[a[:digit:]]",
            "[[:^alpha:]]",
            "a(?",
        ],
    )
    fun `a form that ECMA-262 does not have is refused, though the engine under it reads it`(pattern: String) {
        // expect
        assertThatThrownBy { Ecma262.factory.getRegularExpression(pattern) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageStartingWith("'$pattern' is no ECMA-262 regular expression: ")
    }

    @Test
    fun `a back reference by number is refused with the form to use instead`() {
        // expect
        assertThat(Ecma262.refusal("(a)\\1"))
            .isEqualTo(
                "'(a)\\1' has a back reference by number, which is not read: name the group and write \\k<name>",
            )
        assertThat(Ecma262.refusal("(?<x>a)\\k<x>")).isNull()
        assertThat(Ecma262.refusal("\\0\\d")).isNull()
        assertThat(Ecma262.refusal("a\\")).isNull()
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = ["[abc", "(", "a{2,1}"])
    fun `a pattern that is no regular expression at all is refused by the engine`(pattern: String) {
        // expect
        assertThatThrownBy { Ecma262.factory.getRegularExpression(pattern) }
            .isInstanceOf(RuntimeException::class.java)
            .message()
            .doesNotContain("is no ECMA-262 regular expression")
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
        strings = [
            "^[a-z]+$",
            "(?:abc)",
            "(?=a)b",
            "(?!a)b",
            "(?<=a)b",
            "(?<!a)b",
            "(?<name>abc)\\k<name>",
            "a*?b+?c??",
            "a{2}?",
            "a+b",
            "\\(?i\\)",
            "\\++",
            "[(?i)]",
            "[+*]+",
            "[\\]:a:]",
            "[:alpha:]",
            "a{2",
            "{",
            "x{,2}+",
            "(a)+",
            "",
        ],
    )
    fun `a form of ECMA-262 is read by the engine`(pattern: String) {
        // expect
        assertThat(Ecma262.factory.getRegularExpression(pattern)).isNotNull()
    }
}
