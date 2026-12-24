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
package dev.buijs.rialto.io.api

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException

/** Tests that [osMessage] returns the message of the system without the path. */
class OsMessageTest {
    @Test
    fun `the message of a file error leaves out the path`() {
        // given
        val readOnly = FileSystemException("/x", null, "Read-only file system")

        // expect
        assertThat(osMessage(AccessDeniedException("/x"))).isEqualTo("Permission denied")
        assertThat(osMessage(NoSuchFileException("/x"))).isEqualTo("No such file or directory")
        assertThat(osMessage(FileAlreadyExistsException("/x"))).isEqualTo("File exists")
        assertThat(osMessage(NotDirectoryException("/x"))).isEqualTo("Not a directory")
        assertThat(osMessage(DirectoryNotEmptyException("/x"))).isEqualTo("Directory not empty")
        assertThat(osMessage(readOnly)).isEqualTo("Read-only file system")
        assertThat(osMessage(FileSystemException("/x"))).isEqualTo("FileSystemException")
        assertThat(osMessage(IOException("Disk full"))).isEqualTo("Disk full")
        assertThat(osMessage(IOException())).isEqualTo("IOException")
    }

    @Test
    fun `the message of any other exception is returned as it is, also with a path`() {
        // given
        val message = "/work/input.yaml (No such file or directory)"

        // expect
        assertThat(osMessage(FileNotFoundException(message))).isEqualTo(message)
    }
}
