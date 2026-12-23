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

package dev.buijs.rialto.core.document

import com.fasterxml.jackson.annotation.JsonInclude
import dev.buijs.rialto.core.document.api.LocatedDocument
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.schema.CoreSchema
import tools.jackson.core.json.JsonFactory
import tools.jackson.core.util.DefaultIndenter
import tools.jackson.core.util.DefaultPrettyPrinter
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.ObjectWriter
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.dataformat.yaml.YAMLFactory
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.dataformat.yaml.YAMLReadFeature
import tools.jackson.dataformat.yaml.YAMLWriteFeature
import tools.jackson.module.kotlin.kotlinModule

/**
 * The Jackson mappers between documents and the [Contract][dev.buijs.rialto.core.model.api.Contract] model.
 *
 * Everything that reads or writes a contract uses these mappers, including the validator, the bundle and the lock. A
 * contract is therefore read in the same way everywhere.
 */
internal object ContractMapper {
    /**
     * The factory for plain JSON, without comments, trailing commas or single quotes.
     *
     * The defaults of Jackson already refuse those. They do allow duplicate keys, but [LocatedDocument] refuses those
     * itself.
     */
    val jsonFactory: JsonFactory = JsonFactory()

    /**
     * The settings of the YAML parser, with the core schema and a limit of 64 Mi code points.
     *
     * **Schema.** Jackson uses the schema of these settings as soon as it is given any settings.
     *
     * **Limit.** The default limit of 3 Mi code points is too low for large public OpenAPI documents.
     *
     * **Duplicate keys.** They are allowed here, because [LocatedDocument] refuses them itself.
     */
    internal val yamlSettings: LoadSettings =
        LoadSettings
            .builder()
            .setSchema(CoreSchema())
            .setAllowDuplicateKeys(true)
            .setCodePointLimit(64 * 1024 * 1024)
            .build()

    /**
     * The factory for YAML 1.2 with its core schema.
     *
     * This schema reads values as follows:
     *
     * - `~` and `Null` are null.
     * - `yes` is a string.
     * - `0444` is the number 444, and `0o14` is the number 12.
     *
     * YAML 1.1 reads `yes` as true and `0444` as an octal number, which would change what an author wrote. When YAML is
     * written, [YamlQuoting] quotes every string that would be read back as something else.
     */
    val yamlFactory: YAMLFactory =
        YAMLFactory
            .builder()
            .loadSettings(yamlSettings)
            .disable(YAMLReadFeature.PARSE_OCTAL_NUMBERS)
            .disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
            .enable(YAMLWriteFeature.MINIMIZE_QUOTES)
            .enable(YAMLWriteFeature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
            .stringQuotingChecker(YamlQuoting())
            .build()

    /**
     * The mapper that reads trees into the model.
     *
     * Unknown keys, such as nested extensions, are left out of the model. The top-level extensions of a contract are
     * kept in [extensions][dev.buijs.rialto.core.model.api.Contract.extensions].
     */
    val json: ObjectMapper =
        JsonMapper
            .builder(jsonFactory)
            .addModule(kotlinModule())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .build()

    /**
     * The writer of JSON files, with an indent of two spaces.
     *
     * Every platform gets the same bytes, with `\n` as the line break. Jackson itself uses the line break of the platform.
     */
    val prettyJson: ObjectWriter =
        json.writer().with(DefaultPrettyPrinter().withObjectIndenter(DefaultIndenter("  ", "\n")))

    /** The mapper that writes the model as YAML, in declaration order and without absent and empty values. */
    val yaml: ObjectMapper =
        YAMLMapper
            .builder(yamlFactory)
            .addModule(kotlinModule())
            .changeDefaultPropertyInclusion { it.withValueInclusion(JsonInclude.Include.NON_EMPTY) }
            .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
            .build()
}
