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
 * The ECMA-262 regular expression engine, the dialect of `pattern` (K2.6), used for all patterns of this library.
 *
 * Both the JSON Schema validator and the check of the defaults a contract declares use it, so they read a pattern
 * the same way. The underlying engine, joni, reads more than ECMA-262 has; a pattern that uses such a form would pass
 * here and fail in a JavaScript client. So [factory] refuses these forms before the engine reads the pattern: a group
 * `(?…` other than `(?:`, `(?=`, `(?!`, `(?<=`, `(?<!` and `(?<name>` (so inline flags such as `(?i)`, atomic groups
 * and comments); a possessive quantifier, such as `a*+`; and a POSIX class, `[[:alpha:]]`, which ECMA-262 reads as a
 * set of characters.
 */
internal object Ecma262 {
    private val engine: RegularExpressionFactory = ECMAScriptRegularExpressionFactory.getInstance()

    /** The engine for the JSON Schema validator; it throws on a pattern with a form ECMA-262 does not have. */
    val factory: RegularExpressionFactory =
        RegularExpressionFactory { pattern ->
            Forms(pattern).foreign()?.let {
                throw IllegalArgumentException("'$pattern' is no ECMA-262 regular expression: $it")
            }

            engine.getRegularExpression(pattern)
        }

    /** Returns whether [pattern] matches somewhere in [text], as in JSON Schema; [pattern] must be valid. */
    fun matches(
        pattern: String,
        text: String,
    ): Boolean = factory.getRegularExpression(pattern).matches(text)
}

/**
 * Scans one [pattern] character by character for forms that ECMA-262 does not have.
 *
 * What an escape or a set of characters hides is skipped, so `\(?` or `[(?]` is no group.
 */
private class Forms(
    private val pattern: String,
) {
    private var at = 0

    /** Whether the token before [at] is a quantifier, which a `+` would make possessive. */
    private var quantified = false

    /** Returns the first form of [pattern] that ECMA-262 does not have, as a reason; null when there is none. */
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

    /** Skips an escape, `\\x`: the character after it is no form of its own. */
    private fun escape(): String? {
        at += 2
        quantified = false
        return null
    }

    /** Skips a set of characters up to its `]`; only a POSIX class is foreign in it. */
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

    /** Reads the start of a group; `(?` is foreign unless one of [GROUPS] follows. */
    private fun group(): String? {
        val foreign = pattern.startsWith("(?", at) && GROUPS.none { pattern.startsWith(it, at + 2) }
        if (foreign) {
            return "a group (? other than (?:, a lookaround or a name: an inline flag, an atomic group or a comment"
        }

        at++
        quantified = false
        return null
    }

    /** Reads a quantifier or any other character; a `+` right after a quantifier makes it possessive, and foreign. */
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
        /** What may follow `(?` in ECMA-262: a group without capture, a lookaround, or a name. */
        val GROUPS = listOf(":", "=", "!", "<=", "<!", "<")
        val QUANTIFIERS = setOf('*', '+', '?')
        val BOUND = Regex("""\{\d+(,\d*)?}""")
        val POSIX = Regex("""\[:[a-z]+:]""")
    }
}
