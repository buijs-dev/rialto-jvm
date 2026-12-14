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

import dev.buijs.rialto.core.utilities.osMessage
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readBytes

/**
 * A source file the exporter could not read: why, and at which line of which file.
 *
 * @property line the line where reading stopped; null for [Reason.ACCESS] and [Reason.DEPTH], which have no line
 */
internal data class UnreadableSource(
    val path: Path,
    val language: SourceLanguage,
    val line: Int?,
    val message: String,
    val reason: Reason,
) {
    enum class Reason {
        /** The file cannot be read: it does not exist, or access is denied. */
        ACCESS,

        /** The file is not valid UTF-8, the encoding Kotlin requires and Java uses by default. */
        ENCODING,

        /** The text is not valid in its language, or uses a construct the exporter does not support. */
        SYNTAX,

        /** The text nests too deeply for the parser's recursion, such as thousands of nested parentheses. */
        DEPTH,
    }
}

/**
 * Reads the source files of one export, each once, into [files] or else into [unreadable].
 *
 * A `.java` file is read as Java, any other as Kotlin. No failure escapes: a syntax error, a non-UTF-8 byte, an I/O
 * error and a stack overflow from deep nesting each become an [UnreadableSource].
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
                unreadable += UnreadableSource(path, language, e.line, e.message!!, UnreadableSource.Reason.SYNTAX)
            } catch (e: NotUtf8Exception) {
                unreadable += UnreadableSource(path, language, e.line, e.message!!, UnreadableSource.Reason.ENCODING)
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
     * Decodes [bytes] as UTF-8, strictly.
     *
     * A byte that is not part of a valid UTF-8 character throws a [NotUtf8Exception] with its line, where a lenient
     * decoder would put a replacement character in its place and go on.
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
        message: String,
        val line: Int,
    ) : Exception(message)

    private companion object {
        const val TOO_DEEP = "The source nests too deeply to read"
    }
}
