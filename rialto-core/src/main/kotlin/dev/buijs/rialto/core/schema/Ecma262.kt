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

import com.networknt.schema.regex.ECMAScriptRegularExpressionFactory
import com.networknt.schema.regex.RegularExpressionFactory

/**
 * The regular expression engine for all patterns in this library, limited to the ECMA-262 dialect (K2.6).
 *
 * The JSON Schema validator and the check of declared defaults both use it, so they read a pattern in the same way.
 *
 * The underlying engine, joni, accepts more than ECMA-262 has. A pattern with such a form would pass here and fail in a
 * JavaScript client. That is why [factory] rejects these forms before the engine reads the pattern:
 * - a group that starts with `(?`, other than `(?:`, `(?=`, `(?!`, `(?<=`, `(?<!` and `(?<name>`. This includes inline
 *   flags such as `(?i)`, atomic groups and comments
 * - a possessive quantifier, such as `a*+`
 * - a POSIX class, such as `[[:alpha:]]`, which ECMA-262 reads as a set of characters
 */
internal object Ecma262 {
    private val engine: RegularExpressionFactory = ECMAScriptRegularExpressionFactory.getInstance()

    /**
     * The engine for the JSON Schema validator.
     *
     * It rejects a pattern with a form that ECMA-262 does not have, by throwing an [IllegalArgumentException].
     */
    val factory: RegularExpressionFactory =
        RegularExpressionFactory { pattern ->
            Forms(pattern).foreign()?.let {
                throw IllegalArgumentException("'$pattern' is no ECMA-262 regular expression: $it")
            }

            engine.getRegularExpression(pattern)
        }

    /**
     * Returns whether [pattern] matches somewhere in [text], as JSON Schema defines it.
     *
     * @throws IllegalArgumentException when [pattern] has a form that ECMA-262 does not have
     */
    fun matches(
        pattern: String,
        text: String,
    ): Boolean = factory.getRegularExpression(pattern).matches(text)
}

/**
 * Scans one [pattern] character by character for forms that ECMA-262 does not have.
 *
 * Characters that are escaped or inside a set are skipped, because they cannot start such a form. For example: neither
 * `\(?` nor `[(?]` opens a group.
 */
private class Forms(
    private val pattern: String,
) {
    private var at = 0

    /** Whether the token before [at] is a quantifier. A `+` at [at] would make that quantifier possessive. */
    private var quantified = false

    /** Returns a description of the first form in [pattern] that ECMA-262 does not have, or null when there is none. */
    fun foreign(): String? {
        while (at < pattern.length) {
            val reason =
                when (pattern[at]) {
                    '\\' -> escape()
                    '[' -> set()
                    '(' -> group()
                    else -> quantifier()
                }

            if (reason != null) {
                return reason
            }
        }

        return null
    }

    /** Skips an escape such as `\(`. The character after the backslash cannot start a form. */
    private fun escape(): String? {
        at += 2
        quantified = false
        return null
    }

    /** Skips a set of characters up to its `]`. The only form that is rejected inside a set is a POSIX class. */
    private fun set(): String? {
        at++
        while (at < pattern.length && pattern[at] != ']') {
            if (POSIX.matchesAt(pattern, at)) {
                return "a POSIX class such as [:alpha:] is a set of its characters in ECMA-262"
            }

            at += if (pattern[at] == '\\') 2 else 1
        }

        at++
        quantified = false
        return null
    }

    /** Reads the start of a group. A group that starts with `(?` is rejected unless one of [GROUPS] follows. */
    private fun group(): String? {
        val foreign = pattern.startsWith("(?", at) && GROUPS.none { pattern.startsWith(it, at + 2) }
        if (foreign) {
            return "a group (? other than (?:, a lookaround or a name: an inline flag, an atomic group or a comment"
        }

        at++
        quantified = false
        return null
    }

    /**
     * Reads a quantifier or any other character.
     *
     * A `+` right after a quantifier makes that quantifier possessive, so it is rejected.
     */
    private fun quantifier(): String? {
        if (pattern[at] == '+' && quantified) {
            return "a possessive quantifier, such as a*+"
        }

        val bound = BOUND.matchAt(pattern, at)
        val lazy = pattern[at] == '?' && quantified
        quantified = !lazy && (pattern[at] in QUANTIFIERS || bound != null)
        at += bound?.value?.length ?: 1
        return null
    }

    private companion object {
        /** What may follow `(?` in ECMA-262, which is a non-capturing group, a lookaround or a name. */
        val GROUPS = listOf(":", "=", "!", "<=", "<!", "<")
        val QUANTIFIERS = setOf('*', '+', '?')
        val BOUND = Regex("""\{\d+(,\d*)?}""")
        val POSIX = Regex("""\[:[a-z]+:]""")
    }
}
