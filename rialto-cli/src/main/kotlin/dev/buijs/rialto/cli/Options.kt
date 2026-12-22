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
package dev.buijs.rialto.cli

/**
 * The parsed arguments of one command.
 *
 * **Options and operands.** An argument that starts with `-` is an option, except a single `-`. Every argument after
 * `--` is an operand, so a file named `--odd.yaml` can still be given.
 *
 * **Wrong usage.** An unknown option, an option given twice and an option without its value are refused. A value that
 * starts with `-` is refused too, because `--output --offline` is more often a mistake than a file name. A file with
 * that name can be given as `./--offline`.
 *
 * @property flags the options without a value that were given
 * @property values the options with a value that were given, each with its value
 * @property operands the arguments that are not options, in the order they were given
 */
internal class Options private constructor(
    val flags: Set<String>,
    val values: Map<String, String>,
    val operands: List<String>,
) {
    companion object {
        /**
         * Parses [args], or returns null on wrong usage.
         *
         * @param flags the options without a value that the command knows
         * @param valued the options with a value that the command knows
         */
        fun of(
            args: List<String>,
            flags: Set<String> = emptySet(),
            valued: Set<String> = emptySet(),
        ): Options? {
            val reader = Reader(flags, valued)
            val rest = args.iterator()
            while (rest.hasNext()) {
                val arg = rest.next()
                val read =
                    when {
                        arg == "--" -> reader.operands(rest)
                        isOption(arg) -> reader.option(arg, rest)
                        else -> reader.operand(arg)
                    }

                if (!read) {
                    return null
                }
            }

            return Options(reader.flagsSeen, reader.valuesSeen, reader.operandsSeen)
        }

        private fun isOption(arg: String) = arg.length > 1 && arg.startsWith("-")
    }

    /** Collects what [of] has read so far. Each function returns whether the argument was valid. */
    private class Reader(
        private val flags: Set<String>,
        private val valued: Set<String>,
    ) {
        val flagsSeen = linkedSetOf<String>()
        val valuesSeen = linkedMapOf<String, String>()
        val operandsSeen = mutableListOf<String>()

        fun operands(rest: Iterator<String>): Boolean {
            rest.forEach { operandsSeen += it }
            return true
        }

        fun operand(arg: String): Boolean {
            operandsSeen += arg
            return true
        }

        fun option(
            arg: String,
            rest: Iterator<String>,
        ): Boolean =
            when (arg) {
                in flags -> flagsSeen.add(arg)
                in valued -> value(arg, rest)
                else -> false
            }

        private fun value(
            option: String,
            rest: Iterator<String>,
        ): Boolean {
            val value = if (rest.hasNext()) rest.next() else return false
            if (value.startsWith("-") || option in valuesSeen) {
                return false
            }

            valuesSeen[option] = value
            return true
        }
    }
}
