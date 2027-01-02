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

package dev.buijs.rialto.export.jvmsource

import dev.buijs.rialto.io.api.osMessage
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readBytes

/**
 * A source file that the exporter could not read, with the reason.
 *
 * @property hint what to write instead, or null when the parser cannot tell
 * @property line the line where reading stopped, or null for [Reason.ACCESS] and [Reason.DEPTH]
 */
internal data class UnreadableSource(
    val path: Path,
    val language: SourceLanguage,
    val line: Int?,
    val message: String,
    val reason: Reason,
    val hint: String? = null,
) {
    enum class Reason {
        /** The file cannot be read, for example because it does not exist or access is denied. */
        ACCESS,

        /** The file is not valid UTF-8, the encoding Kotlin requires and Java uses by default. */
        ENCODING,

        /** The text is not valid in its language, or uses a construct the exporter does not support. */
        SYNTAX,

        /** The code nests too deeply for the recursive parsers, for example in thousands of nested parentheses. */
        DEPTH,
    }
}

/**
 * Reads the source files of one export.
 *
 * A `.java` file is read as Java and any other file as Kotlin. A file that is read ends up in [files]. A file that
 * fails ends up in [unreadable], so that one bad file does not stop the others.
 *
 * These failures are caught:
 *
 * - A syntax error.
 * - A byte that is not UTF-8.
 * - An I/O error.
 * - A stack overflow caused by deep nesting.
 */
internal class Sources(
    paths: Collection<Path>,
) {
    val files = mutableListOf<SourceFile>()
    val unreadable = mutableListOf<UnreadableSource>()

    init {
        paths.forEach { path ->
            val language = if (path.extension == "java") SourceLanguage.JAVA else SourceLanguage.KOTLIN
            try {
                files += read(path, language)
            } catch (e: SourceSyntaxException) {
                unreadable +=
                    UnreadableSource(path, language, e.line, e.message, UnreadableSource.Reason.SYNTAX, e.hint)
            } catch (e: NotUtf8Exception) {
                unreadable += UnreadableSource(path, language, e.line, e.message, UnreadableSource.Reason.ENCODING)
            } catch (e: IOException) {
                val message = "The source cannot be read: ${osMessage(e)}"
                unreadable += UnreadableSource(path, language, null, message, UnreadableSource.Reason.ACCESS)
            } catch (_: StackOverflowError) {
                // The parsers descend into what is nested: reported like any source they do not read, not thrown.
                unreadable += UnreadableSource(path, language, null, TOO_DEEP, UnreadableSource.Reason.DEPTH)
            }
        }
    }

    private fun read(
        path: Path,
        language: SourceLanguage,
    ): SourceFile {
        val text = utf8(path.readBytes())
        if (language == SourceLanguage.JAVA) {
            val lexed = JavaLexer(text).lex()
            return JavaParser(lexed.tokens, lexed.docs).file(path)
        }

        val lexed = KotlinLexer(text).lex()
        return KotlinParser(lexed.tokens, lexed.docs).file(path)
    }

    /**
     * Decodes [bytes] as UTF-8.
     *
     * The decoding is strict. A lenient decoder would silently replace an invalid byte and continue.
     *
     * @throws NotUtf8Exception when a byte is not part of a valid UTF-8 character
     */
    private fun utf8(bytes: ByteArray): String {
        val input = ByteBuffer.wrap(bytes)
        // UTF-8 never has fewer bytes than characters.
        val output = CharBuffer.allocate(bytes.size)
        val result = Charsets.UTF_8.newDecoder().decode(input, output, true)
        val read = output.flip().toString()
        if (result.isError) {
            val byte = "%02X".format(bytes[input.position()])
            val message = "The source is not UTF-8: the byte 0x$byte is no part of a character"
            throw NotUtf8Exception(message, line = read.lines().size)
        }

        return read
    }

    private class NotUtf8Exception(
        override val message: String,
        val line: Int,
    ) : Exception(message)

    private companion object {
        const val TOO_DEEP = "The source nests too deeply to read"
    }
}
