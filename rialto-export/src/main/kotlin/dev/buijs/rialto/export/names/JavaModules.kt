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

package dev.buijs.rialto.export.names

import dev.buijs.rialto.export.annotations.AnnotationSignature
import java.io.InputStream
import java.lang.classfile.ClassFile
import java.lang.module.ModuleDescriptor
import java.lang.module.ModuleFinder
import java.lang.module.ModuleReference
import java.lang.reflect.AccessFlag
import java.util.concurrent.ConcurrentHashMap
import kotlin.jvm.optionals.getOrNull

/**
 * Tells which classes a Java import brings from the JDK that runs the export.
 *
 * An import with `*` brings the public classes of one package. An `import module` brings the public top-level classes
 * of all packages that the module exports. It also brings those of the modules that it requires transitively (JEP 511).
 *
 * The modules are read from the image of the JDK, whether they are loaded or not. Outside the JDK, the export only
 * knows the module of Rialto's annotations.
 */
internal object JavaModules {
    /** The name of the module of `rialto-annotations`, which is also the name of its only package. */
    const val RIALTO = "dev.buijs.rialto.annotations"

    /** The simple names of the classes of [RIALTO], which are its annotations and the enums of their arguments. */
    private val inRialto = AnnotationSignature.ALL.keys + setOf("Phase", "RoleKind")

    private val system = ModuleFinder.ofSystem()

    /** Each package of the JDK, with the module that holds it. */
    private val packages: Map<String, ModuleReference> by lazy {
        system.findAll().flatMap { module -> module.descriptor().packages().map { it to module } }.toMap()
    }

    private val inModules = ConcurrentHashMap<String, List<String>>()
    private val inPackages = ConcurrentHashMap<String, Boolean>()

    /**
     * Returns the qualified names of the public classes named [name] that `import module [module];` brings, sorted.
     *
     * Null when the module is neither in the JDK nor [RIALTO], because the export cannot see its classes.
     */
    fun classes(
        module: String,
        name: String,
    ): List<String>? =
        when {
            module == RIALTO -> listOf("$RIALTO.$name").filter { name in inRialto }
            system.find(module).isEmpty -> null
            else -> inModules.computeIfAbsent("$module/$name") { reads(module).flatMap { exported(it, name) }.sorted() }
        }

    /**
     * Checks whether `import [path].*;` brings a class named [name].
     *
     * The export knows this for a package of the JDK and for [RIALTO]. For any other [path] the result is null, for
     * example when [path] is a class whose member types are imported.
     */
    fun brings(
        path: String,
        name: String,
    ): Boolean? =
        when (path) {
            RIALTO -> name in inRialto
            in packages -> inPackage(path, name)
            else -> null
        }

    /** Checks whether [packageName] is a package of the JDK that has a public class named [name]. */
    fun inPackage(
        packageName: String,
        name: String,
    ): Boolean {
        val module = packages[packageName] ?: return false
        return inPackages.getOrPut("$packageName.$name") { isPublic(module, "$packageName.$name") }
    }

    /** Checks whether [module] has a public class with the qualified name [qualified]. */
    private fun isPublic(
        module: ModuleReference,
        qualified: String,
    ): Boolean =
        module.open().use { reader ->
            val file = reader.open("${qualified.replace('.', '/')}.class").getOrNull() ?: return false
            val bytes = file.use(InputStream::readAllBytes)
            ClassFile
                .of()
                .parse(bytes)
                .flags()
                .has(AccessFlag.PUBLIC)
        }

    /** Returns the qualified names of the public classes [name] in the packages that [module] exports to everyone. */
    private fun exported(
        module: ModuleReference,
        name: String,
    ): List<String> =
        module
            .descriptor()
            .exports()
            .filterNot { it.isQualified }
            .map { it.source() }
            .filter { inPackage(it, name) }
            .map { "$it.$name" }

    /** Returns [module] and the modules it requires transitively, each once. */
    private fun reads(module: String): Set<ModuleReference> {
        val modules = linkedMapOf<String, ModuleReference>()
        val next = ArrayDeque(listOf(module))
        while (next.isNotEmpty()) {
            val current = system.find(next.removeFirst()).orElseThrow()
            if (modules.putIfAbsent(current.descriptor().name(), current) == null) {
                next +=
                    current
                        .descriptor()
                        .requires()
                        .filter { ModuleDescriptor.Requires.Modifier.TRANSITIVE in it.modifiers() }
                        .map { it.name() }
            }
        }

        return modules.values.toSet()
    }
}
