import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    id("dev.buijs.conventions.library")
    // explicitApi, the ABI dump and the check that public classes are in an api package.
    id("rialto-api")
}

// The annotations are what users write in their code: they keep their package, without api.
rialtoApi { outsideApi.add("dev/buijs/rialto/annotations/") }

description = "Annotations from which Rialto exports a contract (code-first authoring)"

// The annotations are compiled into the application that uses them, which may run an older Java than Rialto's tools
// do: they are class files of Java 17, the first long-term release with records, which the Java export reads.
val applicationJava = JavaVersion.VERSION_17

java {
    sourceCompatibility = applicationJava
    targetCompatibility = applicationJava
}

// For the same reason they are read by an older Kotlin than Rialto's tools use. The annotated code compiles with
// Kotlin 2.2 or later (docs/annotations.md): the metadata of 2.2, against the standard library of 2.2 below.
val applicationKotlin = KotlinVersion.KOTLIN_2_2

kotlin {
    // The standard library the annotations need at least, not the newer one of the compiler.
    coreLibrariesVersion = "2.2.0"

    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(applicationJava.majorVersion)
        // Compiled against the API of that Java as well, not only into its class files.
        freeCompilerArgs.add("-Xjdk-release=${applicationJava.majorVersion}")
        languageVersion = applicationKotlin
        apiVersion = applicationKotlin
    }
}

tasks.jar {
    manifest {
        // Its name on the module path, which Java names in `import module dev.buijs.rialto.annotations;`.
        attributes("Automatic-Module-Name" to "dev.buijs.rialto.annotations")
    }
}
