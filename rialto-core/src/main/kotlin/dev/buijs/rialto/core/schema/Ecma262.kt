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
 * - a POSIX class, such as `[[:alpha:]]` or `[[:^alpha:]]`, which ECMA-262 reads as a set of characters
 *
 * One form of ECMA-262 is refused as well, because the engine does not read it: a back reference by number, such as
 * `(a)\1` (K2.6). A back reference by name, `(?<x>a)\k<x>`, is read.
 */
internal object Ecma262 {
    private val engine: RegularExpressionFactory = ECMAScriptRegularExpressionFactory.getInstance()

    /**
     * The engine for the JSON Schema validator.
     *
     * It refuses a pattern with a [refusal], by throwing an [IllegalArgumentException].
     */
    val factory: RegularExpressionFactory =
        RegularExpressionFactory { pattern ->
            refusal(pattern)?.let { throw IllegalArgumentException(it) }
            engine.getRegularExpression(pattern)
        }

    /**
     * Returns why this library refuses [pattern], or null when it knows no reason.
     *
     * A pattern without a reason here can still be refused by the engine, for example because of a missing `)`.
     */
    fun refusal(pattern: String): String? = Forms(pattern).refused()?.let { "'$pattern' $it" }

    /**
     * Returns whether [pattern] matches somewhere in [text], as JSON Schema defines it.
     *
     * @throws IllegalArgumentException when [pattern] has a form that is refused, see [refusal]
     */
    fun matches(
        pattern: String,
        text: String,
    ): Boolean = factory.getRegularExpression(pattern).matches(text)
}

/**
 * Scans one [pattern] character by character for forms that are refused.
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

    /** Returns what is wrong with the first form in [pattern] that is refused, or null when there is none. */
    fun refused(): String? {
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

    /**
     * Skips an escape such as `\(`. The character after the backslash cannot start a form.
     *
     * The only escape that is refused is a back reference by number, such as `\1`.
     */
    private fun escape(): String? {
        if (pattern.getOrNull(at + 1) in '1'..'9') {
            return "has a back reference by number, which is not read: name the group and write \\k<name>"
        }

        at += 2
        quantified = false
        return null
    }

    /** Skips a set of characters up to its `]`. The only form that is rejected inside a set is a POSIX class. */
    private fun set(): String? {
        at++
        while (at < pattern.length && pattern[at] != ']') {
            if (POSIX.matchesAt(pattern, at)) {
                return "$FOREIGN a POSIX class such as [:alpha:] is a set of its characters there"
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
            return "$FOREIGN a group (? other than (?:, a lookaround or a name is an inline flag, an atomic group or " +
                "a comment"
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
            return "$FOREIGN it has a possessive quantifier, such as a*+"
        }

        val bound = BOUND.matchAt(pattern, at)
        val lazy = pattern[at] == '?' && quantified
        val quantifies = pattern[at] in QUANTIFIERS || bound != null
        quantified = quantifies && !lazy
        at += bound?.value?.length ?: 1
        return null
    }

    private companion object {
        /** What may follow `(?` in ECMA-262, which is a non-capturing group, a lookaround or a name. */
        val GROUPS = listOf(":", "=", "!", "<=", "<!", "<")
        val QUANTIFIERS = setOf('*', '+', '?')
        val BOUND = Regex("""\{\d+(,\d*)?}""")
        val POSIX = Regex("""\[:\^?[a-z]+:]""")
        const val FOREIGN = "is no ECMA-262 regular expression:"
    }
}
